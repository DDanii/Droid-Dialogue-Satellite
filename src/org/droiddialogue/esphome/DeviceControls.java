package org.droiddialogue.esphome;

/**
 * The settings and the wake word samples of the phone, as the satellite shows them to Home Assistant
 * (as buttons, sliders, switches, a text, a select and sensors of the ESPHome device) and lets Home
 * Assistant change them. The app implements this on top of its own settings; the tests use a fake.
 *
 * The getters are called often (every 200 ms) from the satellite's worker thread and must be cheap
 * and thread safe. The setters are called from the same thread and may be slow (writing settings).
 */
public interface DeviceControls {
    // ---- settings

    boolean wakeEnabled();

    /** 0..100, 50 is the automatic threshold, higher fires more easily. */
    int sensitivity();

    /** Microphone gain in tenths: 10 is 1.0x, 100 is 10x. */
    int gainTenths();

    /** The wake phrase the user trained, shown by name only. */
    String wakePhrase();

    void setWakeEnabled(boolean on);

    void setSensitivity(int value);

    void setGainTenths(int tenths);

    void setWakePhrase(String phrase);

    /** The satellite switched where the wake word is heard (WAKE_LOCAL or WAKE_HOME_ASSISTANT): remember it. */
    void setWakeEngine(int engine);

    // ---- samples and what the detector does

    int sampleCount();

    /** How many samples the wake word needs before it works. */
    int samplesNeeded();

    /** The score a match must stay under to count, already scaled by the sensitivity. 0 or less: no samples yet. */
    double threshold();

    /** The best recent match score, or a negative number when the detector is not running. */
    double liveScore();

    int detections();

    /** For example "sent to Home Assistant at 12:31:05", or an empty text. */
    String lastDetection();

    /** What recording a sample is doing, for example "Recording for 3 seconds. Say the phrase now". */
    String recordingStatus();

    /** The state of the microphone, for example "ok, 16000 Hz". */
    String microphone();

    /** Records one more sample (three seconds from now). */
    void recordSample();

    void clearSamples();

    void removeLastSample();
}
