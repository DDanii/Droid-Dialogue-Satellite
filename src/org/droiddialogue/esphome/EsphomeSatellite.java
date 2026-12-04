package org.droiddialogue.esphome;

import org.droiddialogue.core.Dbg;
import org.droiddialogue.core.Status;
import org.droiddialogue.core.VoiceCore;
import org.droiddialogue.dlna.MediaBackend;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The phone as an ESPHome device. Home Assistant connects to the API port and finds
 *
 *  - a voice satellite (assist_satellite): the phone asks Home Assistant to run an Assist pipeline,
 *    streams the microphone, and plays the reply from the URL Home Assistant sends; Home Assistant can
 *    also announce things and start conversations;
 *  - a media player ("Speaker") that plays URLs with the same backend;
 *  - when a DeviceControls is set, the settings and the wake word samples of the phone as plain ESPHome
 *    entities: buttons (record a sample, clear the samples, remove the last one, talk now), a switch, two
 *    sliders, a text and a select for the settings, and sensors that tell what the detector does.
 *
 * Two ways to detect the wake word: on this phone (the recorded phrase, see the wake package), or in
 * Home Assistant (openWakeWord): the phone then keeps a pipeline open that starts at the wake word
 * stage and streams the microphone all the time.
 *
 * Locking: the satellite lock protects the state and is never held while calling the media backend,
 * because the backend calls back into us from inside its own lock. Everything that has to call the
 * backend, or wait, is done by the worker thread, which also runs the timers.
 */
public final class EsphomeSatellite implements VoiceCore, ApiServer.Handler {
    /** The API level we speak (ESPHome's api_version), and the ESPHome release that level belongs to. */
    public static final int API_MAJOR = 1;
    public static final int API_MINOR = 13;
    public static final String ESPHOME_VERSION = "2025.10.0";

    public static final int WAKE_LOCAL = 0;
    public static final int WAKE_HOME_ASSISTANT = 1;

    public static final int MEDIA_KEY = 0x44445301;
    public static final String MEDIA_OBJECT_ID = "speaker";
    public static final String LOCAL_WAKE_ID = "phone";

    /** The keys of the entities (ESPHome derives them from a hash of the name, we use fixed numbers). */
    public static final int KEY_RECORD_SAMPLE = 0x44445310;
    public static final int KEY_CLEAR_SAMPLES = 0x44445311;
    public static final int KEY_REMOVE_LAST_SAMPLE = 0x44445312;
    public static final int KEY_TALK_NOW = 0x44445313;
    public static final int KEY_WAKE_DETECTION = 0x44445320;
    public static final int KEY_SENSITIVITY = 0x44445330;
    public static final int KEY_MICROPHONE_GAIN = 0x44445331;
    public static final int KEY_WAKE_ENGINE = 0x44445340;
    public static final int KEY_WAKE_PHRASE = 0x44445350;
    public static final int KEY_SAMPLES = 0x44445360;
    public static final int KEY_MATCH_THRESHOLD = 0x44445361;
    public static final int KEY_MATCH_SCORE = 0x44445362;
    public static final int KEY_DETECTIONS = 0x44445363;
    public static final int KEY_RECORDING_STATUS = 0x44445370;
    public static final int KEY_LAST_DETECTION = 0x44445371;
    public static final int KEY_MICROPHONE = 0x44445372;

    /** The options of the "Wake word engine" select. */
    public static final String ENGINE_PHONE = "On this phone";
    public static final String ENGINE_HOME_ASSISTANT = "Home Assistant (openWakeWord)";
    public static final int MAX_PHRASE_LENGTH = 40;

    private static final int IDLE = 0;
    private static final int STARTING = 1;
    private static final int STREAMING = 2;
    private static final int THINKING = 3;

    // timings; fields so the tests can shorten them
    public volatile long requestTimeoutMs = 5000;
    public volatile long maxListenMs = 15000;
    public volatile long pipelineTimeoutMs = 45000;
    public volatile long playTimeoutMs = 180000;
    public volatile long rearmDelayMs = 700;
    public volatile long rearmMaxDelayMs = 30000;
    public volatile long healthyRunMs = 10000;

    public final Status status = new Status();

    private static final int K_BUTTON = 0;
    private static final int K_SWITCH = 1;
    private static final int K_NUMBER = 2;
    private static final int K_SELECT = 3;
    private static final int K_TEXT = 4;
    private static final int K_SENSOR = 5;
    private static final int K_TEXT_SENSOR = 6;

    /** One entity besides the media player. */
    private static final class Ent {
        final int kind;
        final String id;
        final int key;
        final String name;
        final String icon;
        final int category;
        /** The state message sent last (worker thread only), and when. */
        byte[] last;
        long lastAt;
        /** Do not send the state more often than this. */
        long minIntervalMs;
        boolean disabledByDefault;

        Ent(int kind, String id, int key, String name, String icon, int category) {
            this.kind = kind;
            this.id = id;
            this.key = key;
            this.name = name;
            this.icon = icon;
            this.category = category;
        }
    }

    private final List<Ent> ents = new ArrayList<Ent>();
    private volatile DeviceControls controls;

    private final String name;
    private final String friendlyName;
    private final String mac;
    private final String model;
    private final String appVersion;
    private final MediaBackend media;
    private volatile int wakeMode;
    private volatile String wakeName = "";

    private final Set<ApiConnection> conns = new LinkedHashSet<ApiConnection>();
    private ApiConnection voiceConn;

    private int phase = IDLE;
    private long phaseSince;
    private long runStartedAt;
    private long sttStartedAt;
    private boolean wakeStage;
    private boolean continueConversation;
    private String conversationId = "";
    private int failStreak;
    private long rearmAt;
    private boolean haUnavailable;

    private final LinkedList<String> playQueue = new LinkedList<String>();
    private boolean queuePlaying;
    private boolean reachedPlaying;
    private long playStartedAt;
    private boolean announceActive;
    private boolean announceStartConversation;
    private volatile boolean mediaActive;
    private volatile boolean external;

    private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<Runnable>();
    private volatile boolean running;
    private Thread worker;
    private final ThreadLocal<Boolean> inLogTap = new ThreadLocal<Boolean>();
    private final Dbg.Sink logTap = new Dbg.Sink() {
        public void d(String m) {
            sendLog(m);
        }
    };

    /**
     * @param mac       12 hex digits, no separators
     * @param media     plays the URLs; null for a satellite without a media player
     * @param wakeMode  WAKE_LOCAL or WAKE_HOME_ASSISTANT
     */
    public EsphomeSatellite(String name, String friendlyName, String mac, String model, String appVersion,
                            MediaBackend media, int wakeMode, String wakeName) {
        this.name = name;
        this.friendlyName = friendlyName;
        this.mac = mac;
        this.model = model;
        this.appVersion = appVersion;
        this.media = media;
        this.wakeMode = wakeMode;
        this.wakeName = wakeName == null ? "" : wakeName;
        status.pipeline = "idle";
        status.speaker = media == null ? "" : "idle";
    }

    /** Starts the worker thread. Call before the server accepts connections. */
    public void start() {
        running = true;
        if (media != null) {
            media.setListener(new MediaBackend.Listener() {
                public void onStateChanged(final int s) {
                    post(new Runnable() {
                        public void run() {
                            onBackendState(s);
                        }
                    });
                }
            });
        }
        worker = new Thread(new Runnable() {
            public void run() {
                workLoop();
            }
        }, "esphome-worker");
        worker.setDaemon(true);
        worker.start();
    }

    private void workLoop() {
        while (running) {
            try {
                Runnable r = tasks.poll(200, TimeUnit.MILLISECONDS);
                if (r != null) {
                    r.run();
                }
                tick();
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                Dbg.d("ESPHome: worker error: " + e);
            }
            try {
                pushEntityStates();
            } catch (RuntimeException e) {
                Dbg.d("ESPHome: cannot send entity states: " + e);
            }
        }
    }

    /**
     * Shows the settings and the samples to Home Assistant as entities. Call before start(). Without
     * this the device has only the satellite and the media player.
     */
    public void setControls(DeviceControls c) {
        ents.clear();
        controls = c;
        if (c == null) {
            return;
        }
        ents.add(new Ent(K_BUTTON, "record_sample", KEY_RECORD_SAMPLE, "Record sample", "mdi:microphone-plus", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_BUTTON, "clear_samples", KEY_CLEAR_SAMPLES, "Clear samples", "mdi:delete-sweep", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_BUTTON, "remove_last_sample", KEY_REMOVE_LAST_SAMPLE, "Remove last sample", "mdi:undo", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_BUTTON, "talk_now", KEY_TALK_NOW, "Talk now", "mdi:message-processing", Msg.CATEGORY_NONE));
        ents.add(new Ent(K_SWITCH, "wake_word_detection", KEY_WAKE_DETECTION, "Wake word detection", "mdi:ear-hearing", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_NUMBER, "sensitivity", KEY_SENSITIVITY, "Sensitivity", "mdi:tune", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_NUMBER, "microphone_gain", KEY_MICROPHONE_GAIN, "Microphone gain", "mdi:microphone", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_SELECT, "wake_word_engine", KEY_WAKE_ENGINE, "Wake word engine", "mdi:cog", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_TEXT, "wake_phrase", KEY_WAKE_PHRASE, "Wake phrase", "mdi:format-text", Msg.CATEGORY_CONFIG));
        ents.add(new Ent(K_SENSOR, "samples", KEY_SAMPLES, "Samples", "mdi:counter", Msg.CATEGORY_DIAGNOSTIC));
        ents.add(new Ent(K_SENSOR, "match_threshold", KEY_MATCH_THRESHOLD, "Match threshold", "mdi:target", Msg.CATEGORY_DIAGNOSTIC));
        Ent score = new Ent(K_SENSOR, "match_score", KEY_MATCH_SCORE, "Live match score", "mdi:chart-line", Msg.CATEGORY_DIAGNOSTIC);
        score.disabledByDefault = true; // changes all the time, Home Assistant would record every change
        score.minIntervalMs = 500;
        ents.add(score);
        ents.add(new Ent(K_SENSOR, "detections", KEY_DETECTIONS, "Detections", "mdi:counter", Msg.CATEGORY_DIAGNOSTIC));
        ents.add(new Ent(K_TEXT_SENSOR, "recording_status", KEY_RECORDING_STATUS, "Recording status", "mdi:record-rec", Msg.CATEGORY_DIAGNOSTIC));
        ents.add(new Ent(K_TEXT_SENSOR, "last_detection", KEY_LAST_DETECTION, "Last detection", "mdi:clock-outline", Msg.CATEGORY_DIAGNOSTIC));
        ents.add(new Ent(K_TEXT_SENSOR, "microphone", KEY_MICROPHONE, "Microphone", "mdi:microphone-message", Msg.CATEGORY_DIAGNOSTIC));
    }

    /**
     * Changes where the wake word is heard while the phone runs: WAKE_LOCAL (the recorded phrase, on this
     * phone) or WAKE_HOME_ASSISTANT (openWakeWord, the phone streams the microphone).
     */
    public void setWakeMode(int mode) {
        if (mode != WAKE_LOCAL && mode != WAKE_HOME_ASSISTANT) {
            return;
        }
        synchronized (this) {
            if (mode == wakeMode) {
                return;
            }
            wakeMode = mode;
            failStreak = 0;
            haUnavailable = false;
            rearmAt = System.currentTimeMillis();
            if (phase != IDLE && wakeStage) {
                endRunLocked(true); // a run that only waits for the wake word goes away
            }
        }
        Dbg.d("ESPHome: the wake word is now heard " + (mode == WAKE_LOCAL ? "on this phone" : "by Home Assistant"));
        DeviceControls dc = controls;
        if (dc != null) {
            dc.setWakeEngine(mode);
        }
    }

    public int wakeMode() {
        return wakeMode;
    }

    private void post(Runnable r) {
        tasks.add(r);
    }

    public void shutdown() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
        List<ApiConnection> copy;
        synchronized (this) {
            copy = new ArrayList<ApiConnection>(conns);
            conns.clear();
            voiceConn = null;
            phase = IDLE;
            playQueue.clear();
            queuePlaying = false;
            announceActive = false;
            status.connected = false;
            status.peer = "";
            status.pipeline = "idle";
        }
        for (int i = 0; i < copy.size(); i++) {
            copy.get(i).close();
        }
        if (Dbg.tap == logTap) {
            Dbg.tap = null;
        }
    }

    // ------------------------------------------------------------------ VoiceCore

    public synchronized boolean isBusy() {
        return phase != IDLE || queuePlaying || announceActive || mediaActive || external;
    }

    public boolean localWakeWord() {
        return wakeMode == WAKE_LOCAL;
    }

    public void setExternalAudio(boolean playing) {
        external = playing;
    }

    public Status status() {
        return status;
    }

    /** The wake word was heard on this phone, or the talk button was pressed. */
    public synchronized boolean onWakeDetected(String phrase) {
        if (voiceConn == null || voiceConn.isClosed() || queuePlaying || announceActive || mediaActive) {
            return false;
        }
        if (phase != IDLE && !(phase == STREAMING && wakeStage)) {
            return false;
        }
        if (phase != IDLE) {
            endRunLocked(true); // the talk button while Home Assistant waits for the wake word
        }
        beginRunLocked(false, phrase, false);
        return true;
    }

    /** 16 kHz mono 16-bit samples from the microphone. */
    public void onMicChunk(short[] pcm, int n) {
        ApiConnection c;
        synchronized (this) {
            if (phase != STREAMING || voiceConn == null) {
                return;
            }
            c = voiceConn;
        }
        byte[] bytes = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            bytes[2 * i] = (byte) (pcm[i] & 0xff);
            bytes[2 * i + 1] = (byte) ((pcm[i] >> 8) & 0xff);
        }
        c.sendAudio(Msg.VOICE_ASSISTANT_AUDIO, Msg.voiceAudio(bytes, 0, bytes.length));
    }

    // ------------------------------------------------------------------ connections

    public void onConnected(ApiConnection c) {
        synchronized (this) {
            conns.add(c);
            status.connected = true;
            status.peer = c.peer();
        }
        Dbg.d("ESPHome API: client connected from " + c.peer());
    }

    public void onClosed(ApiConnection c) {
        synchronized (this) {
            conns.remove(c);
            if (c == voiceConn) {
                voiceConn = null;
                resetRunLocked();
            }
            if (conns.isEmpty()) {
                status.connected = false;
                status.peer = "";
            } else {
                status.peer = conns.iterator().next().peer();
            }
        }
        updateLogTap();
        Dbg.d("ESPHome API: client " + c.peer() + " disconnected");
    }

    public void onFrame(ApiConnection c, int type, byte[] payload) {
        switch (type) {
            case Msg.HELLO_REQUEST: {
                Msg.Hello h = Msg.parseHello(payload);
                Dbg.d("ESPHome API: client '" + h.clientInfo + "' speaks API " + h.major + "." + h.minor);
                c.send(Msg.HELLO_RESPONSE, Msg.helloResponse(API_MAJOR, API_MINOR,
                        "Droid Dialogue Satellite " + appVersion, name));
                break;
            }
            case Msg.AUTHENTICATION_REQUEST:
                c.send(Msg.AUTHENTICATION_RESPONSE, Msg.empty()); // no password
                break;
            case Msg.DISCONNECT_REQUEST:
                c.sendAndClose(Msg.DISCONNECT_RESPONSE, Msg.empty());
                break;
            case Msg.PING_REQUEST:
                c.send(Msg.PING_RESPONSE, Msg.empty());
                break;
            case Msg.DEVICE_INFO_REQUEST:
                c.send(Msg.DEVICE_INFO_RESPONSE, Msg.deviceInfo(deviceInfo()));
                break;
            case Msg.LIST_ENTITIES_REQUEST:
                if (media != null) {
                    c.send(Msg.LIST_ENTITIES_MEDIA_PLAYER,
                            Msg.listMediaPlayer(MEDIA_OBJECT_ID, MEDIA_KEY, "Speaker", MEDIA_FEATURES));
                }
                for (int i = 0; i < ents.size(); i++) {
                    sendEntityList(c, ents.get(i));
                }
                c.send(Msg.LIST_ENTITIES_DONE, Msg.empty());
                break;
            case Msg.SUBSCRIBE_STATES_REQUEST:
                c.statesSubscribed = true;
                if (media != null) {
                    c.send(Msg.MEDIA_PLAYER_STATE, mediaStateMessage());
                }
                for (int i = 0; i < ents.size(); i++) {
                    Ent e = ents.get(i);
                    if (e.kind != K_BUTTON) {
                        c.send(stateType(e), stateMessage(e));
                    }
                }
                break;
            case Msg.SUBSCRIBE_LOGS_REQUEST:
                c.logLevel = Msg.parseSubscribeLogs(payload).level;
                updateLogTap();
                c.send(Msg.SUBSCRIBE_LOGS_RESPONSE, Msg.logLine(Msg.LOG_INFO,
                        "[I][droiddialogue]: log of " + name + " (Droid Dialogue Satellite " + appVersion + ")\n"));
                break;
            case Msg.MEDIA_PLAYER_COMMAND:
                handleMediaCommand(Msg.parseMediaCommand(payload));
                break;
            case Msg.BUTTON_COMMAND:
            case Msg.SWITCH_COMMAND:
            case Msg.NUMBER_COMMAND:
            case Msg.SELECT_COMMAND:
            case Msg.TEXT_COMMAND: {
                final int commandType = type;
                final Msg.EntityCommand command = Msg.parseEntityCommand(type, payload);
                post(new Runnable() {
                    public void run() {
                        applyEntityCommand(commandType, command);
                    }
                });
                break;
            }
            case Msg.SUBSCRIBE_VOICE_ASSISTANT:
                handleVoiceSubscribe(c, Msg.parseSubscribeVoice(payload));
                break;
            case Msg.VOICE_ASSISTANT_RESPONSE:
                handleVoiceResponse(c, Msg.parseVoiceResponse(payload));
                break;
            case Msg.VOICE_ASSISTANT_EVENT: {
                Msg.VoiceEvent e = Msg.parseVoiceEvent(payload);
                handleVoiceEvent(c, e);
                break;
            }
            case Msg.VOICE_ASSISTANT_ANNOUNCE_REQUEST:
                handleAnnounce(c, Msg.parseAnnounce(payload));
                break;
            case Msg.VOICE_ASSISTANT_CONFIG_REQUEST:
                c.send(Msg.VOICE_ASSISTANT_CONFIG_RESPONSE, configMessage());
                break;
            case Msg.VOICE_ASSISTANT_SET_CONFIG:
                Dbg.d("ESPHome API: active wake words set to " + Msg.parseSetConfig(payload));
                break;
            case Msg.SUBSCRIBE_HA_SERVICES_REQUEST:
            case Msg.SUBSCRIBE_HA_STATES_REQUEST:
            case Msg.GET_TIME_RESPONSE:
            case Msg.VOICE_ASSISTANT_AUDIO:
                break; // nothing to do for these
            default:
                Dbg.d("ESPHome API: ignoring message type " + type);
                break;
        }
    }

    // ------------------------------------------------------------------ settings and samples as entities

    private String wakePhrase() {
        DeviceControls dc = controls;
        String p = dc == null ? wakeName : dc.wakePhrase();
        return p == null ? "" : p;
    }

    private void sendEntityList(ApiConnection c, Ent e) {
        switch (e.kind) {
            case K_BUTTON:
                c.send(Msg.LIST_ENTITIES_BUTTON, Msg.listButton(e.id, e.key, e.name, e.icon, e.category));
                break;
            case K_SWITCH:
                c.send(Msg.LIST_ENTITIES_SWITCH, Msg.listSwitch(e.id, e.key, e.name, e.icon, e.category));
                break;
            case K_NUMBER:
                if (e.key == KEY_SENSITIVITY) {
                    c.send(Msg.LIST_ENTITIES_NUMBER, Msg.listNumber(e.id, e.key, e.name, e.icon, 0f, 100f, 1f, "",
                            Msg.NUMBER_MODE_SLIDER, e.category));
                } else {
                    c.send(Msg.LIST_ENTITIES_NUMBER, Msg.listNumber(e.id, e.key, e.name, e.icon, 1f, 10f, 0.1f, "x",
                            Msg.NUMBER_MODE_SLIDER, e.category));
                }
                break;
            case K_SELECT:
                c.send(Msg.LIST_ENTITIES_SELECT, Msg.listSelect(e.id, e.key, e.name, e.icon,
                        Arrays.asList(ENGINE_PHONE, ENGINE_HOME_ASSISTANT), e.category));
                break;
            case K_TEXT:
                c.send(Msg.LIST_ENTITIES_TEXT, Msg.listText(e.id, e.key, e.name, e.icon, 1, MAX_PHRASE_LENGTH, e.category));
                break;
            case K_SENSOR: {
                int decimals = e.key == KEY_SAMPLES || e.key == KEY_DETECTIONS ? 0 : 1;
                int stateClass = e.key == KEY_DETECTIONS ? Msg.STATE_CLASS_TOTAL_INCREASING : Msg.STATE_CLASS_MEASUREMENT;
                c.send(Msg.LIST_ENTITIES_SENSOR, Msg.listSensor(e.id, e.key, e.name, e.icon, "", decimals, stateClass,
                        e.disabledByDefault, e.category));
                break;
            }
            default:
                c.send(Msg.LIST_ENTITIES_TEXT_SENSOR, Msg.listTextSensor(e.id, e.key, e.name, e.icon, e.category));
                break;
        }
    }

    private static int stateType(Ent e) {
        switch (e.kind) {
            case K_SWITCH:
                return Msg.SWITCH_STATE;
            case K_NUMBER:
                return Msg.NUMBER_STATE;
            case K_SELECT:
                return Msg.SELECT_STATE;
            case K_TEXT:
                return Msg.TEXT_STATE;
            case K_SENSOR:
                return Msg.SENSOR_STATE;
            default:
                return Msg.TEXT_SENSOR_STATE;
        }
    }

    private static float oneDecimal(double v) {
        return Math.round(v * 10.0) / 10f;
    }

    private byte[] textOrMissing(int key, String text) {
        return text == null || text.length() == 0 ? Msg.textState(key, "", true) : Msg.textState(key, text, false);
    }

    /** The current state of an entity as the message Home Assistant gets. Not for buttons. */
    private byte[] stateMessage(Ent e) {
        DeviceControls dc = controls;
        switch (e.key) {
            case KEY_WAKE_DETECTION:
                return Msg.switchState(e.key, dc.wakeEnabled());
            case KEY_SENSITIVITY:
                return Msg.numberState(e.key, dc.sensitivity(), false);
            case KEY_MICROPHONE_GAIN:
                return Msg.numberState(e.key, dc.gainTenths() / 10f, false);
            case KEY_WAKE_ENGINE:
                return Msg.textState(e.key, wakeMode == WAKE_HOME_ASSISTANT ? ENGINE_HOME_ASSISTANT : ENGINE_PHONE, false);
            case KEY_WAKE_PHRASE:
                return Msg.textState(e.key, dc.wakePhrase(), false);
            case KEY_SAMPLES:
                return Msg.sensorState(e.key, dc.sampleCount(), false);
            case KEY_MATCH_THRESHOLD: {
                double t = dc.threshold();
                boolean missing = !(t > 0 && t < 1e9);
                return Msg.sensorState(e.key, missing ? 0f : oneDecimal(t), missing);
            }
            case KEY_MATCH_SCORE: {
                double v = dc.liveScore();
                boolean missing = !(v >= 0 && v < 1e9);
                return Msg.sensorState(e.key, missing ? 0f : oneDecimal(v), missing);
            }
            case KEY_DETECTIONS:
                return Msg.sensorState(e.key, dc.detections(), false);
            case KEY_RECORDING_STATUS:
                return textOrMissing(e.key, dc.recordingStatus());
            case KEY_LAST_DETECTION:
                return textOrMissing(e.key, dc.lastDetection());
            default:
                return textOrMissing(e.key, dc.microphone());
        }
    }

    /** Sends the entities whose state changed to every client that subscribed to states. Worker thread. */
    private void pushEntityStates() {
        if (ents.isEmpty() || controls == null) {
            return;
        }
        List<ApiConnection> subscribers = new ArrayList<ApiConnection>();
        synchronized (this) {
            for (ApiConnection c : conns) {
                if (c.statesSubscribed && !c.isClosed()) {
                    subscribers.add(c);
                }
            }
        }
        if (subscribers.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < ents.size(); i++) {
            Ent e = ents.get(i);
            if (e.kind == K_BUTTON) {
                continue;
            }
            byte[] m = stateMessage(e);
            if (Arrays.equals(m, e.last)) {
                continue;
            }
            if (e.last != null && e.minIntervalMs > 0 && now - e.lastAt < e.minIntervalMs) {
                continue;
            }
            e.last = m;
            e.lastAt = now;
            int type = stateType(e);
            for (int j = 0; j < subscribers.size(); j++) {
                subscribers.get(j).send(type, m);
            }
        }
    }

    private Ent entity(int key, int kind) {
        for (int i = 0; i < ents.size(); i++) {
            Ent e = ents.get(i);
            if (e.key == key && e.kind == kind) {
                return e;
            }
        }
        return null;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Home Assistant pressed a button or changed a value. Worker thread. */
    private void applyEntityCommand(int type, Msg.EntityCommand c) {
        DeviceControls dc = controls;
        if (dc == null) {
            return;
        }
        int kind;
        switch (type) {
            case Msg.BUTTON_COMMAND:
                kind = K_BUTTON;
                break;
            case Msg.SWITCH_COMMAND:
                kind = K_SWITCH;
                break;
            case Msg.NUMBER_COMMAND:
                kind = K_NUMBER;
                break;
            case Msg.SELECT_COMMAND:
                kind = K_SELECT;
                break;
            default:
                kind = K_TEXT;
                break;
        }
        Ent e = entity(c.key, kind);
        if (e == null) {
            Dbg.d("ESPHome API: a command for an entity we do not have (key " + c.key + ")");
            return;
        }
        switch (e.key) {
            case KEY_RECORD_SAMPLE:
                dc.recordSample();
                break;
            case KEY_CLEAR_SAMPLES:
                dc.clearSamples();
                break;
            case KEY_REMOVE_LAST_SAMPLE:
                dc.removeLastSample();
                break;
            case KEY_TALK_NOW:
                if (!onWakeDetected(wakePhrase())) {
                    Dbg.d("ESPHome: talk now ignored, Home Assistant is not connected or a request is running");
                }
                break;
            case KEY_WAKE_DETECTION:
                dc.setWakeEnabled(c.on);
                break;
            case KEY_SENSITIVITY:
                if (!Float.isNaN(c.number)) {
                    dc.setSensitivity(clamp(Math.round(c.number), 0, 100));
                }
                break;
            case KEY_MICROPHONE_GAIN:
                if (!Float.isNaN(c.number)) {
                    dc.setGainTenths(clamp(Math.round(c.number * 10f), 10, 100));
                }
                break;
            case KEY_WAKE_ENGINE:
                if (ENGINE_HOME_ASSISTANT.equals(c.text)) {
                    setWakeMode(WAKE_HOME_ASSISTANT);
                } else if (ENGINE_PHONE.equals(c.text)) {
                    setWakeMode(WAKE_LOCAL);
                } else {
                    Dbg.d("ESPHome API: unknown wake word engine '" + c.text + "'");
                }
                break;
            case KEY_WAKE_PHRASE: {
                String phrase = c.text == null ? "" : c.text.trim();
                if (phrase.length() > MAX_PHRASE_LENGTH) {
                    phrase = phrase.substring(0, MAX_PHRASE_LENGTH).trim();
                }
                if (phrase.length() > 0) {
                    dc.setWakePhrase(phrase);
                }
                break;
            }
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ descriptions

    private static final int MEDIA_FEATURES = Msg.MPF_PAUSE | Msg.MPF_VOLUME_SET | Msg.MPF_VOLUME_MUTE
            | Msg.MPF_PLAY_MEDIA | Msg.MPF_STOP | Msg.MPF_PLAY | Msg.MPF_MEDIA_ANNOUNCE | Msg.MPF_BROWSE_MEDIA;

    Msg.DeviceInfo deviceInfo() {
        Msg.DeviceInfo d = new Msg.DeviceInfo();
        d.name = name;
        d.friendlyName = friendlyName;
        d.macAddress = formatMac(mac);
        d.esphomeVersion = ESPHOME_VERSION;
        d.compilationTime = "Droid Dialogue Satellite " + appVersion;
        d.model = model;
        d.manufacturer = "Droid Dialogue";
        d.voiceFlags = Msg.FEATURE_VOICE_ASSISTANT | Msg.FEATURE_API_AUDIO | Msg.FEATURE_ANNOUNCE
                | Msg.FEATURE_START_CONVERSATION;
        return d;
    }

    /**
     * A stable MAC address (12 lowercase hex digits) made from the id of this installation. Home Assistant
     * identifies an ESPHome device by its MAC address. The first byte marks it as locally administered
     * and unicast, so it can never clash with a real network card.
     */
    public static String macFromId(String id) {
        StringBuilder hex = new StringBuilder();
        String lower = (id == null ? "" : id).toLowerCase(Locale.US);
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if ((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f')) {
                hex.append(ch);
            }
        }
        while (hex.length() < 12) {
            hex.append('0');
        }
        int first = (Integer.parseInt(hex.substring(0, 2), 16) & 0xFE) | 0x02;
        return String.format(Locale.US, "%02x", first) + hex.substring(2, 12);
    }

    /** An ESPHome style node name (lowercase letters, digits, hyphens) from the phone model and the MAC. */
    public static String nodeName(String model, String mac) {
        String m = model == null ? "" : model.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (m.length() > 18) {
            m = m.substring(0, 18).replaceAll("-+$", "");
        }
        if (m.length() == 0) {
            m = "android";
        }
        return "droid-dialogue-" + m + "-" + mac.substring(Math.max(0, mac.length() - 4));
    }

    /** "0a1b2c3d4e5f" becomes "0A:1B:2C:3D:4E:5F". */
    public static String formatMac(String hex12) {
        String h = hex12.toUpperCase(Locale.US);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < h.length(); i += 2) {
            if (sb.length() > 0) {
                sb.append(':');
            }
            sb.append(h, i, i + 2);
        }
        return sb.toString();
    }

    private byte[] configMessage() {
        List<Msg.WakeWord> available = new ArrayList<Msg.WakeWord>();
        List<String> active = new ArrayList<String>();
        int max = 0;
        String phrase = wakePhrase();
        if (wakeMode == WAKE_LOCAL && phrase.length() > 0) {
            available.add(new Msg.WakeWord(LOCAL_WAKE_ID, phrase));
            active.add(LOCAL_WAKE_ID);
            max = 1;
        }
        return Msg.configResponse(available, active, max);
    }

    // ------------------------------------------------------------------ voice subscription and runs

    private void handleVoiceSubscribe(ApiConnection c, Msg.SubscribeVoice s) {
        synchronized (this) {
            if (s.subscribe) {
                if (voiceConn != null && voiceConn != c) {
                    resetRunLocked();
                }
                voiceConn = c;
                haUnavailable = false;
                failStreak = 0;
                rearmAt = System.currentTimeMillis();
                Dbg.d("ESPHome API: voice assistant subscribed" + (wakeMode == WAKE_HOME_ASSISTANT
                        ? ", wake word is detected by Home Assistant" : ", wake word is detected on this phone"));
            } else if (voiceConn == c) {
                voiceConn = null;
                resetRunLocked();
            }
        }
    }

    private void setPipeline(String s) {
        status.pipeline = s;
    }

    private void beginRunLocked(boolean useWakeWord, String phrase, boolean continuing) {
        ApiConnection c = voiceConn;
        if (c == null) {
            return;
        }
        long now = System.currentTimeMillis();
        String conv = continuing ? conversationId : "";
        int flags = Msg.REQUEST_USE_VAD | (useWakeWord ? Msg.REQUEST_USE_WAKE_WORD : 0);
        c.send(Msg.VOICE_ASSISTANT_REQUEST, Msg.voiceRequest(true, conv, flags, useWakeWord ? "" : phrase));
        phase = STARTING;
        phaseSince = now;
        runStartedAt = now;
        wakeStage = useWakeWord;
        continueConversation = false;
        setPipeline("starting");
        Dbg.d(useWakeWord ? "ESPHome: waiting for the wake word in Home Assistant"
                : "ESPHome: starting a request ('" + phrase + "')");
    }

    private void endRunLocked(boolean tellHomeAssistant) {
        if (phase == IDLE) {
            return;
        }
        if (tellHomeAssistant && voiceConn != null) {
            voiceConn.send(Msg.VOICE_ASSISTANT_REQUEST, Msg.voiceRequest(false, "", 0, ""));
        }
        phase = IDLE;
        wakeStage = false;
        setPipeline(queuePlaying || announceActive ? "speaking" : "idle");
    }

    private void resetRunLocked() {
        phase = IDLE;
        wakeStage = false;
        continueConversation = false;
        playQueue.clear();
        queuePlaying = false;
        announceActive = false;
        setPipeline("idle");
        if (media != null) {
            post(new Runnable() {
                public void run() {
                    try {
                        media.stop();
                    } catch (RuntimeException e) {
                        // nothing was playing
                    }
                }
            });
        }
    }

    private void handleVoiceResponse(ApiConnection c, Msg.VoiceResponse r) {
        synchronized (this) {
            if (c != voiceConn || phase != STARTING) {
                return;
            }
            if (r.error) {
                Dbg.d("ESPHome: Home Assistant refused the request");
                phase = IDLE;
                wakeStage = false;
                failStreak++;
                rearmAt = System.currentTimeMillis() + backoffLocked();
                setPipeline("idle");
                return;
            }
            long now = System.currentTimeMillis();
            phase = STREAMING;
            phaseSince = now;
            sttStartedAt = now;
            setPipeline(wakeStage ? "waiting for wake word" : "listening");
        }
    }

    private void handleVoiceEvent(ApiConnection c, Msg.VoiceEvent e) {
        String url = null;
        synchronized (this) {
            if (c != voiceConn) {
                return;
            }
            long now = System.currentTimeMillis();
            switch (e.type) {
                case Msg.EVENT_RUN_START:
                    status.lastEvent = "run-start";
                    break;
                case Msg.EVENT_WAKE_WORD_START:
                    status.lastEvent = "wake-word-start";
                    break;
                case Msg.EVENT_WAKE_WORD_END:
                    status.lastEvent = "wake-word-end";
                    if (phase == STREAMING && wakeStage) {
                        wakeStage = false;
                        sttStartedAt = now;
                        failStreak = 0;
                        setPipeline("listening");
                        Dbg.d("ESPHome: Home Assistant heard the wake word");
                    }
                    break;
                case Msg.EVENT_STT_START:
                    status.lastEvent = "stt-start";
                    break;
                case Msg.EVENT_STT_VAD_START:
                    status.lastEvent = "stt-vad-start";
                    break;
                case Msg.EVENT_STT_VAD_END:
                case Msg.EVENT_STT_END:
                    status.lastEvent = e.type == Msg.EVENT_STT_END ? "stt-end" : "stt-vad-end";
                    if (phase == STREAMING && !wakeStage) {
                        phase = THINKING;
                        phaseSince = now;
                        setPipeline("thinking");
                    }
                    break;
                case Msg.EVENT_INTENT_START:
                    status.lastEvent = "intent-start";
                    break;
                case Msg.EVENT_INTENT_END:
                    status.lastEvent = "intent-end";
                    if (e.data.containsKey("conversation_id")) {
                        conversationId = e.data.get("conversation_id");
                    }
                    continueConversation = "1".equals(e.data.get("continue_conversation"));
                    break;
                case Msg.EVENT_TTS_START:
                    status.lastEvent = "tts-start";
                    break;
                case Msg.EVENT_TTS_END:
                    status.lastEvent = "tts-end";
                    url = e.data.get("url");
                    if (phase == STREAMING || phase == STARTING) {
                        phase = THINKING;
                        phaseSince = now;
                    }
                    break;
                case Msg.EVENT_TTS_STREAM_START:
                case Msg.EVENT_TTS_STREAM_END:
                case Msg.EVENT_INTENT_PROGRESS:
                    break;
                case Msg.EVENT_RUN_END:
                    status.lastEvent = "run-end";
                    onRunEndLocked(now);
                    break;
                case Msg.EVENT_ERROR:
                    onErrorLocked(e, now);
                    break;
                default:
                    break;
            }
        }
        if (url != null && url.length() > 0) {
            enqueuePlay(url);
        }
    }

    private void onRunEndLocked(long now) {
        boolean hotLoop = wakeStage && now - runStartedAt < healthyRunMs;
        if (phase != IDLE) {
            phase = IDLE;
        }
        wakeStage = false;
        if (hotLoop) {
            failStreak++;
        } else {
            failStreak = 0;
        }
        rearmAt = now + (failStreak == 0 ? rearmDelayMs : backoffLocked());
        setPipeline(queuePlaying || announceActive ? "speaking" : "idle");
    }

    private void onErrorLocked(Msg.VoiceEvent e, long now) {
        String code = e.data.containsKey("code") ? e.data.get("code") : "";
        status.lastEvent = "error " + code;
        if ("wake-word-timeout".equals(code) || "wake_word_detection_aborted".equals(code)
                || "no_wake_word".equals(code) || "no-wake-word".equals(code)) {
            return; // the run-end that follows ends the run
        }
        Dbg.d("ESPHome: pipeline error " + code + ": " + e.data.get("message"));
        if ("wake-provider-missing".equals(code) || "wake-engine-missing".equals(code)) {
            haUnavailable = true;
            Dbg.d("ESPHome: Home Assistant has no wake word engine. Install openWakeWord and select it in the Assist pipeline.");
        }
        phase = IDLE;
        wakeStage = false;
        failStreak++;
        rearmAt = now + backoffLocked();
        setPipeline(queuePlaying || announceActive ? "speaking" : "idle");
    }

    private long backoffLocked() {
        long d = 1000L << Math.min(Math.max(failStreak, 1), 6);
        return Math.min(d, rearmMaxDelayMs);
    }

    /** What the screen says when Home Assistant cannot detect wake words for us. */
    public synchronized String problem() {
        return haUnavailable ? "Home Assistant has no wake word engine (install openWakeWord and select it in the Assist pipeline)" : "";
    }

    // ------------------------------------------------------------------ timers (worker thread)

    private void tick() {
        boolean stopMedia = false;
        synchronized (this) {
            long now = System.currentTimeMillis();
            if (phase == STARTING && now - phaseSince > requestTimeoutMs) {
                Dbg.d("ESPHome: Home Assistant did not answer the request");
                phase = IDLE;
                wakeStage = false;
                failStreak++;
                rearmAt = now + backoffLocked();
                setPipeline("idle");
            } else if (phase == STREAMING && !wakeStage && now - sttStartedAt > maxListenMs) {
                Dbg.d("ESPHome: listened long enough, stopping");
                if (voiceConn != null) {
                    voiceConn.send(Msg.VOICE_ASSISTANT_REQUEST, Msg.voiceRequest(false, "", 0, ""));
                }
                phase = THINKING;
                phaseSince = now;
                setPipeline("thinking");
            } else if (phase == THINKING && now - phaseSince > pipelineTimeoutMs) {
                Dbg.d("ESPHome: no answer from Home Assistant, giving up");
                phase = IDLE;
                setPipeline(queuePlaying || announceActive ? "speaking" : "idle");
            }
            if (queuePlaying && now - playStartedAt > playTimeoutMs) {
                Dbg.d("ESPHome: playback takes too long, stopping it");
                cancelQueueLocked(false);
                stopMedia = true;
            }
            if (phase == IDLE && wakeMode == WAKE_HOME_ASSISTANT && voiceConn != null && !haUnavailable
                    && !queuePlaying && !announceActive && !mediaActive && !external && now >= rearmAt) {
                beginRunLocked(true, "", false);
            }
        }
        if (stopMedia && media != null) {
            try {
                media.stop();
            } catch (RuntimeException e) {
                // nothing was playing
            }
        }
    }

    // ------------------------------------------------------------------ playback

    private void enqueuePlay(String url) {
        synchronized (this) {
            playQueue.add(url);
            setPipeline("speaking");
        }
        post(new Runnable() {
            public void run() {
                playNext();
            }
        });
    }

    /** Worker thread. Starts the next queued URL when nothing of ours is playing. */
    private void playNext() {
        String url;
        synchronized (this) {
            if (queuePlaying || playQueue.isEmpty()) {
                return;
            }
            url = playQueue.removeFirst();
            queuePlaying = true;
            reachedPlaying = false;
            playStartedAt = System.currentTimeMillis();
            setPipeline("speaking");
        }
        if (media == null) {
            onItemDone(false);
            return;
        }
        try {
            media.setUri(url);
            media.play();
            Dbg.d("ESPHome: playing " + url);
        } catch (RuntimeException e) {
            Dbg.d("ESPHome: cannot play " + url + ": " + e);
            onItemDone(false);
        }
    }

    /** Worker thread: the backend changed state. */
    private void onBackendState(int s) {
        int cur = media.getState();
        mediaActive = cur == MediaBackend.PLAYING || cur == MediaBackend.LOADING;
        status.speaker = label(cur);
        boolean done = false;
        boolean ok = false;
        synchronized (this) {
            if (s == MediaBackend.PLAYING) {
                reachedPlaying = true;
            }
            // judge by the current state: the events of replacing the media are old news by now
            if (queuePlaying && (cur == MediaBackend.STOPPED || cur == MediaBackend.NO_MEDIA)) {
                done = true;
                ok = reachedPlaying;
            }
        }
        broadcastMediaState();
        if (done) {
            onItemDone(ok);
        }
    }

    private static String label(int s) {
        switch (s) {
            case MediaBackend.PLAYING:
                return "playing";
            case MediaBackend.PAUSED:
                return "paused";
            case MediaBackend.LOADING:
                return "loading";
            default:
                return "idle";
        }
    }

    /** A queued URL finished (or failed). */
    private void onItemDone(boolean ok) {
        boolean more;
        synchronized (this) {
            queuePlaying = false;
            more = !playQueue.isEmpty();
            if (more) {
                post(new Runnable() {
                    public void run() {
                        playNext();
                    }
                });
                return;
            }
            boolean wasAnnounce = announceActive;
            boolean startConversation = announceStartConversation;
            announceActive = false;
            announceStartConversation = false;
            if (wasAnnounce && voiceConn != null) {
                voiceConn.send(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, Msg.announceFinished(ok));
            }
            long now = System.currentTimeMillis();
            rearmAt = now + rearmDelayMs; // let the tail of the sound die away before listening again
            boolean again = continueConversation || (wasAnnounce && startConversation);
            continueConversation = false;
            if (phase == IDLE) {
                setPipeline("idle");
                if (again && voiceConn != null) {
                    beginRunLocked(false, wakeName.length() > 0 ? wakeName : "conversation", true);
                }
            }
        }
    }

    /** Forgets everything queued. With `report` an active announcement is reported as failed. */
    private void cancelQueueLocked(boolean report) {
        playQueue.clear();
        queuePlaying = false;
        if (announceActive && voiceConn != null) {
            voiceConn.send(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, Msg.announceFinished(false));
        }
        announceActive = false;
        announceStartConversation = false;
        if (phase == IDLE) {
            setPipeline("idle");
        }
    }

    private void handleAnnounce(ApiConnection c, Msg.Announce a) {
        synchronized (this) {
            if (c != voiceConn && voiceConn != null) {
                return;
            }
            if (phase != IDLE) {
                endRunLocked(true); // an announcement interrupts listening
            }
            if (queuePlaying) {
                playQueue.clear();
                queuePlaying = false;
            }
            Dbg.d("ESPHome: announcement" + (a.text.length() > 0 ? " '" + a.text + "'" : ""));
            if (a.mediaId.length() == 0 && a.preannounceMediaId.length() == 0) {
                c.send(Msg.VOICE_ASSISTANT_ANNOUNCE_FINISHED, Msg.announceFinished(true));
                if (a.startConversation && voiceConn != null) {
                    beginRunLocked(false, "conversation", false);
                }
                return;
            }
            announceActive = true;
            announceStartConversation = a.startConversation;
            if (a.preannounceMediaId.length() > 0) {
                playQueue.add(a.preannounceMediaId);
            }
            if (a.mediaId.length() > 0) {
                playQueue.add(a.mediaId);
            }
            setPipeline("speaking");
        }
        post(new Runnable() {
            public void run() {
                playNext();
            }
        });
    }

    // ------------------------------------------------------------------ the media player entity

    private void handleMediaCommand(Msg.MediaCommand m) {
        if (media == null || (m.key != 0 && m.key != MEDIA_KEY)) {
            return;
        }
        try {
            if (m.hasVolume) {
                int pct = Math.round(Math.max(0f, Math.min(1f, m.volume)) * 100f);
                media.setVolume(pct);
            }
            if (m.hasMediaUrl && m.mediaUrl.length() > 0) {
                synchronized (this) {
                    cancelQueueLocked(true);
                }
                media.setUri(m.mediaUrl);
                media.play();
            }
            if (m.hasCommand) {
                switch (m.command) {
                    case Msg.MP_PLAY:
                        media.play();
                        break;
                    case Msg.MP_PAUSE:
                        media.pause();
                        break;
                    case Msg.MP_STOP:
                        synchronized (this) {
                            cancelQueueLocked(true);
                        }
                        media.stop();
                        break;
                    case Msg.MP_MUTE:
                        media.setMuted(true);
                        break;
                    case Msg.MP_UNMUTE:
                        media.setMuted(false);
                        break;
                    case Msg.MP_TOGGLE:
                        if (media.getState() == MediaBackend.PLAYING) {
                            media.pause();
                        } else {
                            media.play();
                        }
                        break;
                    case Msg.MP_VOLUME_UP:
                        media.setVolume(Math.min(100, media.getVolume() + 10));
                        break;
                    case Msg.MP_VOLUME_DOWN:
                        media.setVolume(Math.max(0, media.getVolume() - 10));
                        break;
                    default:
                        break; // enqueue, repeat, playlist and power commands are not supported
                }
            }
        } catch (RuntimeException e) {
            Dbg.d("ESPHome: media command failed: " + e);
        }
        broadcastMediaState();
    }

    private byte[] mediaStateMessage() {
        int cur = media.getState();
        int state;
        if (cur == MediaBackend.PLAYING || cur == MediaBackend.LOADING) {
            state = Msg.MP_STATE_PLAYING;
        } else if (cur == MediaBackend.PAUSED) {
            state = Msg.MP_STATE_PAUSED;
        } else {
            state = Msg.MP_STATE_IDLE;
        }
        return Msg.mediaPlayerState(MEDIA_KEY, state, media.getVolume() / 100f, media.isMuted());
    }

    private void broadcastMediaState() {
        if (media == null) {
            return;
        }
        List<ApiConnection> copy;
        synchronized (this) {
            copy = new ArrayList<ApiConnection>(conns);
        }
        byte[] msg = mediaStateMessage();
        for (int i = 0; i < copy.size(); i++) {
            if (copy.get(i).statesSubscribed) {
                copy.get(i).send(Msg.MEDIA_PLAYER_STATE, msg);
            }
        }
    }

    // ------------------------------------------------------------------ log viewer

    private void updateLogTap() {
        boolean any = false;
        synchronized (this) {
            for (ApiConnection c : conns) {
                if (c.logLevel >= 0) {
                    any = true;
                }
            }
        }
        if (any) {
            Dbg.tap = logTap;
        } else if (Dbg.tap == logTap) {
            Dbg.tap = null;
        }
    }

    private void sendLog(String m) {
        if (inLogTap.get() != null) {
            return;
        }
        inLogTap.set(Boolean.TRUE);
        try {
            List<ApiConnection> copy;
            synchronized (this) {
                copy = new ArrayList<ApiConnection>(conns);
            }
            byte[] line = null;
            for (int i = 0; i < copy.size(); i++) {
                if (copy.get(i).logLevel >= Msg.LOG_INFO) {
                    if (line == null) {
                        line = Msg.logLine(Msg.LOG_INFO, "[I][droiddialogue]: " + m + "\n");
                    }
                    copy.get(i).send(Msg.SUBSCRIBE_LOGS_RESPONSE, line);
                }
            }
        } finally {
            inLogTap.remove();
        }
    }
}
