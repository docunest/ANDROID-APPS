# Camper — wall screen + always-on climate control

One app on the Sony Xperia Z1 on the camper wall (Android 11, 32-bit). Nothing else installed:

- **Kiosk**: it is the phone's HOME app, so it opens after every boot or power cut. It's fullscreen with no Android bars,
  the screen stays on, the backlight dims at night, and Back never leaves it.
- **Controller**: a foreground service polls the devices every 30 s and applies the rules, independent of the screen.
  It keeps a wake lock, a Wi-Fi lock and a multicast lock (for discovery), and restarts on boot, update and power-on.
- **UI**: the same web UI (`app/src/main/assets/web`) is served on port 8080. The kiosk shows it from `127.0.0.1`;
  phones on the camper Wi-Fi open `http://<z1-ip>:8080`.

No cloud is used at runtime: both devices are controlled over the local network.

| Device | Protocol (ported to Kotlin, byte-checked against the Python libraries) |
|---|---|
| Beok TOL47 floor thermostat | Tuya local 3.5: AES-GCM frames, session-key handshake. Found by ID with the 3.5 "app" broadcast to UDP 7000. **DP 104 (factory reset) is refused.** |
| Midea portable AC | Midea V3: 8370 transport (token handshake, AES-CBC), 5A5A packets, AA frames. Found by ID via UDP 6445. Beeps off. |
| Weather | Open-Meteo, location rounded to 0.1°. |

## Rules (same as the Python agent)

- Nothing is written until you pick something; until then the dial mirrors the devices.
- Calibrated inside temperature = 50/50 of the thermostat and the AC sensor. "Control heating by" can pick either raw sensor.
- Floor: Off / On (24°) / Auto (night 23°, cloudy 22°, sunny 20°). The thermostat keeps regulating itself;
  the app shifts its setpoint by the sensor offset, so if the app dies the floor still works.
- Cool / Cool+: AC cool 24° on low fan / 22° on high fan, floor off. Dehumidifier: AC dry with a timer, alongside heating.
- Diesel / Max are shown but refused until the heater is connected.

## Room dictaphone (package `dictaphone`, owner 2026-11-30)

The Z1 listens to the room all the time and keeps only the time around speech:

- **Retroactive filter.** Processed audio goes to a rolling tape on disk (`spool/`, one-minute files).
  Every speech moment keeps **N minutes before and after** (default **3**, editable on the screen:
  15 s … 30 min); overlapping windows become one recording; everything further from speech is deleted.
  Long conversations are saved in 30-minute parts. A power cut loses nothing already on the tape.
- **Voice detection** (`Vad.kt`): louder than the learned room noise, in the voice band, tonal, and
  moving like syllables. Fans, fridge, hum, rain and steady tones don't trigger it.
- **Audio cleanup for a 30 m² room** (`Enhancer.kt`, ~2 % CPU): both Z1 microphones averaged (if the
  phone offers them), 90 Hz high-pass, gentle noise reduction (max −10 dB, so words stay natural),
  voice-led auto gain (far and near voices at a similar level), soft limiter. "Noise cleanup" can be
  switched off on the screen.
- **Saved as** `recordings/<date>/<time>.m4a` (AAC 32 kbit/s ≈ 14 MB per hour) + `.json` (speech
  spans, transcript segments, marked `source: ai`) + `.txt` (transcript with clock times). The app
  never deletes recordings; it pauses at 300 MB free.
- **Family voices vs TV** (`VoiceId.kt`, `Speakers.kt`): each family member taps *Voices → Teach voice*
  and reads the shown text (~15 s of speech). The Z1 then fingerprints every saved speech part on the
  phone itself (sherpa-onnx + 3D-Speaker CAM++, ~0.5 s per 3 s of audio, nothing leaves the Z1):
  - a family voice anywhere in a part → kept and transcribed, labelled with the name (`Ona: …`);
  - other voices inside a family conversation → stay in the audio, no transcript;
  - a recording with only other voices (TV, radio) → `maybe/`, no transcript, **deleted after 7 days**
    unless *Keep* is tapped (then it is moved back and transcribed).
  No voices taught, or the filter off → everything is kept as before. Proof on synthetic room audio
  (Azure voices, reverb + noise): own voice 0.66–0.84, eight other voices ≤ 0.26, threshold 0.45.
  The model (29 MB, checked by SHA-256) is added to the APK by CI; the APK is 32-bit ARM only (~42 MB).
- **Transcript**: only the speech parts (not the padding) go to MapPal `/api/dictaphone/transcribe`
  (Whisper large-v3, Lithuanian). Clips wait in `pending/` through any outage and are retried; the
  audio is always the ground truth, so a failed transcript can be redone later.
- **Screen**: the home screen shows a 🎙 status button → Dictaphone screen: on/pause, padding,
  live level, noise cleanup, recordings with player and transcript. Phones on the camper Wi-Fi see
  the same at `http://<z1-ip>:8080/#dict`.
- **Copy everything off**: `adb pull /sdcard/Android/data/com.docunest.camper/files/dictaphone/recordings`.

Place the Z1 in the middle of the room's long wall, microphones (bottom edge) not facing a corner.

## Setup on the Z1 (once, over adb)

```sh
adb install -r camper.apk
adb shell mkdir -p /sdcard/Android/data/com.docunest.camper/files
adb push camper.env /sdcard/Android/data/com.docunest.camper/files/camper.env   # device keys, never in git
adb shell pm grant com.docunest.camper android.permission.RECORD_AUDIO      # dictaphone (or tap Allow once)
adb shell cmd package set-home-activity com.docunest.camper/.MainActivity
adb shell dumpsys deviceidle whitelist +com.docunest.camper
adb shell am start -n com.docunest.camper/.MainActivity
```

`camper.env` keys:
- `TUYA_THERMOSTAT_ID`, `TUYA_THERMOSTAT_LOCAL_KEY`
- `MIDEA_AC_ID`, `MIDEA_AC_TOKEN`, `MIDEA_AC_KEY`
- `CAMPER_LAT`, `CAMPER_LON` (city level)
- `DICTAPHONE_TOKEN` (transcripts; uses `CAMPER_REMOTE_URL`, or `DICTAPHONE_URL` if set)

To leave the kiosk: Settings → Apps → Default apps → Home app.

## Build

Every push to `camper/` runs the protocol tests and publishes release `camper-vN` (`.github/workflows/camper.yml`).
The signing key `camper.keystore` is committed on purpose, so builds install over each other.
Locally: `./gradlew testDebugUnitTest assembleRelease`.

Planned: self-update from GitHub releases (like `dock`), Victron over Bluetooth, the diesel heater.
