# Hike (Žygis): the camper's Z1 as a kid's trail explorer

Offline map app for a walk (first trail: Cahorros de Monachil, 8.2 km). The owner asked for a second app on the Z1 for this
(2026-12-29); while it is on, the camper app is **paused** and gets the phone back with one button.

- **The screen is MapPal's `/hike` page** (`MapPal/public/hike`, see `MapPal/domains/hike/README.md`), carried in the APK
  (`tools/sync-web.sh`) and fed by native code through `window.HikeNative`.
- **Native** (`app/src/main/java/com/docunest/hike`): GPS track with the screen off and finds within 40 m (`TrackService`,
  `TrackFilter`), offline tiles (`Tiles`), photo/video (`CameraActivity`, originals in `Pictures/Zygis`, `Movies/Zygis`),
  sync on any internet (`Sync`), Google Maps' website when online (`Screens`).
- **Updates by itself** (`Updates.kt`) whenever it has internet: the page within ~5 min of a MapPal deploy (changed files only,
  no install); the app from release `hike-vN` (CI `hike.yml`, push to `main`), installed without a tap by the camper app,
  which is the Z1's device owner. *Daugiau → Siųsti tėvams ir atsinaujinti* does both now.

## On the Z1 (once, over adb)

```sh
adb install -g hike.apk && adb shell pm grant com.docunest.hike android.permission.ACCESS_BACKGROUND_LOCATION
adb push pack.db  /sdcard/Android/data/com.docunest.hike/files/     # tiles, ~190 MB, tools/tiles.py; not in git
adb push hike.env /sdcard/Android/data/com.docunest.hike/files/     # HIKE_URL, HIKE_TOKEN (agent tool issue_hike_link)
curl -X POST -d '' http://<z1-ip>:8080/api/pause                    # camper steps aside; refused while the diesel heater runs
```

Back to the camper: *Daugiau → Grąžinti kemperio ekraną* (or uninstall the hike app). **While paused there is no heating
control, alarm or dictaphone.**

## Another trail

`tools/` holds the makers: `trace_route.py` (AllTrails screenshot + OSM → route), `tiles.py` (IGN topo and aerial, heights),
`build_nature.py`, then `build_data.py` (vector map, contours, places). Hand-written cards: `pois_lt.py`.

## Test

`./gradlew testReleaseUnitTest`. Debug builds can walk the route by themselves:
`adb shell am broadcast -n com.docunest.hike/.FakeWalk`.

## Remote control

A Claude session can look at and fix this app from anywhere: MapPal's agent tool `hike_remote` (screenshot, tap, swipe, code in the
page, log, info, restart, sync). `Remote.kt` gets commands with the normal sync and answers to `/api/hike/remote`. Needs
internet and the hike to be on (in camper mode: `camper_status/update/logs`). A note appears on the screen when it starts. It
never opens the camera or the microphone.

**Screen** (`Screen.kt`): the app locks it after 60 s without a touch (needs one yes to "device admin", which can only lock; to uninstall
the app, switch that off first), and only the lock button lights it: no activity turns it on, and remote control can't either. That button opens the map directly, over
Android's lock screen.

## Battery

- **GPS** (`TrackFilter.pace`): a position every 10 s on the walk, every 2 s while the map is open or the position is lost.

- **Rest** (`RestFilter`, `TrackService`): the phone still for 2 min after a fix (or 15 min without one), or "Pauzė" on the
  page → GPS off, wake lock released. The motion sensor chip wakes it when he walks; an alarm looks every ~10 min as a
  backup. Opening the map ends an automatic rest, not a pause he asked for.
- **While paused for a hike the camper app** switches Bluetooth off and the screen timeout to 60 s, and puts both back on return.
- The page moves the map only after 3 m or 8°: redrawing is what costs.
