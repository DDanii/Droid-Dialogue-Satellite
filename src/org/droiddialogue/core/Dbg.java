package org.droiddialogue.core;

/** Tiny logging hook so the core stays free of Android classes. */
public final class Dbg {
    public interface Sink {
        void d(String msg);
    }

    public static volatile Sink sink;
    /** A second listener, used to send the log to Home Assistant's ESPHome log viewer. */
    public static volatile Sink tap;

    private Dbg() {
    }

    public static void d(String msg) {
        Sink s = sink;
        if (s != null) {
            s.d(msg);
        }
        Sink t = tap;
        if (t != null) {
            t.d(msg);
        }
    }
}
