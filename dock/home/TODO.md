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
