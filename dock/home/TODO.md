# Car home: open points (handover)

From the owner's test drive with 2.71, 2026-12-22. Released in Car home 2.72 / Dock 1.141, tested on the emulator; **still to prove on the car**:

- [ ] Waze: root is asked for every 2 s after the start (it took 32 s; `ROOT adb: key … connected …` in Dock's log says where the time goes), a "starting" card instead of a black area
- [ ] Black flashes: Car home isn't started twice any more and the DVR-off command is sent once. The cause isn't proven
- [ ] Waze's "Go now" is pressed after a destination is sent (`GoButton`, `Embed.startDrive`); its own "Driving to …?" guesses are left alone
- [ ] Explore: Chinese shops and snacks (needs the places file of 2026-12-22 or later on the unit), searching the area on screen
- [ ] Bookmarks: new links by themselves, Refresh, pull down
- [ ] Trip map, average speed chooser, map styles, weather with temperatures

Not done:

- [ ] "Using offline maps" in Waze: Android had working internet all along; Waze's own connection drops (hotspot, 6 % loss). Nothing to switch off from outside
- [ ] DVR back: the KSW launcher showed for 3 s; with Car home as the launcher it should be gone. Check
- [ ] Never tested on the car: freezing apps, running timer/alarm, caravan mode, Updates page, Bluetooth kick, Wi-Fi switching/reset, AirPlay with a real iPhone

## Found on the car, 2026-12-22 (second drive)

- Wi-Fi took ~5 min to come back after a restart. `/system/bin/wifi-keeper.sh` (a helper from 2026-10) switched
  Wi-Fi off and on every 60 s while offline, against Dock's Wi-Fi doctor. The hotspot also wasn't visible in those
  minutes, so it may not be the whole cause. Owner: "remove keeper, all fixing must be in car home". Dock 1.143
  (`Upkeep.kt`) took over its clock restore and FindPenguins restart; its GPS log (`/sdcard/gpslog.csv`) ends.
  Remove the script and its lines in `/system/etc/init/wifi-keeper.rc` only once 1.143 is on the car
  (backup in `/data/local/tmp/keeper-backup/`).
- Dock 1.142 starts with the split-screen service (`PowerOn` "early"). Proven on the car: Car home 21 s after
  power-on (34 s before), Waze in its area after ~29 s (38 s before).
- Waze's destination after a start was sent before there was internet and got lost. Car home 2.73 (`Restore.kt`)
  waits for internet, GPS and the right date, and drops it within 1 km of the place. Proven on the emulator only.
- Backup navigation took over by itself in a real drive without internet and offered Waze again afterwards.

## Asked for by the owner, not built yet

- **Starlink switch belongs in Car home** (voice, 2026-12-22: "move switch to Starlink car app if it's not in car app").
  Checked 2026-12-23: by hand it's there already (Wi-Fi page: tap Starlink in the list of networks in range, `wifi.js` "join").
  Not there: the question "switch to Starlink / back to the iPhone?", which is still a card Dock draws over the screen
  (`WifiAsk`, `WifiPrefer`). Move that card into Car home; Dock keeps only the work behind it (root).
