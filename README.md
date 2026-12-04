# Droid Dialogue Satellite

[Magyar változat](README.hu.md)

A Home Assistant voice satellite for **old Android phones (Android 4.0 and newer, API 14)**.
Home Assistant sees the phone like any other voice satellite: it streams your voice after the wake word and
plays the spoken reply. There are two ways to connect it, picked in the app:

- **ESPHome API (the default, recommended).** The phone pretends to be an ESPHome voice device. Home Assistant
  adds it with the ESPHome integration and gets **one device** with an Assist satellite and a media player
  (a speaker), and the state of the speaker is pushed instead of polled.
- **Wyoming, with a separate DLNA speaker.** The older way: a Wyoming satellite plus a DLNA media renderer.
  See [Wyoming and DLNA](#wyoming-and-dlna).

Where the wake word is heard is a second choice, for the ESPHome connection:

- **On this phone** (the default): detected in plain Java from a few recordings of your own voice. Only the
  speech after the wake word leaves the phone.
- **In Home Assistant (openWakeWord)**: the phone streams its microphone and Home Assistant's openWakeWord
  does the detection, with its trained models. More reliable, but the microphone streams all the time.

> **Status: written and tested on a desktop JVM and against stubs, not yet run on a real phone.**
> The protocol code is tested end to end against a fake Home Assistant client over loopback, the wake word
> detector against synthetic speech and the DLNA speaker against a fake UPnP control point. **None of it has
> met a real Home Assistant, a real phone or a real ESPHome integration.** See
> [What is not verified](#what-is-not-verified). Please report what happens.

## What it is not

- The on-phone wake word detector is a **personal template matcher** (MFCC features and dynamic time warping), not a
  neural model like openWakeWord. It only knows the phrase *you* recorded, in *your* voice, and it is
  noticeably less reliable than openWakeWord, especially in noise or from across a big room. That is what the
  *In Home Assistant* choice is for.
- There is no echo cancellation. The detector pauses while a reply is playing, but speech recognition may
  still pick up the phone's own speaker if you turn the volume up high.
- It is **not an ESP32 and not a flashable ESPHome device**. It only speaks the part of the ESPHome native API
  that a voice satellite with a media player needs. You cannot give it a YAML file or an OTA update, and it
  does not support the API's encryption key or password (see [Security](#security)).
- It is not a launcher-style always-on app: it runs as a foreground service with a notification and holds
  a CPU and Wi-Fi wake lock, so keep the phone on charge.

## Install

Download the APK from the latest release (or from the artifacts of a build run), then:

```
adb install -r droid-dialogue-satellite-*.apk
```

or copy it to the phone and open it (allow "Unknown sources" in the settings first).

## Set up (ESPHome API)

1. Open the app and tap **Start**. Allow the microphone permission if asked (Android 6 and newer). The status
   shows the phone's address and the port (6053).
2. In Home Assistant open **Settings, Devices & services**. The phone should appear as a discovered **ESPHome**
   device named "Droid Dialogue <model>", tap **Add**. If it does not appear (many routers drop multicast between
   Wi-Fi clients), choose **Add integration, ESPHome** and enter the phone's address and port. **Leave the
   encryption key empty.**
3. Home Assistant creates one device with an **assist satellite** and a **media player**. Pick the Assist
   pipeline for it (Settings, Voice assistants).
4. Wake word **on this phone**: tap **Record sample** and, within three seconds, say your phrase. Do this at
   least **three times**, the same way each time, in the room where the phone will stand. Then say the phrase.
   The status line shows a **live score**; it must drop below the **threshold** to be detected. If genuine
   attempts miss, raise the sensitivity (or record more samples). If it triggers on its own, lower the
   sensitivity or record cleaner samples.
5. Wake word **in Home Assistant**: choose that option in the app before **Start**, install openWakeWord in Home
   Assistant (add-on or container, added as a Wyoming device) and choose it, and a wake word, in the Assist
   pipeline. The phone then streams its microphone continuously; the recording controls are switched off.
   You can also switch between the two with the **Wake word engine** select in Home Assistant.

**Talk now** starts a request without the wake word, which is handy to check the Home Assistant side first.
Reply volume follows the media volume keys. **Microphone gain** helps phones with a quiet mic. The connection
type applies the next time you tap **Start**; the place of the wake word switches at once.

### What you get in Home Assistant

- The **assist satellite**: `assist_satellite.announce` (give it a `message` or a `media_id`) and
  `assist_satellite.start_conversation`, plus the usual "talk to the pipeline" flow. Follow-up questions
  continue the conversation when the pipeline asks for it.
- The **media player**: play, pause, stop, volume and mute, state pushed to Home Assistant, and
  `media_player.play_media` and `tts.speak` can target it, and the **Browse media** button of the player works
  (it plays what you pick from Home Assistant's media sources, such as local media). Spoken replies and announcements are played from
  the URL Home Assistant gives, so the same notes as for DLNA apply: the phone must be able to open that
  address (set Home Assistant's **Internal URL** to a plain `http://` address with an IP address, since old
  Android cannot look up `.local` names or use modern TLS), and it plays what Android's own player can decode
  (MP3, WAV, AAC, Ogg, FLAC on Android 3.1 and newer).
- The **log** of the phone, in the ESPHome device's log view.
- The **settings and the wake word samples**, as buttons, sliders and sensors (next section).
- While anything plays, the on-phone wake word is switched off, so the phone does not listen to itself.

### Settings and samples from Home Assistant

The device page in Home Assistant also holds everything that the settings screen of the app has, so you can
record and clear the wake word samples without touching the phone:

- **Buttons:** **Record sample**, **Clear samples**, **Remove last sample**, and **Talk now**.
- **Settings:** **Wake word detection** (a switch), **Sensitivity** (a slider, 0 to 100), **Microphone gain**
  (a slider, 1 to 10 times), **Wake phrase** (a text) and **Wake word engine** (a select: *On this phone* or
  *Home Assistant (openWakeWord)*, which switches at once, without a restart).
- **Diagnostics:** **Samples**, **Match threshold**, **Live match score** (off until you enable it, because it
  changes all the time; it updates at most twice a second, so enable it while tuning), **Detections**, and the
  texts **Recording status**, **Last detection** and **Microphone**.

To record a sample from Home Assistant press **Record sample**. The recording starts three seconds later, to give
you time to get to the phone and get ready, and lasts three seconds: say the phrase near the phone. **Recording
status** follows the steps ("Recording starts in 3 seconds", "Recording for 3 seconds. Say the phrase now",
"Sample 2 saved. Record 1 more"). You need at least three samples, so repeat it. If one went wrong, **Remove last
sample** takes it away. Whatever you change there is saved on the phone at once and shows on the phone's screen,
and the other way round.

### Security

The API runs without encryption and without a password, like an ESPHome device that has neither configured,
and so does the Wyoming connection. Anyone on your network can connect to the port. They can then subscribe as
the voice assistant, and receive the audio the phone streams, they can make the phone play a stream, and they
can change every setting or clear the samples. In
the **In Home Assistant** wake mode the phone streams all the time, so that is the more sensitive setting.
Use it on a network you trust, and do not expose the port to the internet.

## Wyoming and DLNA

Choose **Wyoming** in the app to use the older connection. Then the phone is a Wyoming satellite on port 10700
(Home Assistant: **Add integration, Wyoming Protocol**, or discovered automatically on Android 4.1 and newer),
and the wake word is always detected on the phone.

There are two ways Home Assistant can make the phone speak in this mode. Both work at the same time.

**1. Announcements (Wyoming).** The phone is an Assist satellite, so Home Assistant offers the action
`assist_satellite.announce` for it: give it a `message` (spoken with the pipeline's voice) or a `media_id`.
Home Assistant does not turn a Wyoming satellite into a `media_player`, so `tts.speak` and
`media_player.play_media` cannot target it this way.

**2. Media player (DLNA).** For that, the phone also announces itself as a DLNA / UPnP media renderer.
In Home Assistant open **Settings, Devices & services**. The *DLNA Digital Media Renderer* integration finds
devices by itself and shows the phone as **Discovered**, named "Droid Dialogue <model> Speaker". If it does not
show up, use **Add integration, DLNA Digital Media Renderer** and, if it asks for the device's address, give
the one the app shows under *Speaker*, for example `http://192.168.1.50:49152/description.xml`. You then get a
`media_player` with play, pause, stop, volume and mute, and the `media_player.play_media` and `tts.speak`
actions can target it.

Things to know:

- Home Assistant's own documentation warns that the TTS action "might not work" with some DLNA devices. It is
  built to work with this one, but that has not been tried with a real Home Assistant.
- The player state in Home Assistant is **polled**, so it can be a few seconds behind. (The phone refuses
  event subscriptions on purpose; Home Assistant then falls back to polling.)
- Only `http://` and `https://` addresses are accepted, and the notes on the Internal URL above apply.
- Anyone on your network can make a DLNA speaker play a stream, there is no password in the standard. Untick
  *Also be a speaker* if that bothers you. It applies the next time you tap Start.

## What is not verified

Be aware of these before you spend an evening on it:

- **Real Home Assistant.** Everything about the ESPHome API was written from the published protocol and
  ESPHome's source, and tested against a fake Home Assistant that I wrote from the same understanding. If I
  misread something, both sides share the mistake. The message and field numbers were checked against the
  generated code of a recent ESPHome release, not against the `.proto` file itself.
- **Discovery.** Home Assistant only offers an ESPHome device automatically when it finds the right multicast DNS
  record. The app answers those itself (Android 4 cannot publish them through the system), by listening on UDP
  port 5353 next to the system's own service. Whether that works on Android 4.4 is untested. If the status says
  discovery is off, add the phone by address; that always works if the port is reachable.
- **How Home Assistant picks the wake word for an ESPHome satellite** in the *In Home Assistant* mode. The phone
  sends the request the way ESPHome devices do, and Home Assistant should use the wake word of the pipeline;
  if your version asks for the wake word somewhere else, that mode will not work yet. The on-phone mode does
  not depend on it.
- **The settings and sample entities.** The messages for buttons, a switch, sliders, a select, a text and sensors
  are tested against the same fake Home Assistant, but how a real Home Assistant draws them (names, grouping, the
  disabled live score) has not been seen, and neither has recording by button on a real phone. The microphone part
  of the app (`MicCapture`, which owns the samples) is Android only and has no desktop test: it is compiled
  against stubs, not run.
- **Other places.** A real phone, CPU and battery use of the always-on streaming mode on a weak phone, the real
  Android build (the SDK `d8` and `aapt2` steps run only in GitHub Actions or `build-in-workspace.sh`, not
  where this was written), and old phones other than the Xperia E1 target.
- **Not built:** wake word models that run on the phone (microWakeWord). The choice is the personal templates on
  the phone, or openWakeWord in Home Assistant.

## Build it yourself

Pushing to GitHub builds it automatically (`.github/workflows/build.yml`): the tests run, then an APK is
built and attached to the run. Push a tag like `v1.0.0` to publish a release.

In a fresh Linux workspace (Codespaces, a dev container, a cloud VM) one command installs the JDK, the
Android SDK pieces it needs, runs the tests and builds the APK:

```
bash build-in-workspace.sh
```

(`SETUP_ONLY=1` only installs the tools, `SKIP_TESTS=1` skips the tests.) It uses `apt-get` for the JDK and
downloads the Android command line tools from Google, so it needs internet access.

Or do it by hand. You need a JDK 17+, the Android SDK (`ANDROID_HOME`) with a platform and build-tools, and `zip`:

```
./test.sh     # desktop tests, no Android needed
./build.sh    # build/droid-dialogue-satellite-<version>.apk
```

The build uses the SDK command line tools directly (javac, d8, aapt2, zipalign, apksigner) with `--min-api 14`
and has no dependencies beyond the Android framework. By default it signs with the debug key. For a key you
control, set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` (and `KEY_PASSWORD`); in GitHub Actions set the
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` secrets.
Android only updates an app in place when it is signed with the same key.

## How it works

- `esphome/`: the ESPHome native API (plaintext). Home Assistant connects to the phone on port 6053 and the
  protocol is hand-written (`Pb` reads and writes protobuf, `Frames` the framing, `Msg` the messages). `ApiServer`
  takes the connections and `EsphomeSatellite` is the state machine: it answers `hello` and `device info`, lists
  the media player, pushes its state, and runs the voice pipeline. After the wake word it sends a
  `voice assistant request`, streams the microphone as audio messages, follows the pipeline events and plays
  the reply URL from the `tts end` event. `Mdns` answers `_esphomelib._tcp` queries so Home Assistant can
  discover the phone. With the wake word in Home Assistant it starts a request with the wake word flag and
  streams the microphone all the time, and re-arms after each run. `DeviceControls` is how the app shows its
  settings and samples to the satellite, which turns them into entities (`AppControls` in `app/` implements it);
  it pushes a new state whenever a value changes, on the phone or in Home Assistant.
- `core/`: the Wyoming protocol and the Wyoming satellite state machine. Home Assistant connects to the phone. It sends
  `describe`, the phone answers with `info` (a satellite called "Droid Dialogue <model>"), and Home Assistant
  keeps the link alive with `ping` and `pong`. On the wake word the phone sends `detection`, `run-pipeline`
  (from speech recognition to speech output), `audio-start` and `audio-chunk`s of 16 kHz mono 16-bit audio.
  When Home Assistant sends `transcript` the phone stops streaming; the reply arrives as `audio-start`,
  `audio-chunk`s and `audio-stop`, and the phone answers `played` after it finished speaking.
- `wake/`: 25 ms frames every 10 ms become 12 MFCCs; a streaming DTW matcher compares them with your recorded
  templates and fires when the match is close enough and enough of the matched stretch was speech. The
  threshold comes from how much your own samples differ from each other, scaled by the sensitivity slider.
- `dlna/`: the UPnP media renderer. SSDP discovery on UDP 1900, a tiny HTTP server for the device description
  and the SOAP control calls (AVTransport, RenderingControl, ConnectionManager), written without any library.
  It only talks to a `MediaBackend`; the app plugs `android.media.MediaPlayer` in.
- `app/`: the foreground service (it starts one of the two connection types), microphone capture (`AudioRecord`), reply playback (`AudioTrack`) and a
  small UI built in code. Everything newer than API 14 sits behind an SDK version check. Some old phones
  cannot record at 16 kHz; the app then falls back to 48, 44.1, 32 or 22.05 kHz and converts to 16 kHz itself
  (the status line shows which rate is in use).

Audio only leaves the phone after the wake word (or **Talk now**), goes only to the Home Assistant that is
connected, and stops when Home Assistant has the transcript.

## Troubleshooting

- *The phone is not discovered as an ESPHome device:* add it by address (**Add integration, ESPHome**). If the
  status says discovery is off, another app or the system may be holding UDP port 5353.
- *Home Assistant says the connection needs an encryption key or fails to connect right after adding:* the phone
  does not support encryption. Leave the key empty; if the device was added with a key, remove it and add it again.
- *The wake word in Home Assistant mode never fires:* the status shows a *Problem* line when Home Assistant
  reports that it has no wake word engine. Install openWakeWord and select it in the pipeline.
- *Record sample from Home Assistant does nothing:* the satellite has to be running. Look at **Recording
  status**, and at **Microphone** if it never gets past "Recording starts in 3 seconds".
- *Home Assistant cannot connect:* check the address, port and that both are on the same network; some
  routers isolate Wi-Fi clients from each other.
- *Microphone unavailable:* another app is using the mic, or the permission was denied.
- *Nothing is heard after the wake word:* try **Talk now**; if that works the wake word needs more samples
  or a different sensitivity, if not look at the pipeline and last event lines in the status.
- *The speaker is not offered in Home Assistant (Wyoming connection only):* add the integration by hand (see
  *Wyoming and DLNA*). Many routers drop multicast between Wi-Fi clients, which breaks discovery but not the speaker itself. If the status says
  discovery is unavailable, another app may be using the SSDP port.
- *`tts.speak` or `play_media` is silent:* check that Home Assistant's Internal URL is a plain `http://` address
  with an IP address (not a `.local` name) that the phone can open, and that the media volume of the phone is
  not zero. The Android log (`adb logcat -s DroidDialogue`) shows what the speaker received.
- *Android 14 and newer:* the microphone permission must be granted before **Start**.
