# Car home (Dock v2)

The new two-zone home screen for the KSW head unit (1920×720), built from
`../tools/preview/SPEC.md` and `../tools/preview/src/Main.dc.html`. **Needs no other app** (owner, 2026-12-23: "this should
replace Dock"). Package `com.docunest.dock.home`, version `2.<build>`, releases `dock-home-v<N>`
(`.github/workflows/dock-home.yml`), installed by itself (`core/OwnApps.kt`, the pop-up is `core/UpdateAsk.kt`).

## Two processes

- **The screen** (default process): everything in this folder except `core/`.
- **The background part** (`core/`, process `:core`, `CoreService`): root (the unit's own adb), Wi-Fi / GPS / Bluetooth doctors,
  power-on, updates, the screen host for Waze, trip and route, places from the phones, offline places, police alert and
  average speed, tasks and frozen apps, car commands, logs and remote debugging, iDrive test. Moved from Dock's code as it was.
  Its files are in `files/core/`, its settings are `core_*.xml`. Settings page: Car home settings → Background part.
- They talk only through `core/CoreLink.kt` (a provider, signature permission); the screen's side is `DockLink.kt`. Root only for
  what `CoreLink.ROOT_ALLOWED` and `CarApi` list.

**The old Dock is the backup.** `core/Core.kt` takes over once: Dock's adb key (no new "Allow USB debugging?"), its settings and
files; then Dock's `Standby.kt` keeps it still, asking every 5 s whether the background part answers. Silent for 3 minutes (a
broken update): Dock works again, its updater can repair Car home, and it steps back once Car home answers. Until the takeover,
`DockLink` uses Dock. All of this runs on an Android 10 emulator: `../tools/handover-test.sh`, `dock-handover.yml`.
Not moved, on purpose: Dock's floating button, mini-map, split screen. Can't be avoided: the unit's own service `com.wits.pms`
(source, DVR, car data, iDrive log) and the log of its Bluetooth app. **Restart** (`../restart/`) stays its own app, without Dock.
To remove Dock for good: uninstall it; nothing else to do.

## What's in it (phases)

1. **Home shell** (`assets/home/`): menu strip, primary zone, boxed status bar (clock, weather here
   for the next 3 h from Open-Meteo, Wi-Fi + GPS from Dock, volume), swipeable pages (overview with
   radio + trip map, radio directory, caravan placeholder, sunrise/sunset, rain radar, Wi-Fi, GPS,
   sound), priority slider + drag handle. iDrive/D-pad focus ring. Fonts bundled (Barlow, OFL).
2. **Primary app embedded** (`Embed.kt`, `ScreenHost.kt`): a virtual display drawn in the zone; Dock (root) moves the
   app's running task onto it (route kept). The display belongs to a process of Android's system user, `docunest_screen`,
   started by Dock (`screenHost`); raise `ScreenHost.VERSION` when that file changes. It must: on a display owned by an app, Android 10 refuses every screen Waze opens by
   itself ("does not support launch on secondary displays") and throws it full screen. It also outlives a restart of Car
   home, and passes touches on. After each new size two more changes of 2 px, or Waze keeps painting its map at the old one.
   Needs SELinux permissive (the car is; on the emulator `adb shell setenforce 0`). Fallbacks, tried again after some
   minutes: freeform window (what each start spent its time on: the small ⓘ on "Waze is starting…", `StartSteps.kt`, also in Settings and the log) (`Zone.kt`), then full screen. The method used is in Settings and the log.
3. **Radio** (`radio/`): real stations from radio-browser.info (first run: Vilnius), Favourites /
   Lithuanian / Local / Global / Saved, block a station or a whole language/country, taste learned
   from 3-min keeps and early skips, ICY song titles, recording with the 3-minute rule, 4 GB cap
   (oldest out), Offline mode in dead zones, background recording of favourites only on unmetered
   non-iPhone Wi-Fi, media session for the steering wheel (keys seen are listed in Settings).
   HLS stations (`Hls.kt`): plain AAC/MP3 pieces only; LRT Opus/Klasika/Radijas are listed as video and play from LRT's own
   audio list instead (320 kbit/s, about 145 MB an hour; LRT has nothing smaller). A station that can't play says so and stops.
   When it starts to sound it tells the unit "source = music" (MUSIC_COMMAND), else the car may stay silent.
   Live MP3/AAC plays through our own `LivePlayer` (1.5 s of sound is enough to start; Android's player took 3–8 s, longer for AAC).
   After next/previous the station after it gets ready too, until a minute after the last tap. Level: −8 dB by default (Settings),
   lower still while Waze speaks (audio focus).
   "Car modes (test)" on the Sound page (`CarTest.kt`, `car.js`): the unit's sources, buttons, sound settings and live readings.
   Equalizer (`Sound.kt`, Sound page): one preset for music and one for movies; the radio is music, every other media sound a movie
   (Spotify and the like too). Per audio session, so Waze's voice isn't changed.
   The dot: grey off, yellow on its way (with the reason), red can't play, dancing bars only while the player really moves on.
   The list has the main view's own player bar under it (`#radioMini` moves between the pages), and bar and row always say why it's silent:
   paused, connecting, no internet, the station doesn't answer, a dead link (HTTP 4xx three times: it stops), no sound yet, volume at 0 (`RadioStatus`).
4. **Bookmarks** (Dock's places), **Explore** (what's ahead and open: see below),
   **Video** (map shrinks, real m.youtube.com, other video apps beside), **What's here** (Wikipedia
   around the car, one sentence each), **Apps** with edit mode (hide/reorder) and **Car home
   settings** as one of the apps.

## Check it's alive

- Version: Apps → Car home settings → Version (`2.<build>`); `adb shell dumpsys package com.docunest.dock.home | grep versionName`.
- Log: Car home settings shows the last lines; all of them are also in the debug log (tag HOME).
- Tests: `JAVA_HOME=~/.local/jdk-17.0.21+9/Contents/Home ./gradlew testDebugUnitTest` in `dock/home/`.

## Try it on the Mac

`dock/tools/emulator.sh` starts the 1920×720 emulator. For Dock's root there: `adb root`,
`adb shell setprop persist.adb.tcp.port 5555`, reboot, then `adb reverse tcp:5555 tcp:5555`
(the emulator's adbd only listens on the host side). Install test builds with a high build number
(`-PbuildNumber=9999`), or Dock's updater replaces its test build with the latest release.

## More (owner's bug list, 2026-12-20)

- Widget pages: only the current one is drawn (short slide/fade in; swipe or the dots/pills).
- Clock page, under the sun: high and low tide today at the sea beach nearest to the destination (without one: to the car),
  hidden when none is within 50 km (`Tide.kt`). Beaches: `assets/beaches.tsv`, © OpenStreetMap contributors (ODbL), Spain and
  Portugal without the Atlantic islands. Levels: Open-Meteo marine, +30 min (checked against Spain's official tables, 2026-12:
  3-4 min off in the middle; up to about 50 min in river mouths). Not for navigation.
- Destination: the trip map shows the route, km left and ETA; the sunrise page marks arrival; the
  weather pill is for the destination from arrival to arrival + 3 h.
- Weather page: a real forecast map (Open-Meteo), hour by hour for 7 days, here or at the
  destination. Layers: Rain (mm/h), Wind (km/h, arrows blow that way), Clouds (with temperatures),
  Radar (RainViewer, live). The grid follows the visible map (up to 24×16 points, one day at a time,
  ~150 KB) and is drawn as smooth shading; + / − zoom fetches it again. 7 day cards (rain %, wind).
- GPS page: Dock's GPS doctor (sky plot, per-system table, why, Fix/Stop, log), and the parked
  (emulated) position with "Use the real GPS now".
- Long press Home: restarts the primary app inside the zone and sends it to the last place sent to
  the car; Home blinks with a seconds counter meanwhile.
- Bookmarks filter by kind (campsites, grocery, …); Explore offers one "Download now" when offline
  places are missing.

- **Explore** (`explore.js`, rules in `ExploreRule.kt` and `Hours.kt`, both unit-tested): four tabs.
  Pit stops (default), Snack and Shopping show about 30 min ahead at the current pace (city 12 km, country road
  32 km, motorway 52 km; twice as far, up to two times, while nothing usable is found), along the route or in the
  driving direction. Usable = open **on arrival** (closing within 15 min counts as closed), in that country's time;
  public holidays the hours don't mention are "unknown", never "open". Hours unknown, the other side of the motorway
  (OSM `road` bearing in the packs) and closed places are folded below. Small shops only when nothing bigger is
  usable. The Explore tab: 50 km around the destination or the car, checked places by score.
  Places = Dock's offline packs (HomeLink `explore`) + what assistants checked (`Explore.kt` ↔ MapPal
  `/api/dock/explore`, kept in `files/explore.json`; ✓ in the list). To refill: skill `explore-index`, "index now" or
  "index this area". Chains show their logo (`brands.js` + `brands/`, made by
  `dock/tools/brand-icons/fetch.py` from `brands.txt`: add a line there for a new chain) and go on the map first.
  While Explore is open its tabs replace the weather and the pills in the top bar. A tapped place becomes a bar over
  the map with today's hours (tap it for the week); with Waze small, Google Maps opens beside the map
  (loaded only for a chosen place, to save data; it asks its cookie question once).
- Keyboard: Dock's side-panel keyboard moved here (`keyboard/`, owner: "only in v2"). Car home
  switches to it once by itself (through Dock's root) and gives it the car's controller log for the
  iDrive; Car home settings → Keyboard switches back. Dock no longer has a keyboard.
- **Offline maps** (`OfflineMaps.kt`, `OfflineTiles.kt`, rules in `OfflineRule`, tested): OpenStreetMap files per
  region from mapsforge.org (`assets/offline-maps.json`, listed by `dock/tools/offline-maps/regions.py`), drawn on the
  unit with mapsforge (LGPL-3.0) whenever there's no internet and no stored tile, for every map in Car home. On
  Starlink they come by themselves (here, the way ahead, the destination, then all of Spain and Portugal, 1.6 GB);
  on any other network a card asks first and names the size ("Wait for Starlink" holds for a day). Downloads resume.
  Settings → Offline maps shows what's there.
- **Backup navigation** (`Nav.kt`, `Road.kt`, `Guide.kt`, `nav.js`): when a place is chosen and there's no internet, a
  card asks whether to navigate without Waze. Routes are worked out on the unit with BRouter 1.7.11 (MIT,
  `app/libs/`, unmodified) and drawn over Waze's area with turns, voice (if the unit has a speech engine) and a new
  way after leaving the route. Once the internet has worked for 20 s a second card offers Waze again. Never switches
  by itself. No traffic, no street names. Road data (`files/road/*.rd5`, 5° squares from brouter.de, about 415 MB for
  Spain and Portugal) downloads with the offline maps, by the same rules, and first. Rules in `Guide`, `Course` and
  `BackupOffer` are pure and tested (`GuideTest.kt`). R8: `KinematicModel` must be kept, the profile names it.
- **Long press on Home** (`HomeMenu` in `nav.js`): send the last link to Waze again (`LastLink`, no restart), restart Waze, change to the OSM (backup) navigation on demand and
  back, caravan mode, size and weight of car + caravan. While the OSM navigation runs, a new place goes to it.
- **Caravan mode** (`Risk.kt`, optional, off by default): risky stretches of the OSM navigation's route are always
  shown, orange (careful) and red (better not): hairpins, 10 %+ hills, one lane for both ways, bad or unpaved roads,
  and mapped height/width/weight/length limits under the car and caravan's own. Off = the route stays as it is. On =
  bigger roads preferred (`caravan` in `car-fast.brf`) and the route worked out again around red spots, if that isn't
  much longer. Limits: `assets/road/limits.txt`, Spain + Portugal, made by `dock/tools/road-limits/build.py`. Under
  1 % of roads have one mapped, so **nothing shown doesn't mean safe**. Waze's own route can't be checked.
- **Drawing costs** (2026-12-22): map tiles are recoloured once in `TilePaint.kt` (their colour table), not by CSS filters;
  the once-a-second state writes only what differs (`setT`/`setA`/`setS` in `home.js`: use them in `onHost` code);
  `drawTiles` keeps loaded pictures. Emulator, standing still: page layouts 2 → 0.3 a second, graphics time −57 %.
- **Updates and restart** (Apps; `updates.js`, `core/OwnApps.kt`/`HomeScreen.kt`): our apps with versions, install now, restart
  Car home or the unit, choose the HOME screen. Car home's HOME entry (alias `.Launcher`) is off until chosen; Android closes
  Car home when it's switched, Dock opens it again. Not up within 3 min of a start → the launcher before goes back.
- **Car** (Apps; `carapp.js`, `core/CarFeed.kt`): warm-up, turbo cool-down, charts, driving score, refuels, fuel test, GPS backup, what keeps
  the car awake. What's measured and what's estimated: `../docs/CAR-APP.md`.
- **Frozen apps** (❄ in the task manager; `core/Freezer.kt`): switched off in Android, still in Apps; opening one switches it
  on, it freezes again when unused and at the next start. `Frozen.wake` before every start of another app.
- **Waze closed or crashed**: noticed within ~20 s (`Embed.check`; thrown to the main screen: put back at once) and started again, at most 4 times in 10 min.
- **Google Maps' website**: one browser for all pages, hidden instead of closed (`gmap` bridge). No page changes the split any more.
- **Load and task manager** (`Load.kt`, `load.js`; `core/Tasks.kt`): CPU and memory beside the clock, every 4 s;
  orange when the CPU stays at 85 % or more for four readings, or less than a tenth of the memory is free. A tap
  lists the running apps (CPU share, own memory) with Stop (two taps), "Free up" (`am kill-all`: only cached
  background apps) and Restart for the app in the map area. Dock decides what may be stopped: never system apps,
  Dock or Car home.
- **Last 5 km** (for the kid): the button on the trip map, or by itself from 5 km before the destination. The map is
  framed once and stands still; the car glides over it and leaves a green trail. ✕ ends it for this destination.
  Dock sends the route's last 6 km with every point (`trip` → `end`), MapPal keeps them to 3 m.
- Trip map: Driven, Left, trip and 15-min average (tap: driving only, wheels turning, or everything; `Trip.averages`); no current speed (the car shows it).

- What's here: Wikipedia places with photos plus the "cool stuff" from Dock's offline index
  (factories, power plants, quarries, dams…), numbered on our own map (so none is hidden) above the
  list; G swaps the map for Google Maps. Shows ~1 km around the car, the list only what's on the map; pinch out for more. Live: follows the car, new places every ~400 m. Pause (or
  picking a place) freezes list and map while you explore.
- Weather page lays itself out: in a wide secondary zone the day cards go to a passenger-side column.

- The travel map shows the bookmarks (`marks.js`): a tap drives there with Waze; with a route on it asks first; several close together zoom in.
- Sent links that aren't places (MapPal stores YouTube links without geocoding them): YouTube
  videos and playlists show in Radio → Videos and in Video → "Sent to the car"; they play in the
  YouTube browser, the radio pauses, and the steering wheel's play/pause, previous and next go to
  the YouTube player (Car home's own media session). Any other web link opens in Chrome beside the
  map. A playing video or film has the whole secondary area (`videoFull` in `panels.js`); a tap shows our own controls for 4 s (`yt.html`: a
  bar to drag, −10/+30 s, ☰ with Save, From the start, back and Close). Where it stopped is kept (`VideoPos.kt`): Resume / From the start in My videos.
  Every YouTube video plays in our own page (`assets/home/yt.html`, YouTube's embedded player over the whole area,
  `VideoWeb.kt`), also one tapped on YouTube's site, which itself never plays; only a video whose owner forbids embedding
  plays on YouTube's page. YouTube's site is shown tidied (`assets/home/ytclean.js`: no logo, menus, ads, Shorts); "Full site" shows it whole, for logging in. Music shows only 2:30 to 6:00, Podcasts only 20 minutes and up from known channels (`ytfilter.js`, `channels.json`, `ChannelCheck.kt`; the list is made in `dock/tools/channels`). "☆ Save" puts it in the list of links sent to the car (`ytMark` in CoreLink). Video: YouTube, FI (films, `fi/README.md` in the Kotlin code), Chrome, video apps; "◀ My videos" goes back to the list.

- Wi-Fi page (2026-12-22): the saved networks in range (tap = go there and stay for this session), + = Android's
  Wi-Fi settings, signal / ping / loss, data used today and this month (Android's counters, all Wi-Fi), and Dock's
  Wi-Fi doctor: what it's doing or waiting for with a countdown, and Auto fix / Kick Bluetooth (off 5 s) / Reset
  Wi-Fi, which skip the wait. A kick by hand restarts the automatic wait. `core/WifiPage.kt`, `wifi` / `wifiDo`.
- Clock page (2026-12-22): Timer and Alarm. The app rings over anything (card with +5 min / Stop, own chime on the
  music channel, radio ducked, silent after 2 min). Kept per boot only: a restart of the unit forgets them.

- Weather page (2026-12-22): the map fills the page, 120 km across (near enough for temperatures) with the route; a tap on Here / Destination goes
  there (50 km), again = back. The next 5 h play in a loop; hold play and slide without lifting = pick a time
  (days above, hours below). 24 ticks under the bar = 24 h from now, bright up to the hour shown (+ "in 3 h"); drag
  the white one to any hour, held at the end the hours move on (14 days). Ticks not loaded yet are hollow and pulse.
  One request = ~90 points over 1.25x the view, 3 days (14 once a later hour is looked at); small moves don't ask again.
- Its chart (`WeatherText.kt`, "3 days" button, open by default): temperature, rain, wind for 12 h, 3 days (six-hour
  parts), 7 and 14 days, fixed height; for the destination, else the car, or whichever marker is tapped; hold the map to
  drop a pin, drag it, x removes it. Tap a column = that hour on the map. Orange = daylight, blue = night: hour by hour
  in 12 h / 3 days; in 7 / 14 days two lines each (day: warmest and 1 h before sunset; the night after: warmest and
  coldest). Dotted = the average of all shown. Answers are kept on disk: 1 h, the source comparison 3 h (`Weather.kept`).
- Sources: Open-Meteo's "best match" (global ICON, GFS, ECMWF + regional models). Compared with ECMWF, ICON,
  Meteo-France, GFS and UK Met Office: band on the chart, triangle where they differ (rain 3+ mm and 3x, 5+ degrees,
  wind 20+ km/h); the source button shows one of them. MET Norway steps in for the chart and the weather pill at
  Open-Meteo's free limit (429; per address, shared behind iPhone/Starlink): after one, nothing asks until the wait is over.
- Tap on the handle by the clock: Waze 400 (smallest that still shows turn, distance, street and "and then") or 1200. Dragging goes in steps of 80 (about 1 cm).
- Heights (`HeightWatch.kt`): forecast and height for points on the route ahead (150 km), or 7 and 15 km around.
  300 m or more of difference with worse weather there = amber on the weather pill, the maps and the weather page;
  the same weather = only told on the maps. Close up in hills the map shows temperature + height per spot.
- Bookmarks (`BookmarkList.kt`): the campsite used last (navigated to, or parked in), a second only if sent in the
  last 24 h, other places within 200 km or 7 days, "More" = all with a search. Tap = drive; hold = its map over
  Waze (the page becomes the upper view, Waze runs on), slide to other rows, slide onto the map to keep it open:
  Drive, Google Maps, It's a campsite (stored in MapPal as the owner's own). With room beside the list (Waze small):
  a map of all its places and the car; a tap on a point finds its row.
- No divider between Waze and the rest: the ⇔ handle by the clock sizes them (far right = map only).

## Phone calls (owner, 2026-12-23)
A call is a slim card at the top (`core/Calls`), a pill after 10 s of talking; the unit's own full-screen page is switched off
(`core/CallScreen`, undone by Dock if it takes over; by hand: `pm enable com.wits.ksw.bt/.Bt6CallActivity`). "Bluetooth off 3 / 5 min"
(`core/BtPause`, also on the Wi-Fi page) drops the phone, keeps it off, then connects it again. Only the number is shown, not the contact's name.

## Known gaps

- Navigation voice level and music ducking: once the unit's voice channel is known.
- Caravan page: not linked to the camper yet.
- Stations without song titles are split every 15 min (silence detection: open question in SPEC §8).
