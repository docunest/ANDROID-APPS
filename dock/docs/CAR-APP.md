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

## Caravan: hiding the reversing camera is impossible (tested on the car, 2026-12-29, 19:47-19:54)

Tried live in reverse with the owner watching: 602 show Android, 609 DVR, 609+602, 601+602, 604 source 1 + 602, 602 twelve times; all again
with `RearCamType` 0. The controller got each one (`69 12-01`, `69 12-02`, `67 05`, `67 01` in the log) and changed nothing: it owns the
picture until reverse ends. `RearCamType` does choose the input: 1 = the BMW's (`11 03-01`, source `1C 02`), 0 = the unit's own camera
input (`11 01-01`, `1C 04`). 2 ("aftermarket 360") was set but no reverse followed, so it's untested. Back on 1. The caravan mode is removed.

## Reversing camera stuck: raw data off (2026-12-29)

Owner: in reverse the BMW's camera comes and stays until the next power-on. Seen in the log on 2026-12-28 16:38:33 (2.204, relay running,
caravan mode not armed): `11 03-01` and never `03-00`; on 2026-12-27 16:24 without raw data `03-00` came after 36 s. Likely the controller
misses the end of reverse while it streams the raw messages (`70 0F-01`). So `raw.relay`, `raw.early` and the caravan mode were off by
default. Before the raw data is on again: a parked test, reverse in and out, with raw off, with raw on, and with raw paused on `11 0x-01`.

Since then `canrelay` pauses raw itself from `11 0x-01` until 5 s after `-00` (no BMW GPS meanwhile). Unproven on the car: Tests page →
"Reversing camera with raw data" (`ReverseTest`, tag `REVERSE`) counts ten shifts and gives the port back when the camera stays on 30 s.

## Raw data on again, with a black box; sensors, G-force, power badge (owner, 2026-12-29)

- **`raw.relay` is on by default again** (and switched on once on every unit, `sw.rawOn1229`). so is `raw.early` (for the
  clock). The pause in reverse stays; on the car 2026-12-29 it worked: camera on, raw paused, camera off 77 s later, raw again after 5 s.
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

## The right clock at power-on (owner, 2026-12-29: "I saw the old clock for 5 seconds", "even earlier")

The unit loses its clock with the power and shows the last switch-off until the web or GPS answers. The car's seconds counter (raw `328`) goes
on while the car is off: real time minus counter stayed within about 1 s from 27 to 29 December. `Upkeep.fromCounter` learns that difference
when the web gives the time, and at the next power-on sets the clock from the first raw message (about 22 s with `raw.early`). Until some
source is sure, Car home shows `--:--`, for 3 min at most.

## Brightness by the sun (owner, 2026-12-29: "100 % by default, unless it's pitch dark")

The unit dims when the headlights are on. `ScreenLight` sets KSW's `Brightness` (controller `6C 01-NN`) from the sun's height instead: 100 %
to -6°, 90 % at -9°, 80 % at -12° and below (`NightDim`), switch `night.dim`, and sends it again when the headlights change. The factory setting
"Backlight auto control" (`Backlight_auto_set`, controller `70 13-NN`) was 0; set to 1 on the car 2026-12-29 20:00 as a try, effect with
headlights not seen yet.

## Trip cost (owner, 2026-12-29)

"Is 90 worth it against 80", "arriving 1 hour or 10 minutes before closing is different", "up at 80 and down at 100 against steady 90", "what
do changing limits cost". `core/car/RoadSim.kt` drives the road second by second with `EngineModel` (weight, air, slope, speeding up; engine braking
burns nothing); `core/CarPlan.kt` makes the three pages; in litres, and in euros at the last refuel's price (`FuelBook.price`).
- **My route**: the rest of the way to Waze's destination at each cruising speed. Speeds of the stretches and heights come with the route
  (MapPal `/api/dock/road`: OSRM, EU-DEM). OSRM expects less than the limit on open roads, so those count x 1.22 (a guess). No traffic, no stops.
  Closing time: the place at the destination in the offline packs, else set by hand. `SpeedChoice.pick`: the slowest speed that leaves 30 min;
  else the earliest arrival while it's open; closed anyway = the cheapest. Without a closing time nothing is recommended.
- **Hills**, **Changing limits**: any slope, length and speeds. "Ask Claude" hands the page's numbers to Claude on the unit.
- **How sure**: litres are the model x `engine.calibration` (tank gauge) until the car's own fuel counter has counted 3 l at over 30 km/h, then x
  counter / model, with and without the caravan apart. Recordings until 29 December can't fix the scale: 88 km used 4-6 l by the gauge, 4.7 l by the model.
- Model, car alone / with the caravan (3.3 t), 100 km flat: 80 km/h 4.1 / 9.5 l, 90 4.5 / 11.0, 100 4.9 / 12.7, 120 5.9 / 16.6.

## Towing, slip, climbs, timer, drives (owner, 2026-12-29). Rules: `core/car/DriveWatch.kt`, `TripLog.kt`

- **Caravan sway**: turning rate (raw `1A0`), four swings in a row of 3 °/s or more side to side, half a swing 0.3-1.8 s, over 60 km/h. Works with
  caravan mode on or off. The limits are estimates: tune them after a towing drive (log "sway at", `Sway.most`).
- **Is the caravan on**: measured litres against the model for the car alone at 60-110 km/h, over 200 s: over 1.7 x = on, under 1.3 x = off. Asks once
  per start; only the driver switches caravan mode. Weight from pulling away, the middle of 40 or more. Needs the fuel counter's step learned (5 l).
- **Mountains** (Engine tab): slope, height, oil and coolant per minute; warns when 112° coolant or 132° oil is under 6 min away.
- **Wheel slip**: raw `254`, wheel 1 against 3 and 2 against 4 (same side, by the bends driven), more than 3 km/h and 8 % for 0.15 s.
- **Gear and revs, timer** (G-force tab): 0-50, 0-100, 80-120, braking 100-0 by the car's own speed (`1A1`), bests kept.
- **Drives**: a report per drive (`trips.jsonl`; under 20 min off = the same drive) and the dashboard's messages (`5C0`, `dash-messages.jsonl`).
- **Tyre pressure isn't sent here**: `31D` was `000000000000C0F0` in all 265 messages, `369` only a counter and a fixed state.

## Replay, real range, score, parked car, lost link (owner, 2026-12-29)

- **Replay** (Drives, "Map"): the 5-second history rows now carry position, height and the strongest force; the line is coloured by speed, fuel, load or
  force, a tap shows everything. Only for drives from this version on. Positions stay on the unit.
- **Range, real** (Engine tab): tank less 4 l over the litres per km of the last 40 km or so (`RangeLeft`); starts anew when the caravan goes on or off. A
  card under 70 km.
- **Driving score**: the first formula gave 100 to every recorded drive. Now over 1.2 m/s² pulling away, 1.5 braking, 2.0 sideways, 2,900 rpm: 84 and 86 for the
  brisk recorded drives, 99 and 100 for the calm ones. Older rows keep their old scores.
- **Refuels**: totals per month. The detector gave no false refuel on four recorded drives; a real one hasn't been seen yet.
- **Parked car**: `ParkedCar` sends place, locks, open doors, tank and range to MapPal (`/api/dock/parked`) 3 s after the engine stops and at every change of the locks
  while the unit lives. The phones read `/parked` with their MapPal login only.
- **Lost link**: Waze didn't take it = sent once more by itself; only when that's lost too, Waze is restarted.

## Power, measured (owner, 2026-12-30: "not calibrated, too often 0 kW")

- kW now comes from the car's crankshaft torque (raw `0A5`, 12 bits from b2, half Nm, less 1023.5) times rpm. The estimate showed 0 in 23 % of the driving time of the
  recordings; in a sixth of those moments the engine gave over 5 kW. The highest torque ever seen is exactly 400 Nm.
- The bar of the badge is the share of 140 kW (it was the share of what's possible at the current revs). Foot off = 0, idling = 2 to 4.
- One meter at a time: the strip of a full-screen video leaves its kW out while the badge over Waze is on the screen (`Host.kwShown`).
- Load, and with it the turbo cool-down and the "hard work" alarm, use the torque too. No raw feed: the old estimate, with "~". Fuel use is unchanged.
