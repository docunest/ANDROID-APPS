# Car signals and commands (KSW head unit, BMW F-series, NBT)

What our apps can read from the car and make it do, for building automations. Audited 2026-12-22 from
the decompiled KSW service (`com.wits.pms`, CenterService.apk, OS v4.2.9, controller firmware
`415187dLZH-NBT-GTH-200617-B18`), earlier recordings and read-only checks on the car.

**How it works:** car CAN bus → KSW controller board (MCU) → serial `/dev/ttyMSM1` → KSW service
`wits_pms` → our apps. We get what the controller chooses to pass on, not the whole bus (see §6).

**How sure:** ✅ seen with real values on this car · 🟡 decoded in KSW's code, not yet seen changing on
this car · ❌ not available.

The Car app built on this: [CAR-APP.md](CAR-APP.md).

## 1. Quick reference

| I want to know | Use | Sure |
|---|---|---|
| Accessory power / ignition on | status `acc` = 1 (see the caution in §3) | ✅ reads 1; 🟡 what 0 means in practice |
| Engine running | `carData.engineTurnS` > 0 | ✅ 777 at idle |
| Speed | `carData.speed`, km/h | ✅ live while driving (2026-12-27); always in steps of 3 km/h (all 433 samples, 0–57), matches GPS speed to 1.3 km/h without delay. Average consumption stays 0 |
| Gear | `carData.carGear`: 0 P, 2 N, 4 D, 6 R | ❌ says 0 (P) while driving too (2026-12-27): don't use |
| Handbrake | `carData.handbrake` | ✅ but with it off it flickers on for 0.1 s every 5 s: wait until it has held for 1 s |
| Doors, boot, bonnet | `carData.carDoor`, bit mask (§2) | ✅ doors and boot · 🟡 bonnet |
| Lights on | status `ill` = 1 | 🟡 |
| Indicators, hazards | `carData.signalLeft / signalRight / signalDouble` ≠ 0 | 🟡 |
| Driver's seat belt | `carData.safetyBelt` (which way round is unknown) | 🟡 |
| Outside temperature | `carData.airTemperature`, °C, 0.1 steps | ✅ 20.5 |
| Range left | `carData.mileage`, km (**not** the odometer) | ✅ 355 |
| Fuel in tank | `carData.oilSum`, probably litres | ✅ 27 |
| Average consumption, average speed | `carData.oilWear`, `carData.averSpeed` | 🟡 |
| Reversing | status `ccd` = 1, or gear = 6 | 🟡 |
| Climate state | `acData` (§2) | 🟡 all zero so far: this car may not send it |
| iDrive and steering-wheel buttons | frame `A1 17` (§4) | ✅ iDrive |
| Screen shows Android or BMW | status `systemMode`: 1 Android, 2 BMW | ✅ 1 |

## 2. Main source: `mcuJson`

```bash
adb shell service call wits_pms 9 s16 mcuJson
```

Returns JSON. The useful parts:

- `carData`: every field in §1 above, plus `distanceUnitType`, `oilUnitType`, `temperatureUnitType`.
- `carData.carDoor` is a sum of: 4 boot · 8 bonnet · 16 front left · 32 front right · 64 rear left ·
  128 rear right. Example: 48 = both front doors open.
- `acData`: `isOpen` (climate on), `AC_Switch`, `autoSwitch`, `sync`, `eco`, `frontMistSwitch`,
  `backMistSwitch`, `loop` (recirculation: 0, 1 or 2), `speed` (fan, 0.5 steps), `leftTmp` / `rightTmp`
  (°C, 0.5 steps), `mode` (air direction, bit mask: left 128 up, 64 front, 32 down, 16 auto; right 8, 4, 2, 1).
- `systemMode`, `mcuVerison`, and car radio/media, `eqData`, `bluetoothStatus` (only filled when the BMW's
  own system plays; empty so far).
- `benzData` is for Mercedes. Ignore it.

**Traps**
- With the car asleep everything is 0, and the speed/fuel block isn't sent at all. All zeros means "no
  data", not "standing still with an empty tank". Treat it as valid only when RPM, range or fuel > 0.
- `mcuJson` is refreshed only by frames `A1 10` (lights, gear, handbrake) and `A1 19` (speed). A door or
  climate change alone does **not** refresh it, so for instant door events use §4.

## 3. Named values

Read with `service call wits_pms <8 number | 7 yes/no | 9 text> s16 <name>`.

| Name | Type | Meaning | Now |
|---|---|---|---|
| `acc` | 8 | 0 off · 1 on · 2 normal | 1 ✅ |
| `ccd` | 8 | 0 normal · 1 reversing | 0 |
| `ill` | 8 | lights: 0 / 1 | 0 |
| `epb` | 8 | handbrake: 0 off, 8 on | 8 ✅ |
| `carGear` | 8 | as in §1 | 0 ✅ |
| `systemMode` | 8 | 1 Android · 2 BMW | 1 ✅ |
| `screenSwitch` | 8 | screen: 0 off · 1 on · 2 normal | 1 ✅ |
| `callStatus` | 8 | 4 dialling · 5 ringing · 6 talking · 7 hung up | 0 |
| `isConnected` | 7 | phone connected over Bluetooth | 1 ✅ |
| `isPlayingMusic` | 7 | Bluetooth music playing | 0 |
| `topApp` | 9 | app in front | ✅ |
| `mcu_volume_level`, `mcu_volume_mute` | 8, 7 | BMW volume | not sent so far |

**Ignition caution:** `acc` was 1 while the car was parked with the engine off, so it means "head unit has
power", not "driving". Suggested rules: *car on* = `acc` 1; *engine on* = RPM > 0; *driving* = speed ≥ 5 for
3 s, or gear D with speed > 0. When the car powers the unit down there is about 1 s of warning
(frame `10`, first byte not 1), so save state continuously instead of at shutdown.

### Getting changes pushed (Kotlin)

```kotlin
// AIDL order = transaction number. No special permission known to be needed; not yet tried from our apps.
// 1 sendCommand  2 sendStatus  3/4 (un)registerCmdListener  5/6 (un)registerObserver
// 7 getStatusBoolean  8 getStatusInt  9 getStatusString  10/11 getSettingsInt/String
// 12/13 setSettingsInt/String  14/15/16 addInt/Boolean/StringStatus  17/18 save/getJsonConfig
val sm = Class.forName("android.os.ServiceManager")
val b = sm.getMethod("getService", String::class.java).invoke(null, "wits_pms") as IBinder
val pms = IPowerManagerAppService.Stub.asInterface(b)
pms.registerObserver("mcuJson", object : IContentObserver.Stub() {
    override fun onChange() { val car = JSONObject(pms.getStatusString("mcuJson")).getJSONObject("carData") }
})
```

Names in the table above can be observed the same way. Poll about once a second as a fallback.
`registerCmdListener` also receives the full state after every frame, doors and climate included
(status type 5 = car, type 1 = system).

## 4. Raw frames (fastest, every change)

KSW logs each controller frame; Dock's `McuKeys.kt` already follows this log for the iDrive (needs
`READ_LOGS`, which Dock has): `KswMcuListener … cmdType:A1 - data:19-01-3B-…`

Bytes are hex; byte 0 is the frame's kind. Two-byte values are high byte first.

| Frame | Bytes |
|---|---|
| `A1 10` ✅ | b1: bit 0 lights, bit 3 handbrake · b2: bit 0 belt, bits 1–2 gear (0/2/4/6), bit 3 left, bit 4 right, bit 5 hazards |
| `A1 12` ✅ | b1: doors, mask from §2. `12-30-00` = both front doors, `12-34-00` = and the boot |
| `A1 17` ✅ | b1: button, b2: 1 pressed, 0 released (below) |
| `A1 18` 🟡 | car clock: b1–b6 date and time, b7 ≠ 0 = valid |
| `A1 19` ✅ | b1–2 range · 3–4 consumption ÷10 · 5–6 average speed ÷10 · 7–8 **speed** · 9–10 **RPM** · 11–12 fuel · 13–14 outside temp ÷10 (top bit = below zero) · 15 units |
| `A1 1A` 🟡 | b1: 1 Android, 2 BMW on screen |
| `A1 1C` 🟡 | climate: b1 bits 7 on, 6 A/C, 5 and 4 recirculation, 3 front demist, 1 rear demist, 0 sync · b2 air direction · b3/b4 left/right temp (15.5 + n×0.5; 0 and FF special) · b5 bit 5 eco, bit 4 auto, low 4 bits fan ×0.5 |
| `A1 1D` 🟡 | raw CAN frame, only while recording (§6) |
| `10` 🟡 | b0: 1 = power on, anything else = shutting down in 1 s |
| `11` ✅ | `01-01` reversing · `02-xx` camera state (`ccd`) · `04-01` screen on · `05-xx` `acc` · `07-01` shut down now |
| `1C` ✅ | heartbeat, about 1 per second; no signal in it |

Buttons in `A1 17`: 1 up · 2 down · 3 left · 4 right · 5 press · 6 turn right · 7 turn left · 8 MENU ·
9 CD · 0A RADIO · 0B TEL · 0C BACK · 0D OPTION · 0E MAP · 10 MODE · 11 phone · 12 eject · 14 voice ·
15 volume + · 16 volume − · 17 previous · 18 next · 19 play/pause · 1A mute · 1E answer · 1F hang up.
Seen on this car: 1–7 and 0C. Which others your car sends isn't tested.

## 5. Commands

```bash
adb shell "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":602}'"
```

| subCommand | Does | Sure |
|---|---|---|
| 602 / 601 | show Android / show the BMW screen | ✅ 602 · 🟡 601 |
| 609 | DVR camera view | ✅ |
| 610 | front camera (none fitted) | 🟡 |
| 112 / 113 | screen on / off | 🟡 |
| 100, 101, 102 | mute, volume up, volume down | 🟡 |
| 103–106, 121 | previous, next, play, pause, play/pause | 🟡 |
| 108, 109, 111, 114, 115 | navigation, voice, settings, home, back | 🟡 |
| 116 / 117 | answer / hang up | 🟡 |
| 604 with `jsonArg` = source number | switch audio source: 0 car, 1 music, 3 phone, 5 DVR, 6 AUX, 10 radio | ✅ 1 (2026-12-23) · 🟡 others |
| 612 with `jsonArg` = `"a,b"` | press a climate button (below) | 🟡 |

**Climate (612), untested here.** Each call is one button press, released by KSW after 0.2 s. `a`: 1 dual ·
2 rear demist · 4 front demist · 8 recirculation · 16 A/C · 32 climate on/off. `b`: 1 fan + · 2 fan − ·
4 air direction · 8 / 16 left temp + / − · 32 / 64 right temp + / − · 128 auto. These are toggles, so without
climate feedback (§1) an automation can't tell whether it switched something on or off. The code path exists,
but whether an NBT BMW obeys it is unknown.

**Sound (2026-12-23):** status `lastMode` (8) is the source last sent. After power-on it is 0 = car, and then Android
plays at full level but the car stays silent. 604 with `"1"` made it audible at once; Car home's radio sends it each time it
starts. Don't send 0, 5, 6, 8, 9, 11 or 12 while driving: KSW then counts the screen as the BMW's. 101/102/100 only move Android's own volume;
the BMW's volume can't be set, and `mcu_volume_level` would only report it. If a start stays silent even so: `CarAuxIndex1` / `CarAuxIndex2`
(place of AUX in the BMW's source list, 0 = no automatic switch to AUX; both read 0 here, only the older `CarAuxIndex` is 2) go to the
controller through settings call 12. Not tried.

Settings: `service call wits_pms 12 s16 <key> i32 <n>` (used for `Default_PowerBoot`, see the README).

**Never automate:** 201 shutdown · 202 controller reboot · 700 controller update · 124 flash logo ·
125 save and reboot · 200 load config · 300 clear memory · 699 raw controller message · OTA (command 9).
A wrong controller update can brick the unit.

**Test page:** Car home → Sound → "Car modes (test)" tries all of these in the car (Dock's `CarApi.kt` is the list of what may be sent;
the log tag CAR has every test, the owner's Worked/Nothing and every changed reading). After each power-on the source is "car" again.

## 6. Not available, and how to get more

❌ Not in this firmware: parking sensor distances and steering angle (KSW defines callbacks for them but
never calls them), odometer, tyre pressures, coolant or oil temperature, battery voltage, throttle, brake
pedal, wipers, windows, lock/unlock, rain and light sensors. We can't lock doors, move windows or start the
engine.

Two ways to go further:
1. **KSW's built-in CAN recorder**: setting `can_bus_switch` to 1 makes the controller send raw CAN frames (`A1 1D`), also written to
   `/sdcard/CANBus_Log_CAN*.txt`. Tried 2026-12-26, engine idling: it works, but plays back ~9x too slowly, goes on for minutes after 0, and
   everything else from the controller is late meanwhile. Only parked, never before a drive. Codes found: `CarCodes.kt`.
2. **OBD dongle:** gives engine data such as coolant temperature, but the unit's Bluetooth module can't carry
   its data, so it would need another device.

## 7. Automation ideas

| Trigger | Action | Ready? |
|---|---|---|
| Speed ≥ 5 for 3 s | driving mode: larger text, no video | after a drive test |
| Engine off, then driver's door opens | save the parking spot, stop the radio, end the trip | door ✅ |
| Handbrake on and P for 5 min | camp mode: dim screen, Wi-Fi checks less often | ✅ |
| Range < 80 km | show fuel stations ahead (Explore), on the route side | ✅ |
| Outside temp ≤ 3 °C | ice warning | ✅ reading, 🟡 below zero |
| Lights on | night theme | 🟡 |
| Boot or door open and speed > 0 | loud warning | 🟡 |
| Reverse | pause films and mute the radio | 🟡 |
| Long press on a spare button | favourite place, DVR, FI | needs a button test |

## 8. Still to verify in the car (about 5 minutes)

Engine on: lights, left, right, hazards, belt on and off, D, R, N, bonnet, every wheel button, climate
buttons, then a short drive to compare speed with GPS. Recording the frames meanwhile turns most 🟡 into ✅.
