package org.droiddialogue.app;

import org.droiddialogue.core.VoiceCore;

/** State shared between the service threads and the UI. The app runs in a single process. */
final class Shared {
    static volatile VoiceCore core;
    static volatile String startError = "";
    static volatile String micError = "";
    /** Sample rate the microphone really runs at, for the status line. */
    static volatile String micInfo = "";

    /** The DLNA speaker: its port (-1 when not running), a short state word and a problem text if any. */
    static volatile int speakerPort = -1;
    /** Set when the phone cannot announce itself over multicast DNS (ESPHome mode); the user adds it by address. */
    static volatile String discoveryError = "";
    static volatile String speakerState = "off";
    static volatile String speakerError = "";

    static volatile boolean enrollRequested;
    static volatile boolean clearRequested;
    static volatile boolean removeLastRequested;
    /** How long to wait before a requested recording starts, so whoever asked can get ready. Read once per request. */
    static volatile int enrollDelayMs;
    static volatile String enrollMsg = "";
    static volatile int templateCount;
    static volatile double threshold;
    /** Lowest recent match score, or -1 when the detector is not running. */
    static volatile double liveScore = -1;
    static volatile int detections;
    static volatile String lastDetect = "";

    private Shared() {
    }
}
