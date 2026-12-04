package org.droiddialogue.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.droiddialogue.core.NetUtil;
import org.droiddialogue.core.Status;
import org.droiddialogue.core.VoiceCore;
import org.droiddialogue.esphome.EsphomeSatellite;
import org.droiddialogue.wake.TemplateBuilder;

import java.util.List;
import java.util.Locale;

/** One screen: start/stop, status, wake word training and a few knobs. Built in code, no resources. */
public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView sensLabel;
    private TextView gainLabel;
    private Button startStop;
    private EditText portEdit;
    private EditText nameEdit;
    private CheckBox wakeCheck;
    private CheckBox speakerCheck;
    private RadioButton connEsphome;
    private RadioButton connWyoming;
    private RadioGroup wakeGroup;
    private RadioButton wakePhone;
    private RadioButton wakeHa;
    private Button recordBtn;
    private Button clearBtn;
    private TextView wakeLabel;
    private TextView help;
    /** Which connection type the port field currently shows. */
    private int portShows = Config.CONN_ESPHOME;
    private SeekBar sensBar;
    private SeekBar gainBar;
    private String ipText = "...";
    private String ipFirst = "";
    private long ipAt;

    private final Runnable ticker = new Runnable() {
        public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("wl", MODE_PRIVATE);
        Config.load(prefs);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        syncFromUi();
        Config.save(prefs);
        super.onPause();
    }

    // ------------------------------------------------------------------ UI construction

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(root);

        TextView title = text("Droid Dialogue Satellite", 20);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        status = text("", 14);
        root.addView(status);

        startStop = button("Start", new View.OnClickListener() {
            public void onClick(View v) {
                onStartStop();
            }
        });
        root.addView(startStop);

        root.addView(label("Connection to Home Assistant (applies at the next Start)"));
        RadioGroup connGroup = new RadioGroup(this);
        connEsphome = new RadioButton(this);
        connEsphome.setId(101);
        connEsphome.setText("ESPHome API (recommended): one device with the satellite and the speaker");
        connWyoming = new RadioButton(this);
        connWyoming.setId(102);
        connWyoming.setText("Wyoming, with the speaker as a separate DLNA device");
        connGroup.addView(connEsphome);
        connGroup.addView(connWyoming);
        connGroup.check(Config.connection == Config.CONN_WYOMING ? 102 : 101);
        connGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup g, int id) {
                syncFromUi();
                Config.connection = id == 102 ? Config.CONN_WYOMING : Config.CONN_ESPHOME;
                portShows = Config.connection;
                portEdit.setText(String.valueOf(Config.activePort()));
                applyMode();
            }
        });
        root.addView(connGroup);
        portShows = Config.connection;

        root.addView(label("Port"));
        portEdit = new EditText(this);
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setText(String.valueOf(Config.activePort()));
        root.addView(portEdit);

        root.addView(label("Where the wake word is heard (ESPHome API only)"));
        wakeGroup = new RadioGroup(this);
        wakePhone = new RadioButton(this);
        wakePhone.setId(201);
        wakePhone.setText("On this phone, with your own recorded phrase");
        wakeHa = new RadioButton(this);
        wakeHa.setId(202);
        wakeHa.setText("In Home Assistant (openWakeWord), the phone streams its microphone");
        wakeGroup.addView(wakePhone);
        wakeGroup.addView(wakeHa);
        wakeGroup.check(Config.wakeMode == Config.WAKE_IN_HOME_ASSISTANT ? 202 : 201);
        wakeGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup g, int id) {
                Config.wakeMode = id == 202 ? Config.WAKE_IN_HOME_ASSISTANT : Config.WAKE_ON_PHONE;
                VoiceCore running = Shared.core;
                if (running instanceof EsphomeSatellite) {
                    // takes effect at once, without a restart
                    ((EsphomeSatellite) running).setWakeMode(id == 202
                            ? EsphomeSatellite.WAKE_HOME_ASSISTANT : EsphomeSatellite.WAKE_LOCAL);
                }
                applyMode();
            }
        });
        root.addView(wakeGroup);

        wakeLabel = label("Wake phrase (detected on this phone)");
        root.addView(wakeLabel);
        nameEdit = new EditText(this);
        nameEdit.setSingleLine(true);
        nameEdit.setText(Config.wakeName);
        root.addView(nameEdit);

        wakeCheck = new CheckBox(this);
        wakeCheck.setText("Listen for the wake phrase");
        wakeCheck.setChecked(Config.wakeEnabled);
        wakeCheck.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Config.wakeEnabled = checked;
            }
        });
        root.addView(wakeCheck);

        speakerCheck = new CheckBox(this);
        speakerCheck.setText("Also be a speaker (DLNA media player) in Home Assistant. Applies at the next Start. "
                + "The ESPHome API connection always has its own media player");
        speakerCheck.setChecked(Config.speakerEnabled);
        speakerCheck.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Config.speakerEnabled = checked;
            }
        });
        root.addView(speakerCheck);

        recordBtn = button("Record sample", new View.OnClickListener() {
            public void onClick(View v) {
                onRecord();
            }
        });
        root.addView(recordBtn);
        clearBtn = button("Clear samples", new View.OnClickListener() {
            public void onClick(View v) {
                Shared.clearRequested = true;
            }
        });
        root.addView(clearBtn);

        sensLabel = text("", 14);
        root.addView(sensLabel);
        sensBar = new SeekBar(this);
        sensBar.setMax(100);
        sensBar.setProgress(Config.sensitivity);
        sensBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                Config.sensitivity = progress;
                updateLabels();
            }

            public void onStartTrackingTouch(SeekBar bar) {
            }

            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        root.addView(sensBar);

        gainLabel = text("", 14);
        root.addView(gainLabel);
        gainBar = new SeekBar(this);
        gainBar.setMax(90);
        gainBar.setProgress(Config.gainTenths - 10);
        gainBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                Config.gainTenths = progress + 10;
                updateLabels();
            }

            public void onStartTrackingTouch(SeekBar bar) {
            }

            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        root.addView(gainBar);

        root.addView(button("Talk now (skip the wake word)", new View.OnClickListener() {
            public void onClick(View v) {
                onTalk();
            }
        }));

        help = text("", 13);
        help.setPadding(0, dp(18), 0, 0);
        root.addView(help);

        updateLabels();
        applyMode();
        return scroll;
    }

    /** Shows what applies to the chosen connection type and wake word place. */
    private void applyMode() {
        boolean esphome = Config.connection == Config.CONN_ESPHOME;
        boolean onPhone = !esphome || Config.wakeMode == Config.WAKE_ON_PHONE;
        wakePhone.setEnabled(esphome);
        wakeHa.setEnabled(esphome);
        speakerCheck.setEnabled(!esphome);
        nameEdit.setEnabled(onPhone);
        wakeCheck.setEnabled(onPhone);
        recordBtn.setEnabled(onPhone);
        clearBtn.setEnabled(onPhone);
        sensBar.setEnabled(onPhone);
        wakeLabel.setText(onPhone ? "Wake phrase (detected on this phone)" : "Wake phrase (not used, Home Assistant listens)");
        help.setText(esphome ? (onPhone ? HELP_ESPHOME_PHONE : HELP_ESPHOME_HA) : HELP_WYOMING);
        updateLabels();
    }

    private static final String HELP_ESPHOME_PHONE =
            "How to set up\n"
                    + "1. Tap Start.\n"
                    + "2. In Home Assistant open Settings, Devices & services. The phone should show up as a discovered "
                    + "ESPHome device, tap Add. If it does not, choose Add integration, ESPHome, and enter the address and "
                    + "port shown above. Leave the encryption key empty, this app does not support encryption.\n"
                    + "3. Tap Record sample three or more times and say your wake phrase the same way each time, "
                    + "in the room where the phone will stand.\n"
                    + "4. Watch the live score above while saying the phrase. It must drop below the threshold. "
                    + "Raise the sensitivity if it does not, lower it if it triggers by itself.\n"
                    + "5. In Settings, Voice assistants, choose the assistant for this device. Its answers play on the "
                    + "phone's own media player. Volume follows the media volume keys.";

    private static final String HELP_ESPHOME_HA =
            "How to set up\n"
                    + "1. In Home Assistant install openWakeWord (Settings, Add-ons, or the Wyoming openWakeWord "
                    + "container) and add it in Devices & services as a Wyoming device.\n"
                    + "2. Tap Start here, then add the phone as an ESPHome device as shown above. Leave the encryption "
                    + "key empty.\n"
                    + "3. In Settings, Voice assistants, pick the assistant for this device and choose openWakeWord and a "
                    + "wake word in it.\n"
                    + "The phone then streams its microphone to Home Assistant all the time, which uses more network "
                    + "and battery than detecting the word on the phone. Tap Talk now to test without the wake word.";

    private static final String HELP_WYOMING =
            "How to set up\n"
                    + "1. Tap Start.\n"
                    + "2. In Home Assistant open Settings, Devices & services, add the Wyoming Protocol "
                    + "integration and enter the address and port shown above (it may also be found automatically).\n"
                    + "3. Tap Record sample three or more times and say your wake phrase the same way each time, "
                    + "in the room where the phone will stand.\n"
                    + "4. Watch the live score above while saying the phrase. It must drop below the threshold. "
                    + "Raise the sensitivity if it does not, lower it if it triggers by itself.\n"
                    + "Volume of the replies follows the media volume keys.";

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 14);
        t.setPadding(0, dp(14), 0, dp(2));
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(l);
        return b;
    }

    private void updateLabels() {
        sensLabel.setText("Sensitivity: " + Config.sensitivity + " (higher triggers more easily)");
        gainLabel.setText(String.format(Locale.US, "Microphone gain: %.1fx", Config.gain()));
    }

    // ------------------------------------------------------------------ actions

    private void syncFromUi() {
        try {
            int p = Integer.parseInt(portEdit.getText().toString().trim());
            if (p >= 1 && p <= 65535) {
                if (portShows == Config.CONN_ESPHOME) {
                    Config.apiPort = p;
                } else {
                    Config.port = p;
                }
            }
        } catch (NumberFormatException e) {
            // keep the old port
        }
        String n = nameEdit.getText().toString().trim();
        if (n.length() > 0) {
            Config.wakeName = n;
        }
    }

    private void onStartStop() {
        if (Shared.core != null) {
            stopService(new Intent(this, SatelliteService.class));
            return;
        }
        syncFromUi();
        Config.save(prefs);
        if (!Compat.ensurePermissions(this)) {
            toast("Allow the permissions, then tap Start again");
            return;
        }
        try {
            Compat.startSatelliteService(this, new Intent(this, SatelliteService.class));
        } catch (RuntimeException e) {
            toast("Could not start: " + e.getMessage());
        }
    }

    private void onRecord() {
        if (Shared.core == null) {
            toast("Tap Start first. The service owns the microphone");
            return;
        }
        Shared.enrollMsg = "Get ready...";
        Shared.enrollRequested = true;
    }

    private void onTalk() {
        VoiceCore c = Shared.core;
        if (c == null) {
            toast("Tap Start first");
        } else if (c.onWakeDetected("manual")) {
            toast("Listening...");
        } else {
            toast("Home Assistant is not connected, or a request is already running");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ status display

    /** Home Assistant can change the settings while this screen is open, show what is really set. */
    private void syncWidgetsFromConfig() {
        if (!sensBar.isPressed() && sensBar.getProgress() != Config.sensitivity) {
            sensBar.setProgress(Config.sensitivity);
        }
        if (!gainBar.isPressed() && gainBar.getProgress() != Config.gainTenths - 10) {
            gainBar.setProgress(Config.gainTenths - 10);
        }
        if (wakeCheck.isChecked() != Config.wakeEnabled) {
            wakeCheck.setChecked(Config.wakeEnabled);
        }
        if (!nameEdit.hasFocus() && !nameEdit.getText().toString().equals(Config.wakeName)) {
            nameEdit.setText(Config.wakeName);
        }
        int want = Config.wakeMode == Config.WAKE_IN_HOME_ASSISTANT ? 202 : 201;
        if (wakeGroup.getCheckedRadioButtonId() != want) {
            wakeGroup.check(want);
        }
    }

    private void refresh() {
        syncWidgetsFromConfig();
        VoiceCore c = Shared.core;
        Status st = c == null ? null : c.status();
        boolean esphome = c instanceof EsphomeSatellite;
        boolean onPhone = c == null ? (Config.connection == Config.CONN_WYOMING || Config.wakeMode == Config.WAKE_ON_PHONE)
                : c.localWakeWord();
        StringBuilder sb = new StringBuilder();
        sb.append("Satellite: ").append(c != null ? "running" : "stopped").append('\n');
        if (Shared.startError.length() > 0) {
            sb.append("Error: ").append(Shared.startError).append('\n');
        }
        if (c != null) {
            long now = System.currentTimeMillis();
            if (now - ipAt > 5000) {
                List<String> ips = NetUtil.localIPv4();
                ipText = ips.isEmpty() ? "(no network address)" : join(ips);
                ipFirst = ips.isEmpty() ? "" : ips.get(0);
                ipAt = now;
            }
            sb.append("Add to Home Assistant (").append(esphome ? "ESPHome" : "Wyoming").append("): ")
                    .append(ipText).append("  port ").append(esphome ? Config.apiPort : Config.port).append('\n');
            if (esphome && Shared.discoveryError.length() > 0) {
                sb.append("Automatic discovery is off (").append(Shared.discoveryError)
                        .append("), add the phone by address\n");
            }
            sb.append("Home Assistant: ")
                    .append(st.connected ? "connected (" + st.peer + ")" : "waiting for connection")
                    .append('\n');
            sb.append("Pipeline: ").append(st.pipeline);
            if (st.lastEvent.length() > 0) {
                sb.append("   last event: ").append(st.lastEvent);
            }
            sb.append('\n');
            if (esphome) {
                String problem = ((EsphomeSatellite) c).problem();
                if (problem.length() > 0) {
                    sb.append("Problem: ").append(problem).append('\n');
                }
                sb.append("Speaker (media player): ").append(st.speaker.length() > 0 ? st.speaker : "idle").append('\n');
            }
            String mic = Shared.micError.length() > 0 ? Shared.micError
                    : (Shared.micInfo.length() > 0 ? "ok, " + Shared.micInfo : "starting");
            sb.append("Microphone: ").append(mic).append('\n');

            if (!esphome) {
                int speakerPort = Shared.speakerPort;
                if (Shared.speakerError.length() > 0) {
                    sb.append("Speaker: ").append(Shared.speakerError).append('\n');
                }
                if (speakerPort > 0) {
                    sb.append("Speaker (").append(Shared.speakerState).append("): in Home Assistant add the DLNA Digital Media "
                            + "Renderer integration. If it is not offered, use http://")
                            .append(ipFirst.length() > 0 ? ipFirst : "<address>").append(':').append(speakerPort)
                            .append("/description.xml\n");
                } else if ("starting".equals(Shared.speakerState)) {
                    sb.append("Speaker: starting\n");
                }
            }
        }

        if (onPhone) {
            int have = Shared.templateCount;
            sb.append("Wake word \"").append(Config.wakeName).append("\": ");
            if (have == 0) {
                sb.append("no samples yet, record at least ").append(TemplateBuilder.MIN_TEMPLATES);
            } else if (have < TemplateBuilder.MIN_TEMPLATES) {
                sb.append(have).append(" sample(s), record ").append(TemplateBuilder.MIN_TEMPLATES - have).append(" more");
            } else {
                double thr = Shared.threshold * Config.thresholdScale();
                sb.append(have).append(" samples, threshold ").append(String.format(Locale.US, "%.1f", thr));
                double live = Shared.liveScore;
                if (c != null && live >= 0 && live < 1e20) {
                    sb.append(", live score ").append(String.format(Locale.US, "%.1f", live));
                } else if (c != null) {
                    sb.append(", live score -");
                }
            }
            sb.append('\n');
        } else {
            sb.append("Wake word: heard by Home Assistant (openWakeWord)\n");
        }
        if (Shared.detections > 0) {
            sb.append("Detections: ").append(Shared.detections).append(", last ").append(Shared.lastDetect).append('\n');
        }
        if (Shared.enrollMsg.length() > 0) {
            sb.append(Shared.enrollMsg).append('\n');
        }
        status.setText(sb.toString());
        startStop.setText(c != null ? "Stop" : "Start");
    }

    private static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(" / ");
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
