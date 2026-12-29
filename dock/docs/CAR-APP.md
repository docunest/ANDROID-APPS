# Car app (Car home → Apps → Car)

Owner, 2026-12-26. Screen: `home/…/assets/home/carapp.js`. Work: `core/CarFeed.kt`, `core/PositionBackup.kt`, `core/AwakeCheck.kt`;
rules without Android, tested: `core/car/` (`CarAppTest.kt`). **Built from best estimates; to be corrected after a drive.**

## Measured or estimated

| Value | From | Sure |
|---|---|---|
| Speed, rpm, tank, range, outside temperature, average consumption | controller message `A1 19` in KSW's log, live, no root | ✅ idle · 🟡 while driving |
| Gear, handbrake, doors | `A1 10`, `A1 12` | ✅ P · 🟡 others |
| Engine load, fuel per hour | estimated: speed, rpm, slope, weight (`EngineModel`), corrected by the tank gauge at each refuel | 🟡 |
| Oil and coolant temperature | estimated from fuel burnt (`Heat`), shown with `~`. Raw `3F9` instead, only with a live raw feed | 🟡 |
| Too hot | only from measured temperatures. **Never from the estimate** | needs a raw feed |
| Turbo cool-down (20–120 s) | estimated from the load before the stop | 🟡 |
| Car's GPS (`34A`) | only with a live raw feed | needs a raw feed |

**Raw feed:** `canrelay` (dock/home/canrelay, `Relay.kt`) sits before KSW's service: ~430 messages/s on time (proven on the car 2026-12-27, parked and rolling;
not yet at speed). Starts once per power-on standing with the handbrake on; switch "Raw car data" on the Tests page. KSW's own recorder is ~9x too slow and never used.
Not usable yet: `349` as fuel level (its two values slosh against each other and don't add up to KSW's litres).
`RawClock` compares the car's seconds counter (`328`) with the real clock and lets raw values through only when they keep pace.
A feed that keeps pace (a listen-only CAN adapter, or a way around KSW's slow handling) needs no more than calling the same decoder.

## Parts

- **Refuels:** tank at least 4 l higher after a stop than while driving (medians, kept over a power-off) → a card asks for litres, price
  per litre or total; only while standing. `files/core/fuel.json`.
- **Fuel test:** Start/Stop, to compare driving modes on cruise control. The mode is chosen by hand (the car's message for it isn't known).
- **History:** a line every 5 s while the engine runs, `files/core/car/<day>.csv`: time, speed, rpm, load, l/h, coolant, oil, measured, score, mode, km. Not deleted.
- **GPS choice** (setting on the GPS page, `gpspick.js`): *KSW only* = the unit's, no help, no parked position; *Auto* = the order below; *BMW* = the car's whenever it arrives,
  no pauses, else the unit's. While recording a comparison apps always get the unit's.
- **GPS backup** (Auto): the unit's GPS → the car's → speed along the route (3 s without a fix, moving, at most 15 min or
  ±600 m) → the saved parked position. Android pauses the real chip meanwhile, so every 20 s it gets 5 s. Without a route: straight on.
- **Which GPS is better** (GPS page → Compare, `GpsScore`): the same scores for the unit's and the car's GPS, per power-on: time to the first fix, gaps,
  distance between fixes against the car's speed, lag, distance beside the route, jitter. List: `files/core/gps-scores.jsonl`; log every 10 min.
  Speed and jitter can't see a steady offset, only the route can. Some chips freeze their position while parked: then parked jitter is 0 and says nothing.
- **Compare both on a map** (GPS page → Compare → Record, `GpsTrack`): raw positions of both, a dot per change, up to 90 min; the GPS backup is off meanwhile. A tap on
  a dot shows the other GPS in the same second. `files/core/gps-tracks/<start>.csv` (stays on the unit). The car's path needs a live raw feed.
- **Drive recorder** (`DriveLog`, switch on the Tests page, on by default): every controller message and the unit's real fixes, `files/core/drives/<ms>.log`.
  Only listens; KSW's raw recorder stays off. Holds positions: keep it off the repo and out of uploads. Not deleted; stops below 500 MB free.
- **Car clock** (`A1 18`, `Upkeep.fromCar`): only until GPS or the internet gave the time, only if later than the last good time.
- **Awake check:** by hand, only in P with the handbrake on and the engine off. Listens through the relay (12 s).

## Read a drive back

Debug log tags `CARAPP` (feed live or late, refuels with calibration, fuel tests, awake checks), `BACKUP` (every takeover, how far it went
on, how far off it was when the real GPS came back) and `APP` (car clock).

## To check on the first drive

- [ ] `A1 19` keeps coming at a steady speed; its speed against GPS (`speedFactor`)
- [ ] A tunnel on a route: Waze's "no GPS" alert, jumps at the exit, the `BACKUP` line
- [ ] Tank noise on slopes: does the refuel card come by mistake?
- [ ] Warm-up against the car's own display; estimated l/100 km against the car's average
- [ ] Does `A1 18` come at all, and in which time zone?
- [ ] `A1 10` gear in D, R, N

## Teach (2026-12-28)

Tab "Teach": the driver switches one thing (driving mode, air conditioning, seat heating, rear window heating, wipers, high beam, window),
taps what it is now, and `car/Teach.kt` keeps the bits that followed every switch there and back. Needs the raw feed; only standing with
the handbrake on; it only listens. Once the driving mode is taught, the app reads it from the car and nobody has to tap it. What was
found goes to the log (`CARAPP taught …`), so it can become a fixed code in `CarCodes`.

## Fuel level

The tank shows tenths ("~"): the gauge's whole litres, moved down by the estimated use, never more than about half a litre from the
gauge's middle value (`FuelLevel`). The raw tank sensors (`349`) aren't used: they move by litres when the fuel sloshes.

## Raw data at once, and Auto in tunnels (2026-12-28)

- **Trial, switch "Raw car data at once"**: the relay starts as soon as Car home's background part runs (tries every second for the first
  90 s of power-on), unless the car is known to roll. It doesn't wait for the handbrake's message. Each power-on's times go to
  `starts.jsonl` (`StartLog`) and onto Compare: first position of each GPS, distance between them, raw data, how long KSW was silent.
- **Auto** takes the car's GPS 3 s after the unit's last fix, or at power-on before the unit has one, and stays on it: it looks for the
  unit's only while standing or after 10 min. The estimate from speed and route still looks every 20 s.

## Caravan: no reversing camera (2026-12-28, trial)

The unit's controller switches to the BMW's camera by itself and only then tells Android (`11 01..03-01`, off `-00`). For 20 min after the
DVR button (`CaravanCam`, switch "Caravan: no reversing camera") the picture that was on screen is asked back: `ANDROID_MODE` (602), or the
DVR (609) when that was open; once more after 1.2 s, at most 4 times in 10 s. A new power-on ends it. Whether the controller obeys in
reverse is unproven: see the log, tag `CARAVAN`. KSW's own setting `RearCamType` (0 aftermarket, 1 original, 2 aftermarket 360) has no "off".

## Reversing camera stuck: raw data off (2026-12-29)

Owner: in reverse the BMW's camera comes and stays until the next power-on. Seen in the log on 2026-12-28 16:38:33 (2.204, relay running,
caravan mode not armed): `11 03-01` and never `03-00`; on 2026-12-27 16:24 without raw data `03-00` came after 36 s. Likely the controller
misses the end of reverse while it streams the raw messages (`70 0F-01`). So `raw.relay`, `raw.early` and `caravan.camera` are off by
default. Before the raw data is on again: a parked test, reverse in and out, with raw off, with raw on, and with raw paused on `11 0x-01`.

Since then `canrelay` pauses raw itself from `11 0x-01` until 5 s after `-00` (no BMW GPS meanwhile). Unproven on the car: Tests page →
"Reversing camera with raw data" (`ReverseTest`, tag `REVERSE`) counts ten shifts and gives the port back when the camera stays on 30 s.

## Raw data on again, with a black box; sensors, G-force, power badge (owner, 2026-12-29)

- **`raw.relay` is on by default again** (and switched on once on every unit, `sw.rawOn1229`). `raw.early` and `caravan.camera` stay off,
  so only one thing changes at a time. The pause in reverse stays.
- **Is raw data the cause?** Not proven. Reverses with raw on: 4, camera stuck in 2; without: 5, never. That can be chance (about 1 in 6).
  For it: the relay's rate sits at 412-433 a second parked or driving, so the controller is at a limit, and in KSW's recordings of
  2026-12-26 over half the counter steps of protected messages are missing (there KSW's own slow reading may be to blame).
- **Black box** (`ReverseBox`, `ReverseWatch`, tag `REVERSE`): `files/core/reverse/<ms>.log` = every message, raw too, from 20 s before the
  camera to 20 s after, then the relay's log. To look for: does `11 03-00` come; does 0DC leave R; does 37A leave A0; gaps in the counters.
- **Stuck** = 20 km/h or more four messages running with the camera "on". Then the relay sends raw again by itself, and Android is asked
  back: 602, 6 s later 601 + 602 (three tries). Whether the controller obeys is unproven; the file says.
- "Show Android" after power-on (`PowerOn`) is skipped while the reversing camera is on.
- **Sensors tab** (`CarSensors`): every decoded field, "?" = likely only. Sources: monorepo `docs/ksw/docs/can-recorder.md`.
- **G-force tab**: raw `1A0`, 0.025 m/s2 a step (fitted, about right), asked 8 times a second only while open (`car g`).
- **Fuel** (`FuelCounter`): raw `2C4` counts burnt fuel; the size of a step is learned over 5 l of tank drop, then replaces the estimate.
- **Gear and driving mode** come from the car (`3F9`, `3A7`); the older ways are the fallback.
- **Badge over Waze** (`EngineBadge`): kW at the flywheel (estimated) and a load bar. Only when abnormal does it change colour and name it:
  coolant from 110, oil from 130 or 15 over its own normal, load over 75 % for 20 s, over 3,000 rpm with oil under 50.
