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

- Wi-Fi took ~5 min to come back after a restart. `/system/bin/wifi-keeper.sh` (the owner's helper from
  2026-10, started by `wifi-keeper.rc`) runs `svc wifi disable/enable` every 60 s while offline: this is the
  "switched OFF, not by Dock, every ~65 s" of Dock's Wi-Fi log. Dock's doctor does this job now. Only the
  restart step should go: the same script restores the clock at power-on and watches FindPenguins.
  The hotspot also wasn't visible at all in those minutes and the phone had left Bluetooth, so the restarts are
  not proven to be the whole cause.
- Dock 1.142 starts with the split-screen service, ~10 s before BOOT_COMPLETED reaches it (`PowerOn` "early").
  Still to prove on the car: the log line "power-on (early)" and that the KSW launcher doesn't end up in front.
- Backup navigation took over by itself in a real drive without internet and offered Waze again afterwards.
