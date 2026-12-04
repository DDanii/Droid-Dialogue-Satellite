package org.droiddialogue.app;

import android.content.SharedPreferences;

import org.droiddialogue.esphome.DeviceControls;
import org.droiddialogue.wake.TemplateBuilder;

/**
 * The settings and the wake word samples as Home Assistant sees them (see DeviceControls), on top of the
 * app's own settings. Changes made from Home Assistant are saved right away, so they survive a restart.
 * Recording and clearing go through the same requests as the buttons of the screen: the microphone
 * thread owns the samples and carries them out.
 */
final class AppControls implements DeviceControls {
    private final SharedPreferences prefs;

    AppControls(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    public boolean wakeEnabled() {
        return Config.wakeEnabled;
    }

    public int sensitivity() {
        return Config.sensitivity;
    }

    public int gainTenths() {
        return Config.gainTenths;
    }

    public String wakePhrase() {
        return Config.wakeName;
    }

    public void setWakeEnabled(boolean on) {
        Config.wakeEnabled = on;
        Config.saveRuntime(prefs);
    }

    public void setSensitivity(int value) {
        Config.sensitivity = Math.max(0, Math.min(100, value));
        Config.saveRuntime(prefs);
    }

    public void setGainTenths(int tenths) {
        Config.gainTenths = Math.max(10, Math.min(100, tenths));
        Config.saveRuntime(prefs);
    }

    public void setWakePhrase(String phrase) {
        Config.wakeName = phrase;
        Config.saveRuntime(prefs);
    }

    public void setWakeEngine(int engine) {
        Config.wakeMode = engine == 1 ? Config.WAKE_IN_HOME_ASSISTANT : Config.WAKE_ON_PHONE;
        Config.saveRuntime(prefs);
    }

    public int sampleCount() {
        return Shared.templateCount;
    }

    public int samplesNeeded() {
        return TemplateBuilder.MIN_TEMPLATES;
    }

    public double threshold() {
        double t = Shared.threshold;
        return t > 0 ? t * Config.thresholdScale() : 0;
    }

    public double liveScore() {
        return Shared.liveScore;
    }

    public int detections() {
        return Shared.detections;
    }

    public String lastDetection() {
        return Shared.lastDetect;
    }

    public String recordingStatus() {
        return Shared.enrollMsg;
    }

    public String microphone() {
        if (Shared.micError.length() > 0) {
            return Shared.micError;
        }
        return Shared.micInfo.length() > 0 ? "ok, " + Shared.micInfo : "starting";
    }

    /** Whoever pressed the button in Home Assistant needs a moment to get to the phone and get ready. */
    private static final int RECORD_DELAY_MS = 3000;

    public void recordSample() {
        Shared.enrollMsg = "Recording starts in " + (RECORD_DELAY_MS / 1000) + " seconds";
        Shared.enrollDelayMs = RECORD_DELAY_MS;
        Shared.enrollRequested = true;
    }

    public void clearSamples() {
        Shared.clearRequested = true;
    }

    public void removeLastSample() {
        Shared.removeLastRequested = true;
    }
}
