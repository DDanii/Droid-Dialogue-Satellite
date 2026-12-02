package org.droiddialogue.core;

/**
 * What the microphone thread and the screen need from the voice side of the app. There are two
 * implementations, one for each way of talking to Home Assistant: the Wyoming satellite
 * (SatelliteCore) and the ESPHome native API (org.droiddialogue.esphome.EsphomeSatellite).
 */
public interface VoiceCore {
    /** True while a request or a reply is running, or something is playing; the wake word must stay quiet. */
    boolean isBusy();

    /** 16 kHz mono 16-bit samples from the microphone, every 30 ms. */
    void onMicChunk(short[] pcm, int n);

    /** The wake word was heard on this phone (or the talk button was pressed). False if it was ignored. */
    boolean onWakeDetected(String wakeName);

    /** False when Home Assistant listens for the wake word itself, the detector on this phone then stays off. */
    boolean localWakeWord();

    /** The speaker (media player) tells us when it plays something, so the wake word does not listen to it. */
    void setExternalAudio(boolean playing);

    Status status();

    void shutdown();
}
