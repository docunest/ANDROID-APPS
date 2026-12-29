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
- **From the Mac (same network): REST API** on the Z1, `http://<z1-ip>:8080/api/dictaphone/v1`
  (address and key are on the Dictaphone screen; the key only shows on the wall screen itself):
  | | |
  |---|---|
  | `GET /status` | recorder status |
  | `GET /recordings?since=&until=&other=include\|only\|exclude&limit=` | list, newest first (`updatedAt` for syncing) |
  | `GET /recordings/<id>` | full metadata: times, speech spans, transcript segments with voices, `custom` |
  | `GET /recordings/<id>/audio`, `/transcript` | `.m4a` (Range) / text with clock times |
  | `PATCH /recordings/<id>` | `{"custom":{…}}` merged (`null` removes); `{"transcript":{"segments":[…],"source":"mac"}}` replaces |
  | `DELETE /recordings/<id>[?hard=1]` | to trash (purged after 7 days) or gone now |
  | `POST /recordings/<id>/keep` | a TV-only recording becomes normal and is transcribed |
  Ids look like `2026-11-30_091500`. Reading is open on the camper network (like the screen); PATCH,
  DELETE and POST need `Authorization: Bearer <key>`. A transcript pushed from the Mac is never
  overwritten by the Z1's own.
- **Mac script**: `camper/tools/dictaphone-sync.py` (Python 3, nothing to install) — `pull` (new and
  changed only, to `~/Dictaphone/<date>/`; TV-only ones to `_other/`), `list`, `meta`, `transcript`,
  `delete`, `keep`. Run `dictaphone-sync.py -h`.
- **adb**: `adb pull /sdcard/Android/data/com.docunest.camper/files/dictaphone/recordings`.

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

Every push to `camper/` runs the protocol tests and builds; pushes to `main` publish release `camper-vN` (`.github/workflows/camper.yml`).
The signing key `camper.keystore` is committed on purpose, so builds install over each other.
Locally: `./gradlew testDebugUnitTest assembleRelease`.

## Pause for a hike (`Pause.kt`)

`POST /api/pause` hands the Z1 to the hike app (`../hike`): this app stops everything (control, dictaphone, camera,
Bluetooth) and the hike app becomes the home screen, also after a restart. Refused while the diesel heater runs. It ends from
the hike app's button, or by itself when the hike app is uninstalled. As device owner this app also installs the hike app's updates.

## Self-update

The app checks GitHub releases (`camper-vN`, from `main` only) 2 minutes after start and then every 6 h; *App vX · check*
on the Dictaphone screen (or `POST http://<z1-ip>:8080/api/update`) checks now, and so does the MapPal connector tool `camper_update`
(`camper_status` shows the installed version). With root it installs silently; without root Android 11 shows one *Update* tap on the wall screen (the very first time also
*Allow from this source*). The version is on the Dictaphone screen and at `GET /api/update`.

No tap without root: make the app device owner, once, over adb (no Google account may be on the phone; undoing it
needs a factory reset):

```sh
adb shell dpm set-device-owner com.docunest.camper/.AdminReceiver
```

## Camera & away mode (`security/`)

One more self-describing device, `security`, on the Z1 and the remote page:

- **Live view and talk** (`LiveCall.kt`): *Watch live* on MapPal `/camper` makes a WebRTC offer; MapPal passes it to the
  Z1 as a `live` command and brings back the Z1's answer (`/api/camper/live`). Video and both voices then go straight
  between phone and Z1 (STUN only: Starlink gives the Z1 a public IPv6). *Talk* plays the phone's voice on the Z1
  speaker. The dictaphone pauses during a call. Ends when the phone leaves, after 20 s without link, or after 30 min.
- **Camera**: front (screen side, the Z1 stays a wall screen) or back, a control on the device; switches during a call.
- **Camera test on the camper Wi-Fi**: `http://<z1-ip>:8080/camera`. Video is the same WebRTC call, answered by the Z1
  itself (`POST /api/live`, no MapPal): hardware video, 720p 30 fps, late frames dropped; the page shows resolution,
  fps and buffer. Fallback *Photos* (`CameraStream.kt`, `GET /api/camera/frame`): the newest JPEG, the next asked for
  only after showing it, so it never falls behind. Only while the page is open.
- **Armed** (`BarkDetector.kt`): the mic listens (with the dictaphone off it records nothing) and raises an alarm on
  sustained loud noise: loud = at least *margin* dB over the room's quiet level, and only loud stretches of ≥ 0.25 s
  count (a footstep is shorter, a bark longer); alarm after *loud for* seconds of that within *within* seconds, then
  5 min quiet. Defaults 20 dB, 2 s, 10 s; all three are controls. The alarm is a `security / alarm` event, the
  `alarm` reading (rules can use it) and a notification on every phone that turned on *Phone alerts* on `/camper`
  (MapPal `/api/camper/alarm`, Web Push).
- Permissions: as device owner the app grants itself the mic and camera (`OwnerGrants.kt`); the service runs with the
  microphone and camera types.

## Remote log

`LogShip.kt` sends the app's own log to MapPal every minute: everything the app logs, Android warnings, web UI console,
crashes, and why Android ended earlier runs. Repeats within 10 minutes are counted instead of stored; keys from
`camper.env` are blanked; nothing said in the room is ever logged. Up to 5000 lines wait on the phone while offline.
Read them with the MapPal connector tool `camper_logs`, or `GET /api/camper/logs?format=text`.

Planned: Victron over Bluetooth, the diesel heater.
