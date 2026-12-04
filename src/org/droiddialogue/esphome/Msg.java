package org.droiddialogue.esphome;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The messages of the ESPHome native API that this app sends and understands: type numbers, enum
 * values and field numbers as ESPHome defines them (api.proto), with a builder for every message the
 * app sends and a parser for every message it receives. The parsers and builders for the other
 * direction exist as well, they are what the tests use to play Home Assistant.
 */
public final class Msg {
    private Msg() {
    }

    // ------------------------------------------------------------------ message types

    public static final int HELLO_REQUEST = 1;
    public static final int HELLO_RESPONSE = 2;
    public static final int AUTHENTICATION_REQUEST = 3;
    public static final int AUTHENTICATION_RESPONSE = 4;
    public static final int DISCONNECT_REQUEST = 5;
    public static final int DISCONNECT_RESPONSE = 6;
    public static final int PING_REQUEST = 7;
    public static final int PING_RESPONSE = 8;
    public static final int DEVICE_INFO_REQUEST = 9;
    public static final int DEVICE_INFO_RESPONSE = 10;
    public static final int LIST_ENTITIES_REQUEST = 11;
    public static final int LIST_ENTITIES_DONE = 19;
    public static final int SUBSCRIBE_STATES_REQUEST = 20;
    public static final int SUBSCRIBE_LOGS_REQUEST = 28;
    public static final int SUBSCRIBE_LOGS_RESPONSE = 29;
    public static final int SUBSCRIBE_HA_SERVICES_REQUEST = 34;
    public static final int GET_TIME_REQUEST = 36;
    public static final int GET_TIME_RESPONSE = 37;
    public static final int SUBSCRIBE_HA_STATES_REQUEST = 38;
    public static final int LIST_ENTITIES_SENSOR = 16;
    public static final int LIST_ENTITIES_SWITCH = 17;
    public static final int LIST_ENTITIES_TEXT_SENSOR = 18;
    public static final int SENSOR_STATE = 25;
    public static final int SWITCH_STATE = 26;
    public static final int TEXT_SENSOR_STATE = 27;
    public static final int SWITCH_COMMAND = 33;
    public static final int LIST_ENTITIES_NUMBER = 49;
    public static final int NUMBER_STATE = 50;
    public static final int NUMBER_COMMAND = 51;
    public static final int LIST_ENTITIES_SELECT = 52;
    public static final int SELECT_STATE = 53;
    public static final int SELECT_COMMAND = 54;
    public static final int LIST_ENTITIES_BUTTON = 61;
    public static final int BUTTON_COMMAND = 62;
    public static final int LIST_ENTITIES_MEDIA_PLAYER = 63;
    public static final int MEDIA_PLAYER_STATE = 64;
    public static final int MEDIA_PLAYER_COMMAND = 65;
    public static final int SUBSCRIBE_VOICE_ASSISTANT = 89;
    public static final int VOICE_ASSISTANT_REQUEST = 90;
    public static final int VOICE_ASSISTANT_RESPONSE = 91;
    public static final int VOICE_ASSISTANT_EVENT = 92;
    public static final int VOICE_ASSISTANT_AUDIO = 106;
    public static final int VOICE_ASSISTANT_ANNOUNCE_REQUEST = 119;
    public static final int VOICE_ASSISTANT_ANNOUNCE_FINISHED = 120;
    public static final int VOICE_ASSISTANT_CONFIG_REQUEST = 121;
    public static final int VOICE_ASSISTANT_CONFIG_RESPONSE = 122;
    public static final int LIST_ENTITIES_TEXT = 97;
    public static final int TEXT_STATE = 98;
    public static final int TEXT_COMMAND = 99;
    public static final int VOICE_ASSISTANT_SET_CONFIG = 123;

    // ------------------------------------------------------------------ enums and flags

    /** voice_assistant_feature_flags of the device info. */
    public static final int FEATURE_VOICE_ASSISTANT = 1;
    public static final int FEATURE_SPEAKER = 2;
    public static final int FEATURE_API_AUDIO = 4;
    public static final int FEATURE_TIMERS = 8;
    public static final int FEATURE_ANNOUNCE = 16;
    public static final int FEATURE_START_CONVERSATION = 32;

    /** flags of VoiceAssistantRequest. */
    public static final int REQUEST_USE_VAD = 1;
    public static final int REQUEST_USE_WAKE_WORD = 2;

    /** VoiceAssistantEvent. */
    public static final int EVENT_ERROR = 0;
    public static final int EVENT_RUN_START = 1;
    public static final int EVENT_RUN_END = 2;
    public static final int EVENT_STT_START = 3;
    public static final int EVENT_STT_END = 4;
    public static final int EVENT_INTENT_START = 5;
    public static final int EVENT_INTENT_END = 6;
    public static final int EVENT_TTS_START = 7;
    public static final int EVENT_TTS_END = 8;
    public static final int EVENT_WAKE_WORD_START = 9;
    public static final int EVENT_WAKE_WORD_END = 10;
    public static final int EVENT_STT_VAD_START = 11;
    public static final int EVENT_STT_VAD_END = 12;
    public static final int EVENT_TTS_STREAM_START = 98;
    public static final int EVENT_TTS_STREAM_END = 99;
    public static final int EVENT_INTENT_PROGRESS = 100;

    /** MediaPlayerState. */
    public static final int MP_STATE_NONE = 0;
    public static final int MP_STATE_IDLE = 1;
    public static final int MP_STATE_PLAYING = 2;
    public static final int MP_STATE_PAUSED = 3;

    /** MediaPlayerCommand. */
    public static final int MP_PLAY = 0;
    public static final int MP_PAUSE = 1;
    public static final int MP_STOP = 2;
    public static final int MP_MUTE = 3;
    public static final int MP_UNMUTE = 4;
    public static final int MP_TOGGLE = 5;
    public static final int MP_VOLUME_UP = 6;
    public static final int MP_VOLUME_DOWN = 7;
    public static final int MP_ENQUEUE = 8;
    public static final int MP_REPEAT_ONE = 9;
    public static final int MP_REPEAT_OFF = 10;
    public static final int MP_CLEAR_PLAYLIST = 11;
    public static final int MP_TURN_ON = 12;
    public static final int MP_TURN_OFF = 13;

    /** MediaPlayerEntityFeature, the same bits as Home Assistant's. */
    public static final int MPF_PAUSE = 1;
    public static final int MPF_VOLUME_SET = 4;
    public static final int MPF_VOLUME_MUTE = 8;
    public static final int MPF_PLAY_MEDIA = 512;
    public static final int MPF_STOP = 4096;
    /** Makes Home Assistant show the "Browse media" button; ESPHome devices always report it. */
    public static final int MPF_BROWSE_MEDIA = 131072;
    public static final int MPF_PLAY = 16384;
    public static final int MPF_MEDIA_ANNOUNCE = 1048576;

    /** EntityCategory. */
    public static final int CATEGORY_NONE = 0;
    public static final int CATEGORY_CONFIG = 1;
    public static final int CATEGORY_DIAGNOSTIC = 2;

    /** SensorStateClass. */
    public static final int STATE_CLASS_NONE = 0;
    public static final int STATE_CLASS_MEASUREMENT = 1;
    public static final int STATE_CLASS_TOTAL_INCREASING = 2;

    /** NumberMode. */
    public static final int NUMBER_MODE_AUTO = 0;
    public static final int NUMBER_MODE_BOX = 1;
    public static final int NUMBER_MODE_SLIDER = 2;

    /** TextMode. */
    public static final int TEXT_MODE_TEXT = 0;

    /** SubscribeVoiceAssistantRequest.flags: the client wants the audio inside the API connection. */
    public static final int SUBSCRIBE_API_AUDIO = 1;

    /** LogLevel. */
    public static final int LOG_NONE = 0;
    public static final int LOG_ERROR = 1;
    public static final int LOG_WARN = 2;
    public static final int LOG_INFO = 3;
    public static final int LOG_CONFIG = 4;
    public static final int LOG_DEBUG = 5;
    public static final int LOG_VERBOSE = 6;
    public static final int LOG_VERY_VERBOSE = 7;

    // ------------------------------------------------------------------ what we send

    public static byte[] empty() {
        return new byte[0];
    }

    public static byte[] helloResponse(int major, int minor, String serverInfo, String name) {
        return new Pb.Writer().uint32(1, major).uint32(2, minor).string(3, serverInfo).string(4, name).toBytes();
    }

    /** What DeviceInfoResponse carries; the fields are written in the order of their numbers. */
    public static final class DeviceInfo {
        public boolean usesPassword;
        public String name = "";
        public String macAddress = "";
        public String esphomeVersion = "";
        public String compilationTime = "";
        public String model = "";
        public String manufacturer = "";
        public String friendlyName = "";
        public int voiceFlags;
    }

    public static byte[] deviceInfo(DeviceInfo d) {
        return new Pb.Writer()
                .bool(1, d.usesPassword)
                .string(2, d.name)
                .string(3, d.macAddress)
                .string(4, d.esphomeVersion)
                .string(5, d.compilationTime)
                .string(6, d.model)
                .string(12, d.manufacturer)
                .string(13, d.friendlyName)
                .uint32(17, d.voiceFlags)
                .toBytes();
    }

    public static byte[] listMediaPlayer(String objectId, int key, String name, int featureFlags) {
        return new Pb.Writer()
                .string(1, objectId)
                .fixed32(2, key)
                .string(3, name)
                .bool(8, (featureFlags & MPF_PAUSE) != 0) // supports_pause, what older Home Assistants read
                .uint32(11, featureFlags)
                .toBytes();
    }

    public static byte[] mediaPlayerState(int key, int state, float volume, boolean muted) {
        return new Pb.Writer().fixed32(1, key).uint32(2, state).float32(3, volume).bool(4, muted).toBytes();
    }

    // ---- entities: what the list messages and the state messages of the simple entity types look like

    public static byte[] listButton(String objectId, int key, String name, String icon, int category) {
        return new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon)
                .uint32(7, category).toBytes();
    }

    public static byte[] listSwitch(String objectId, int key, String name, String icon, int category) {
        return new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon)
                .uint32(8, category).toBytes();
    }

    public static byte[] listNumber(String objectId, int key, String name, String icon, float min, float max,
                                    float step, String unit, int mode, int category) {
        return new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon)
                .float32(6, min).float32(7, max).float32(8, step)
                .uint32(10, category).string(11, unit).uint32(12, mode).toBytes();
    }

    public static byte[] listSelect(String objectId, int key, String name, String icon, List<String> options,
                                    int category) {
        Pb.Writer w = new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon);
        for (int i = 0; i < options.size(); i++) {
            w.string(6, options.get(i));
        }
        return w.uint32(8, category).toBytes();
    }

    public static byte[] listText(String objectId, int key, String name, String icon, int minLength, int maxLength,
                                  int category) {
        return new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon)
                .uint32(7, category).uint32(8, minLength).uint32(9, maxLength).uint32(11, TEXT_MODE_TEXT).toBytes();
    }

    public static byte[] listSensor(String objectId, int key, String name, String icon, String unit, int decimals,
                                    int stateClass, boolean disabledByDefault, int category) {
        return new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon)
                .string(6, unit).uint32(7, decimals).uint32(10, stateClass)
                .bool(12, disabledByDefault).uint32(13, category).toBytes();
    }

    public static byte[] listTextSensor(String objectId, int key, String name, String icon, int category) {
        return new Pb.Writer().string(1, objectId).fixed32(2, key).string(3, name).string(5, icon)
                .uint32(7, category).toBytes();
    }

    public static byte[] switchState(int key, boolean on) {
        return new Pb.Writer().fixed32(1, key).bool(2, on).toBytes();
    }

    public static byte[] numberState(int key, float value, boolean missing) {
        return new Pb.Writer().fixed32(1, key).float32(2, value).bool(3, missing).toBytes();
    }

    public static byte[] sensorState(int key, float value, boolean missing) {
        return new Pb.Writer().fixed32(1, key).float32(2, value).bool(3, missing).toBytes();
    }

    /** The state of a select, a text, or a text sensor. */
    public static byte[] textState(int key, String value, boolean missing) {
        return new Pb.Writer().fixed32(1, key).string(2, value).bool(3, missing).toBytes();
    }

    // ---- entity commands, as Home Assistant sends them (the tests play Home Assistant)

    public static byte[] buttonCommand(int key) {
        return new Pb.Writer().fixed32(1, key).toBytes();
    }

    public static byte[] switchCommand(int key, boolean on) {
        return new Pb.Writer().fixed32(1, key).bool(2, on).toBytes();
    }

    public static byte[] numberCommand(int key, float value) {
        return new Pb.Writer().fixed32(1, key).float32(2, value).toBytes();
    }

    /** The command of a select or a text. */
    public static byte[] textCommand(int key, String value) {
        return new Pb.Writer().fixed32(1, key).string(2, value).toBytes();
    }

    public static byte[] voiceRequest(boolean start, String conversationId, int flags, String wakeWordPhrase) {
        Pb.Writer settings = new Pb.Writer().uint32(1, 0).uint32(2, 0).float32(3, 1.0f);
        return new Pb.Writer()
                .bool(1, start)
                .string(2, conversationId)
                .uint32(3, flags)
                .message(4, settings)
                .string(5, wakeWordPhrase)
                .toBytes();
    }

    public static byte[] voiceAudio(byte[] data, int off, int n) {
        return new Pb.Writer().bytes(1, data, off, n).bool(2, false).toBytes();
    }

    public static byte[] announceFinished(boolean success) {
        return new Pb.Writer().bool(1, success).toBytes();
    }

    public static byte[] logLine(int level, String text) {
        byte[] b = text.getBytes(Pb.UTF8);
        return new Pb.Writer().uint32(1, level).bytes(3, b, 0, b.length).toBytes();
    }

    /** One wake word of the configuration. */
    public static final class WakeWord {
        public final String id;
        public final String name;

        public WakeWord(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static byte[] configResponse(List<WakeWord> available, List<String> active, int maxActive) {
        Pb.Writer w = new Pb.Writer();
        for (int i = 0; i < available.size(); i++) {
            WakeWord a = available.get(i);
            w.message(1, new Pb.Writer().string(1, a.id).string(2, a.name));
        }
        for (int i = 0; i < active.size(); i++) {
            w.string(2, active.get(i));
        }
        w.uint32(3, maxActive);
        return w.toBytes();
    }

    // ------------------------------------------------------------------ what we receive

    public static final class Hello {
        public String clientInfo = "";
        public String name = "";
        public int major;
        public int minor;
    }

    public static Hello parseHello(byte[] p) {
        Hello h = new Hello();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.LEN) {
                h.clientInfo = r.string();
            } else if (r.field() == 2 && r.wire() == Pb.VARINT) {
                h.major = r.int32();
            } else if (r.field() == 3 && r.wire() == Pb.VARINT) {
                h.minor = r.int32();
            }
        }
        return h;
    }

    public static final class MediaCommand {
        public int key;
        public boolean hasCommand;
        public int command;
        public boolean hasVolume;
        public float volume;
        public boolean hasMediaUrl;
        public String mediaUrl = "";
        public boolean hasAnnouncement;
        public boolean announcement;
    }

    public static MediaCommand parseMediaCommand(byte[] p) {
        MediaCommand c = new MediaCommand();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.FIXED32) {
                c.key = r.fixed32();
            } else if (f == 2 && w == Pb.VARINT) {
                c.hasCommand = r.bool();
            } else if (f == 3 && w == Pb.VARINT) {
                c.command = r.int32();
            } else if (f == 4 && w == Pb.VARINT) {
                c.hasVolume = r.bool();
            } else if (f == 5 && w == Pb.FIXED32) {
                c.volume = r.float32();
            } else if (f == 6 && w == Pb.VARINT) {
                c.hasMediaUrl = r.bool();
            } else if (f == 7 && w == Pb.LEN) {
                c.mediaUrl = r.string();
            } else if (f == 8 && w == Pb.VARINT) {
                c.hasAnnouncement = r.bool();
            } else if (f == 9 && w == Pb.VARINT) {
                c.announcement = r.bool();
            }
        }
        return c;
    }

    public static byte[] mediaCommand(MediaCommand c) {
        Pb.Writer w = new Pb.Writer().fixed32(1, c.key).bool(2, c.hasCommand).uint32(3, c.command)
                .bool(4, c.hasVolume).float32(5, c.volume).bool(6, c.hasMediaUrl).string(7, c.mediaUrl)
                .bool(8, c.hasAnnouncement).bool(9, c.announcement);
        return w.toBytes();
    }

    public static final class SubscribeVoice {
        public boolean subscribe;
        public int flags;
    }

    public static SubscribeVoice parseSubscribeVoice(byte[] p) {
        SubscribeVoice s = new SubscribeVoice();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                s.subscribe = r.bool();
            } else if (r.field() == 2 && r.wire() == Pb.VARINT) {
                s.flags = r.int32();
            }
        }
        return s;
    }

    public static byte[] subscribeVoice(boolean subscribe, int flags) {
        return new Pb.Writer().bool(1, subscribe).uint32(2, flags).toBytes();
    }

    public static final class VoiceResponse {
        public int port;
        public boolean error;
    }

    public static VoiceResponse parseVoiceResponse(byte[] p) {
        VoiceResponse v = new VoiceResponse();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                v.port = r.int32();
            } else if (r.field() == 2 && r.wire() == Pb.VARINT) {
                v.error = r.bool();
            }
        }
        return v;
    }

    public static byte[] voiceResponse(int port, boolean error) {
        return new Pb.Writer().uint32(1, port).bool(2, error).toBytes();
    }

    public static final class VoiceEvent {
        public int type;
        public final Map<String, String> data = new LinkedHashMap<String, String>();
    }

    public static VoiceEvent parseVoiceEvent(byte[] p) {
        VoiceEvent e = new VoiceEvent();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                e.type = r.int32();
            } else if (r.field() == 2 && r.wire() == Pb.LEN) {
                Pb.Reader d = r.message();
                String name = "";
                String value = "";
                while (d.next()) {
                    if (d.field() == 1 && d.wire() == Pb.LEN) {
                        name = d.string();
                    } else if (d.field() == 2 && d.wire() == Pb.LEN) {
                        value = d.string();
                    }
                }
                e.data.put(name, value);
            }
        }
        return e;
    }

    public static byte[] voiceEvent(int type, String... nameValue) {
        Pb.Writer w = new Pb.Writer().uint32(1, type);
        for (int i = 0; i + 1 < nameValue.length; i += 2) {
            w.message(2, new Pb.Writer().string(1, nameValue[i]).string(2, nameValue[i + 1]));
        }
        return w.toBytes();
    }

    public static final class Audio {
        public byte[] data = new byte[0];
        public boolean end;
    }

    public static Audio parseAudio(byte[] p) {
        Audio a = new Audio();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.LEN) {
                a.data = r.bytes();
            } else if (r.field() == 2 && r.wire() == Pb.VARINT) {
                a.end = r.bool();
            }
        }
        return a;
    }

    public static final class Announce {
        public String mediaId = "";
        public String text = "";
        public String preannounceMediaId = "";
        public boolean startConversation;
    }

    public static Announce parseAnnounce(byte[] p) {
        Announce a = new Announce();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.LEN) {
                a.mediaId = r.string();
            } else if (f == 2 && w == Pb.LEN) {
                a.text = r.string();
            } else if (f == 3 && w == Pb.LEN) {
                a.preannounceMediaId = r.string();
            } else if (f == 4 && w == Pb.VARINT) {
                a.startConversation = r.bool();
            }
        }
        return a;
    }

    public static byte[] announce(Announce a) {
        return new Pb.Writer().string(1, a.mediaId).string(2, a.text).string(3, a.preannounceMediaId)
                .bool(4, a.startConversation).toBytes();
    }

    /** The active wake words of VoiceAssistantSetConfiguration. */
    public static List<String> parseSetConfig(byte[] p) {
        List<String> out = new ArrayList<String>();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.LEN) {
                out.add(r.string());
            }
        }
        return out;
    }

    public static final class SubscribeLogs {
        public int level;
        public boolean dumpConfig;
    }

    public static SubscribeLogs parseSubscribeLogs(byte[] p) {
        SubscribeLogs s = new SubscribeLogs();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                s.level = r.int32();
            } else if (r.field() == 2 && r.wire() == Pb.VARINT) {
                s.dumpConfig = r.bool();
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ the other direction, for the tests

    public static byte[] hello(String clientInfo, int major, int minor) {
        return new Pb.Writer().string(1, clientInfo).uint32(2, major).uint32(3, minor).toBytes();
    }

    public static byte[] subscribeLogs(int level, boolean dumpConfig) {
        return new Pb.Writer().uint32(1, level).bool(2, dumpConfig).toBytes();
    }

    public static byte[] setConfig(List<String> active) {
        Pb.Writer w = new Pb.Writer();
        for (int i = 0; i < active.size(); i++) {
            w.string(1, active.get(i));
        }
        return w.toBytes();
    }

    public static byte[] audioFromHa(byte[] data) {
        return new Pb.Writer().bytes(1, data, 0, data.length).toBytes();
    }

    // parsers for what the device sends

    public static final class DeviceRequest {
        public boolean start;
        public String conversationId = "";
        public int flags;
        public String wakeWordPhrase = "";
        public int noiseSuppression;
        public int autoGain;
        public float volumeMultiplier;
    }

    public static DeviceRequest parseVoiceRequest(byte[] p) {
        DeviceRequest q = new DeviceRequest();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.VARINT) {
                q.start = r.bool();
            } else if (f == 2 && w == Pb.LEN) {
                q.conversationId = r.string();
            } else if (f == 3 && w == Pb.VARINT) {
                q.flags = r.int32();
            } else if (f == 4 && w == Pb.LEN) {
                Pb.Reader s = r.message();
                while (s.next()) {
                    if (s.field() == 1 && s.wire() == Pb.VARINT) {
                        q.noiseSuppression = s.int32();
                    } else if (s.field() == 2 && s.wire() == Pb.VARINT) {
                        q.autoGain = s.int32();
                    } else if (s.field() == 3 && s.wire() == Pb.FIXED32) {
                        q.volumeMultiplier = s.float32();
                    }
                }
            } else if (f == 5 && w == Pb.LEN) {
                q.wakeWordPhrase = r.string();
            }
        }
        return q;
    }

    public static Audio parseDeviceAudio(byte[] p) {
        return parseAudio(p);
    }

    public static boolean parseAnnounceFinished(byte[] p) {
        Pb.Reader r = new Pb.Reader(p);
        boolean ok = false;
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                ok = r.bool();
            }
        }
        return ok;
    }

    public static final class MediaState {
        public int key;
        public int state;
        public float volume;
        public boolean muted;
    }

    public static MediaState parseMediaState(byte[] p) {
        MediaState s = new MediaState();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.FIXED32) {
                s.key = r.fixed32();
            } else if (f == 2 && w == Pb.VARINT) {
                s.state = r.int32();
            } else if (f == 3 && w == Pb.FIXED32) {
                s.volume = r.float32();
            } else if (f == 4 && w == Pb.VARINT) {
                s.muted = r.bool();
            }
        }
        return s;
    }

    public static final class MediaPlayerInfo {
        public String objectId = "";
        public int key;
        public String name = "";
        public boolean supportsPause;
        public int featureFlags;
    }

    public static MediaPlayerInfo parseListMediaPlayer(byte[] p) {
        MediaPlayerInfo m = new MediaPlayerInfo();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.LEN) {
                m.objectId = r.string();
            } else if (f == 2 && w == Pb.FIXED32) {
                m.key = r.fixed32();
            } else if (f == 3 && w == Pb.LEN) {
                m.name = r.string();
            } else if (f == 8 && w == Pb.VARINT) {
                m.supportsPause = r.bool();
            } else if (f == 11 && w == Pb.VARINT) {
                m.featureFlags = r.int32();
            }
        }
        return m;
    }

    /** One entity as a list message describes it. Only the fields that the entity type has are filled. */
    public static final class Entity {
        public int type;
        public String objectId = "";
        public int key;
        public String name = "";
        public String icon = "";
        public int category;
        public boolean disabledByDefault;
        public List<String> options = new ArrayList<String>();
        public float min;
        public float max;
        public float step;
        public String unit = "";
        public int mode;
        public int minLength;
        public int maxLength;
        public int accuracyDecimals;
        public int stateClass;
    }

    /** @param type the message type of the list message, for example LIST_ENTITIES_NUMBER */
    public static Entity parseListEntity(int type, byte[] p) {
        Entity e = new Entity();
        e.type = type;
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.LEN) {
                e.objectId = r.string();
            } else if (f == 2 && w == Pb.FIXED32) {
                e.key = r.fixed32();
            } else if (f == 3 && w == Pb.LEN) {
                e.name = r.string();
            } else if (f == 5 && w == Pb.LEN) {
                e.icon = r.string();
            } else if (type == LIST_ENTITIES_BUTTON) {
                if (f == 6 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 7 && w == Pb.VARINT) {
                    e.category = r.int32();
                }
            } else if (type == LIST_ENTITIES_SWITCH) {
                if (f == 7 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 8 && w == Pb.VARINT) {
                    e.category = r.int32();
                }
            } else if (type == LIST_ENTITIES_NUMBER) {
                if (f == 6 && w == Pb.FIXED32) {
                    e.min = r.float32();
                } else if (f == 7 && w == Pb.FIXED32) {
                    e.max = r.float32();
                } else if (f == 8 && w == Pb.FIXED32) {
                    e.step = r.float32();
                } else if (f == 9 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 10 && w == Pb.VARINT) {
                    e.category = r.int32();
                } else if (f == 11 && w == Pb.LEN) {
                    e.unit = r.string();
                } else if (f == 12 && w == Pb.VARINT) {
                    e.mode = r.int32();
                }
            } else if (type == LIST_ENTITIES_SELECT) {
                if (f == 6 && w == Pb.LEN) {
                    e.options.add(r.string());
                } else if (f == 7 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 8 && w == Pb.VARINT) {
                    e.category = r.int32();
                }
            } else if (type == LIST_ENTITIES_TEXT) {
                if (f == 6 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 7 && w == Pb.VARINT) {
                    e.category = r.int32();
                } else if (f == 8 && w == Pb.VARINT) {
                    e.minLength = r.int32();
                } else if (f == 9 && w == Pb.VARINT) {
                    e.maxLength = r.int32();
                } else if (f == 11 && w == Pb.VARINT) {
                    e.mode = r.int32();
                }
            } else if (type == LIST_ENTITIES_SENSOR) {
                if (f == 6 && w == Pb.LEN) {
                    e.unit = r.string();
                } else if (f == 7 && w == Pb.VARINT) {
                    e.accuracyDecimals = r.int32();
                } else if (f == 10 && w == Pb.VARINT) {
                    e.stateClass = r.int32();
                } else if (f == 12 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 13 && w == Pb.VARINT) {
                    e.category = r.int32();
                }
            } else if (type == LIST_ENTITIES_TEXT_SENSOR) {
                if (f == 6 && w == Pb.VARINT) {
                    e.disabledByDefault = r.bool();
                } else if (f == 7 && w == Pb.VARINT) {
                    e.category = r.int32();
                }
            }
        }
        return e;
    }

    /** The state of one simple entity; which of the value fields applies depends on the type. */
    public static final class EntityState {
        public int key;
        public boolean on;
        public float number;
        public String text = "";
        public boolean missing;
    }

    /** @param type SWITCH_STATE, NUMBER_STATE, SENSOR_STATE, SELECT_STATE, TEXT_STATE or TEXT_SENSOR_STATE */
    public static EntityState parseEntityState(int type, byte[] p) {
        EntityState s = new EntityState();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.FIXED32) {
                s.key = r.fixed32();
            } else if (type == SWITCH_STATE) {
                if (f == 2 && w == Pb.VARINT) {
                    s.on = r.bool();
                } else if (f == 4 && w == Pb.VARINT) {
                    s.missing = r.bool();
                }
            } else if (type == NUMBER_STATE || type == SENSOR_STATE) {
                if (f == 2 && w == Pb.FIXED32) {
                    s.number = r.float32();
                } else if (f == 3 && w == Pb.VARINT) {
                    s.missing = r.bool();
                }
            } else {
                if (f == 2 && w == Pb.LEN) {
                    s.text = r.string();
                } else if (f == 3 && w == Pb.VARINT) {
                    s.missing = r.bool();
                }
            }
        }
        return s;
    }

    /** A command for a simple entity, as Home Assistant sends it. */
    public static final class EntityCommand {
        public int key;
        public boolean on;
        public float number;
        public String text = "";
    }

    /** @param type BUTTON_COMMAND, SWITCH_COMMAND, NUMBER_COMMAND, SELECT_COMMAND or TEXT_COMMAND */
    public static EntityCommand parseEntityCommand(int type, byte[] p) {
        EntityCommand c = new EntityCommand();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.FIXED32) {
                c.key = r.fixed32();
            } else if (type == SWITCH_COMMAND && f == 2 && w == Pb.VARINT) {
                c.on = r.bool();
            } else if (type == NUMBER_COMMAND && f == 2 && w == Pb.FIXED32) {
                c.number = r.float32();
            } else if ((type == SELECT_COMMAND || type == TEXT_COMMAND) && f == 2 && w == Pb.LEN) {
                c.text = r.string();
            }
        }
        return c;
    }

    public static DeviceInfo parseDeviceInfo(byte[] p) {
        DeviceInfo d = new DeviceInfo();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.VARINT) {
                d.usesPassword = r.bool();
            } else if (f == 2 && w == Pb.LEN) {
                d.name = r.string();
            } else if (f == 3 && w == Pb.LEN) {
                d.macAddress = r.string();
            } else if (f == 4 && w == Pb.LEN) {
                d.esphomeVersion = r.string();
            } else if (f == 5 && w == Pb.LEN) {
                d.compilationTime = r.string();
            } else if (f == 6 && w == Pb.LEN) {
                d.model = r.string();
            } else if (f == 12 && w == Pb.LEN) {
                d.manufacturer = r.string();
            } else if (f == 13 && w == Pb.LEN) {
                d.friendlyName = r.string();
            } else if (f == 17 && w == Pb.VARINT) {
                d.voiceFlags = r.int32();
            }
        }
        return d;
    }

    public static final class ConfigResponse {
        public final List<WakeWord> available = new ArrayList<WakeWord>();
        public final List<String> active = new ArrayList<String>();
        public int max;
    }

    public static ConfigResponse parseConfigResponse(byte[] p) {
        ConfigResponse c = new ConfigResponse();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            int f = r.field();
            int w = r.wire();
            if (f == 1 && w == Pb.LEN) {
                Pb.Reader d = r.message();
                String id = "";
                String name = "";
                while (d.next()) {
                    if (d.field() == 1 && d.wire() == Pb.LEN) {
                        id = d.string();
                    } else if (d.field() == 2 && d.wire() == Pb.LEN) {
                        name = d.string();
                    }
                }
                c.available.add(new WakeWord(id, name));
            } else if (f == 2 && w == Pb.LEN) {
                c.active.add(r.string());
            } else if (f == 3 && w == Pb.VARINT) {
                c.max = r.int32();
            }
        }
        return c;
    }

    public static final class LogLine {
        public int level;
        public String message = "";
    }

    public static LogLine parseLogLine(byte[] p) {
        LogLine l = new LogLine();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                l.level = r.int32();
            } else if (r.field() == 3 && r.wire() == Pb.LEN) {
                l.message = r.string();
            }
        }
        return l;
    }

    public static Hello parseHelloResponse(byte[] p) {
        Hello h = new Hello();
        Pb.Reader r = new Pb.Reader(p);
        while (r.next()) {
            if (r.field() == 1 && r.wire() == Pb.VARINT) {
                h.major = r.int32();
            } else if (r.field() == 2 && r.wire() == Pb.VARINT) {
                h.minor = r.int32();
            } else if (r.field() == 3 && r.wire() == Pb.LEN) {
                h.clientInfo = r.string(); // server_info
            } else if (r.field() == 4 && r.wire() == Pb.LEN) {
                h.name = r.string();
            }
        }
        return h;
    }
}
