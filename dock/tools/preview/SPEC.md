# Car home: build spec

Living list of design decisions for the coding agent. Mirrors the "Build spec" board in the design (claude.ai). Exact screens: `src/*.dc.html` (copy icons and sizes from there). Updated 20 Dec 2026.

## 1. Device and rules
- KSW head unit in the BMW F11, **1920×720**, Android userdebug, root through the Dock app's own adb.
- Built into the **Dock app** (one app per device), not a new app. *Owner, 20 Dec 2026: while it's being built, Car home is its own app next to Dock (`dock/home/`, `com.docunest.dock.home`) so the old Dock stays working and fixable; both can switch to each other.*
- Controlled by **touch and the iDrive knob** (D-pad keys): every control focusable, blue focus ring.
- Glanceable while driving: targets ≥ 56 px, no typing. **No text smaller than 18 px**: small labels can't be read from the seat.

## 2. Home: two zones
- **Primary zone** on the left, **full height**. Default app Waze, but any app can go there.
- **Menu strip** on the driver side (left): a narrow vertical strip, scrollable, with big buttons. No Phone, no Caravan. Replaces the bottom bar. Buttons:
  - **Home**: the two-zone home screen described here.
  - **Bookmarks**: the **send-to-car destination explorer**. It lists every destination sent to the car to browse and pick from, the same view as in the Dock app.
  - **Explore**: shows the **POIs already indexed** by the Dock app, nearest first.
  - **Video**: shrinks the map (Second biggest) and **loads YouTube over the secondary zone**, covering the widget pages (status bar and slider stay). Other installed video apps can be started from there. Close returns to Home. **Must show the real YouTube website**, not a stripped-down player.
  - **What's here**: what is around the car right now, such as factories, museums, military sites and landmarks, each with a short, plain explanation. Made for a curious kid who just saw something cool out of the window and wants to know more. Big cards, nearest first, no typing.
  - **Apps**: every app installed on the unit, with a **list edit mode** to hide and reorder apps (there are too many). **Settings** is one of these apps, not a strip button: all of the app's settings live there and nowhere else. Apps opens **inside Home, over the secondary zone** (same layout, menu strip and map stay), never as a separate screen. Tapping a nav app puts it in the primary zone; YouTube opens Video.
- **Secondary zone** on the right: **swipeable pages of widgets** (like an iPhone home screen): one overview page plus separate pages (e.g. Radio, Caravan). The overview has the radio widget on top and, filling the rest, a **travel overview**: the whole journey on an **OpenStreetMap** map, the part already driven, the car's position, km driven, km left, speed and a **moving average speed over the last 15 minutes** (so a short stop doesn't drop it to zero). **POIs are hidden by default** (a toggle shows them). No app tabs or small buttons there.
- No full-width top bar. A clearly boxed **status bar** at the top of the secondary zone with only: **clock, weather, Wi-Fi, GPS, volume**. Nothing else (no Bluetooth, 4G, towing, OBD, Home Assistant).
- Wi-Fi and GPS icons show **real reception quality**, as already measured in the Dock app. Tapping either slides to its own page with reception and Debug, and **starts fixing automatically**.
- Every status-bar item opens its own page at the **end of the widget carousel**: clock → **sunrise/sunset graph** for where the car is, weather → rain radar, Wi-Fi, GPS, volume → **sound setup** (media and navigation voice levels, lower music while navigation speaks). Tapping the same item again goes back to the page you were on.
- **Destination weather** in the status bar, for the place the active navigation is heading to, over **arrival time to arrival + 3 h** by default. **No place name** (the map already shows it). Show **only an icon plus a number**, never words (their length can't be controlled): **critical warning** (storm, ice, etc.) → a warning icon plus the temperature range; rain likely → rain icon, **right next to it the highest chance in %**, then the **temperature range**; hot → sun plus the **highest** temperature; otherwise the **temperature range**. Tapping it slides to a **rain radar** page, with the route and destination marked.
- Default split: primary about **two thirds** of the width.

## 3. Priority slider
- Five stops: **Map only · Map first (default) · Even · Second first · Second biggest**.
- Use case: a passenger needs to find a restaurant, so slide right and Waze shrinks to a strip while the secondary app takes most of the screen.
- **Drag handle** on the map's right edge: drag sideways to set any map width (from a narrow strip up to map only). The slider dot nearest the dragged width lights up; tapping a dot snaps back to that stop.
- The slider sits under the widget pages. Map only: a small clock and the slider float over the primary app.
- Later: smarter automatic switching (to be designed).

## 4. Choosing apps
- App selection lives in **Apps**, not on Home. Home has no app picker and **no Swap button**.
- Opening **Google Maps or any other navigation app** from Apps **replaces Waze** (or whichever nav app is there) in the primary zone.
- **Exception: Explore mode.** There a navigation app does not replace the primary one: it must be possible to load **Google Maps side by side** with it.

## 5. Running real apps in zones
- First choice: **embedded** via the hidden ActivityView (ACTIVITY_EMBEDDING, hidden_api_policy=1, both set through root).
- Fallback: a **freeform window** launched with the zone's bounds.
- Last resort: full screen.
- Show which method worked in the Debug log.

## 6. Look
- Near-black ground #04060A, panels #111821→#0B1017, 20 px corners.
- Text #E6ECF3, secondary text #8D9AAB. Blue #2E8BFF for focus and active states, orange #FF8A3D for caravan, green #3DDC97 for OK.
- Fonts: Barlow, with Barlow Condensed for big numbers.

## 7. Other screens (from the prototype)
- **Caravan**: diesel heater target temperature with Off/Manual/Thermostat/Vent, leisure battery, floor heating (shore power only), level.
- **Launch & navigate**: choose the navigation app, one-tap destinations, places sent from the phone, app grid.

## 8. Open questions
- Radio: stations that send no song metadata: fall back to silence detection to split songs.
- Screens for Bookmarks, Explore, What's here, Video, Apps (with edit mode) and Settings are not designed yet.
- What's here: which data source to use for nearby places and their descriptions is still open.

## 9. Preview on the car
- No-login page: docunest.github.io/ANDROID-APPS/dock-preview/ (refreshes itself within seconds of a new build).
- Source: dock/tools/preview/ on main. This spec: dock/tools/preview/SPEC.md.

## 10. Radio (replaces Spotify)
- **Real internet radio** only: live streams of real stations, no mock or demo data. There is no FM tuner on the unit. Stations come from a free directory, no account needed.
- **Default start**: on first run, before anything is learned, start with **stations from Vilnius, Lithuania** (directory filtered by country LT and town Vilnius).
- Radio widget, kept compact: **one top line** with station name and what's playing; tapping it opens **browsing mode** in the full secondary area. Below, four big buttons: **play/pause · previous · next · recording**. No small station previews.
- **Taste**: the owner likes **pop, dance and rock**. The app should work out the best way to find and rank stations for these genres (directory tags, the 3-minute keep/skip signal, favourites), learn from what is kept or skipped, and suggest similar stations.
- **Track what plays (important)**: log every station played and, where the stream sends it, the **now-playing metadata** (ICY StreamTitle: artist and title), with time listened. Use it to show the song on screen, split recordings into songs, and **guess what the owner likes** (kept 3+ min, favourited, repeated) and dislikes (skipped early, blocked), by song, artist, genre and station.
- Player **simple mode**: only ◀ back, play/pause, ▶ forward. Back/forward jump between radio stations, so tapping keeps flicking through streams.
- Player **directory mode** has four sections: **Favourites** (a station marked as favourite stays there), **Lithuanian**, **Local** (stations near the car's GPS position, from the directory's country/town/coordinates) and **Global**. Own recordings are browsable too. A **block** button removes a station for good: it never reappears in any list, shuffle or suggestion. Must also allow blocking a whole kind, e.g. all Russian stations (by language/country).
- Two sizes: **mini view** in the secondary zone with only the simple-mode controls (back, play/pause, forward), or **full view** that takes the whole secondary zone for browsing the directory and picking stations.
- **Steering wheel buttons** must work: next/previous = next/previous station (or recording in Offline mode), plus play/pause. The wheel's station button already works with Spotify, so it reaches apps (media key / media session, or the MCU: see Dock's McuKeys.kt). If the signal isn't known yet, the app asks the owner to press the buttons and records what arrives (like Dock's iDrive test).

## 11. Offline radio library (dead zones)
- Everything played from internet radio is **recorded while it plays**. That costs no extra data.
- Rule: a song listened to for **3 minutes or more is kept**. Changed or skipped before 3 minutes → **dropped**, and counted as a "don't like this kind of song" signal.
- Extra background recording of favourite music stations **only on unmetered Wi-Fi** (Starlink, campsite), never on the phone hotspot.
- Setting: **maximum storage** for recordings, default **4 GB**. When full, the **most recent recordings win**: the oldest are removed first.
- Two radio modes: **Online** (live stations) and **Offline** (keeps cycling through different saved recordings). Signal lost → switches to Offline; signal back → returns to Online.
- Live radio plays a few minutes behind real time, so short tunnels and gaps don't interrupt.
- Music stations preferred; news, traffic and talk aren't kept (they go stale).
- Private use in the car only: recordings never leave the unit.

## 12. Icons and visual details
- **Copy icons from the prototype**, don't redraw them: exact SVG paths are in dock/tools/preview/src/Main.dc.html. All are 24×24 line icons, about 2 px stroke, round ends.
- **GPS**: a satellite (body with two side panels) with **three arcs** under it. Arcs light up green (#3DDC97) by fix quality: 1 = weak, 2 = fair, 3 = good; unlit arcs are faint grey. No fix: all arcs grey.
- **Wi-Fi**: the usual fan of **three arcs** over a dot. Arcs light up green by signal strength, the same way as GPS.
- Both sit in pill buttons in the status bar, 60 px tall, with a 20 px label. A weak signal turns the pill's border orange.
- **Menu strip** icons, 36 px: Home = house · Bookmarks = bookmark ribbon · Explore = compass · Video = camera · Apps = 2×2 grid · What's here = binoculars. Label under each icon at 18 px.
- **Points of interest** toggle on the map: a map pin in a round 56 px button. Off: grey. On: yellow pin, blue ring.
- Heater: flame. Play/pause, next, previous: filled triangles and bars. Favourite: star (yellow filled when on). Block: circle with a slash.
