package org.droiddialogue.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import org.droiddialogue.core.Dbg;
import org.droiddialogue.core.SatelliteCore;
import org.droiddialogue.core.WyomingServer;
import org.droiddialogue.dlna.MediaBackend;
import org.droiddialogue.dlna.MediaRenderer;
import org.droiddialogue.dlna.Ssdp;
import org.droiddialogue.esphome.ApiServer;
import org.droiddialogue.esphome.EsphomeSatellite;
import org.droiddialogue.esphome.Mdns;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Foreground service that keeps the connection to Home Assistant, the microphone and the speaker running.
 * There are two connection types, picked in the settings: the ESPHome native API (the default, one
 * connection for the satellite and the speaker) and Wyoming with a separate DLNA speaker.
 */
public class SatelliteService extends Service {
    private static final String APP_VERSION = "1.0";

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private MicCapture mic;
    private boolean started;

    // Wyoming
    private WyomingServer server;
    private AudioTrackSpeaker speaker;
    private NsdAnnounce nsd;

    // ESPHome
    private EsphomeSatellite esphome;
    private ApiServer api;
    private Mdns mdns;

    // the speaker, and mDNS, are started on their own thread so network setup never blocks the UI thread
    private final Object speakerLock = new Object();
    private boolean speakerDestroyed;
    private MediaPlayerBackend media;
    private MediaRenderer renderer;
    private WifiManager.MulticastLock multicastLock;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (started) {
            return START_STICKY;
        }
        started = true;
        Dbg.sink = new Dbg.Sink() {
            public void d(String m) {
                Log.d("DroidDialogue", m);
            }
        };
        Config.load(getSharedPreferences("wl", MODE_PRIVATE));
        Shared.startError = "";
        Shared.discoveryError = "";
        Shared.speakerError = "";

        boolean viaEsphome = Config.connection == Config.CONN_ESPHOME;
        String where = viaEsphome ? "ESPHome API on port " + Config.apiPort : "Wyoming on port " + Config.port;
        try {
            startForeground(Notifs.ID, Notifs.build(this, "Listening, " + where));
        } catch (RuntimeException e) {
            fail("Cannot run in the foreground: " + e.getMessage());
            return START_NOT_STICKY;
        }

        boolean ok = viaEsphome ? startEsphome() : startWyoming();
        return ok ? START_STICKY : START_NOT_STICKY;
    }

    // ------------------------------------------------------------------ ESPHome API

    private boolean startEsphome() {
        String mac = EsphomeSatellite.macFromId(Config.upnpUuid);
        String node = EsphomeSatellite.nodeName(Build.MODEL, mac);
        String friendly = satelliteName();

        // The media player is always part of this connection, it plays the spoken replies as well.
        MediaPlayerBackend backend = new MediaPlayerBackend(this);
        synchronized (speakerLock) {
            media = backend;
        }
        int wake = Config.wakeMode == Config.WAKE_IN_HOME_ASSISTANT
                ? EsphomeSatellite.WAKE_HOME_ASSISTANT : EsphomeSatellite.WAKE_LOCAL;
        EsphomeSatellite sat = new EsphomeSatellite(node, friendly, mac, modelName(), APP_VERSION, backend, wake, Config.wakeName);
        esphome = sat;
        sat.setControls(new AppControls(getSharedPreferences("wl", MODE_PRIVATE)));
        sat.start();

        ApiServer s = new ApiServer(sat);
        api = s;
        try {
            s.start(Config.apiPort);
        } catch (IOException e) {
            fail("Cannot listen on port " + Config.apiPort + ": " + e.getMessage());
            return false;
        }
        Shared.core = sat;
        acquireLocks(true);

        mic = new MicCapture(this, sat);
        mic.start();

        startMdnsAsync(node, friendly, mac);
        return true;
    }

    private void startMdnsAsync(final String node, final String friendly, final String mac) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                Map<String, String> txt = new LinkedHashMap<String, String>();
                txt.put("friendly_name", friendly);
                txt.put("version", EsphomeSatellite.ESPHOME_VERSION);
                txt.put("mac", mac);
                txt.put("platform", "Android");
                txt.put("board", "android");
                txt.put("network", "wifi");
                Mdns m = new Mdns(node, Config.apiPort, txt, Mdns.STANDARD_PORT, true);
                try {
                    m.start();
                } catch (Throwable e) {
                    Dbg.d("mDNS failed: " + e);
                    Shared.discoveryError = String.valueOf(e.getMessage());
                    m.stop();
                    return;
                }
                synchronized (speakerLock) {
                    if (speakerDestroyed) {
                        m.stop();
                        return;
                    }
                    mdns = m;
                }
            }
        }, "mdns-start");
        t.setDaemon(true);
        t.start();
    }

    private void stopMdns() {
        Mdns m;
        synchronized (speakerLock) {
            m = mdns;
            mdns = null;
        }
        if (m != null) {
            m.stop();
        }
    }

    // ------------------------------------------------------------------ Wyoming (+ DLNA speaker)

    private boolean startWyoming() {
        speaker = new AudioTrackSpeaker();
        String name = satelliteName();
        SatelliteCore core = new SatelliteCore(name, APP_VERSION, speaker);
        server = new WyomingServer(core);
        try {
            server.start(Config.port);
        } catch (IOException e) {
            fail("Cannot listen on port " + Config.port + ": " + e.getMessage());
            return false;
        }
        Shared.core = core;
        acquireLocks(Config.speakerEnabled);

        mic = new MicCapture(this, core);
        mic.start();

        if (Build.VERSION.SDK_INT >= 16) {
            nsd = new NsdAnnounce();
            nsd.register(this, name, Config.port);
        }
        if (Config.speakerEnabled) {
            startSpeakerAsync(core, name);
        }
        return true;
    }

    private void startSpeakerAsync(final SatelliteCore core, final String name) {
        Shared.speakerState = "starting";
        Thread t = new Thread(new Runnable() {
            public void run() {
                startSpeaker(core, name);
            }
        }, "speaker-start");
        t.setDaemon(true);
        t.start();
    }

    private void startSpeaker(final SatelliteCore core, String name) {
        MediaPlayerBackend backend = null;
        MediaRenderer r = null;
        try {
            backend = new MediaPlayerBackend(this);
            backend.setListener(new MediaBackend.Listener() {
                public void onStateChanged(int s) {
                    // while the speaker plays, the wake word must not listen to it
                    core.setExternalAudio(s == MediaBackend.PLAYING || s == MediaBackend.LOADING);
                    Shared.speakerState = stateLabel(s);
                }
            });
            r = new MediaRenderer(Config.upnpUuid, name + " Speaker", APP_VERSION, backend);
            r.start(Config.UPNP_PORT, Ssdp.STANDARD_PORT, true);
        } catch (Throwable t) {
            Dbg.d("speaker failed: " + t);
            if (r != null) {
                r.stop();
            }
            if (backend != null) {
                backend.shutdown();
            }
            Shared.speakerError = "Speaker not available: " + t.getMessage();
            Shared.speakerState = "off";
            return;
        }
        synchronized (speakerLock) {
            if (speakerDestroyed) {
                r.stop();
                backend.shutdown();
                return;
            }
            media = backend;
            renderer = r;
        }
        Shared.speakerPort = r.getHttpPort();
        String problem = r.getDiscoveryError();
        Shared.speakerError = problem.length() == 0 ? ""
                : "Home Assistant cannot find the speaker by itself (" + problem + "), add it by address";
        Shared.speakerState = "idle";
    }

    private static String stateLabel(int s) {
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

    private void stopSpeaker() {
        MediaRenderer r;
        MediaPlayerBackend m;
        synchronized (speakerLock) {
            speakerDestroyed = true;
            r = renderer;
            m = media;
            renderer = null;
            media = null;
        }
        if (r != null) {
            r.stop();
        }
        if (m != null) {
            m.shutdown();
        }
        Shared.speakerPort = -1;
        Shared.speakerState = "off";
        Shared.speakerError = "";
    }

    // ------------------------------------------------------------------ common

    private void fail(String message) {
        Shared.startError = message;
        stopSelf();
    }

    private static String modelName() {
        String model = Build.MODEL == null ? "" : Build.MODEL.replaceAll("[^A-Za-z0-9 ]", "").trim();
        return model.length() == 0 ? "Android" : model;
    }

    private static String satelliteName() {
        return "Droid Dialogue " + modelName();
    }

    /** @param multicast also hold a multicast lock; many phones drop incoming multicast without it (mDNS, SSDP) */
    private void acquireLocks(boolean multicast) {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "droid-dialogue:satellite");
            wakeLock.acquire();
        } catch (Exception e) {
            Dbg.d("no wake lock: " + e);
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "droid-dialogue");
            wifiLock.acquire();
            if (multicast) {
                multicastLock = wm.createMulticastLock("droid-dialogue-multicast");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception e) {
            Dbg.d("no wifi lock: " + e);
        }
    }

    @Override
    public void onDestroy() {
        Shared.core = null;
        Shared.liveScore = -1;
        Shared.discoveryError = "";
        // the connection side first, then what it was driving
        if (server != null) {
            server.stop();
        }
        if (api != null) {
            api.stop();
        }
        if (esphome != null) {
            esphome.shutdown();
        }
        stopSpeaker();
        stopMdns();
        if (nsd != null) {
            nsd.unregister();
        }
        if (mic != null) {
            mic.shutdown();
            try {
                mic.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (speaker != null) {
            speaker.shutdown();
        }
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception e) {
            // ignore
        }
        stopForeground(true);
        super.onDestroy();
    }
}
