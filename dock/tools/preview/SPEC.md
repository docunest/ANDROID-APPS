# Car home: build spec

Living list of design decisions for the coding agent. Mirrors the "Build spec" board in the design (claude.ai). Updated 19 Dec 2026.

## 1. Device and rules
- KSW head unit in the BMW F11, **1920×720**, Android userdebug, root through the Dock app's own adb.
- Built into the **Dock app** (one app per device), not a new app.
- Controlled by **touch and the iDrive knob** (D-pad keys): every control focusable, blue focus ring.
- Glanceable while driving: targets ≥ 44 px, no typing.

## 2. Home: two zones
- **Primary zone** on the left, **full height**. Default app Waze, but any app can go there.
- **Secondary zone** on the right: shortcuts, widgets or a second app.
- No full-width top bar. **Clock, date, weather and status** (towing, OBD, Home Assistant, Bluetooth, 4G) sit at the top of the secondary zone.
- Default split: primary about **two thirds** of the width.

## 3. Priority slider
- Five stops: **Map only · Map first (default) · Even · Second first · Second biggest**.
- Use case: a passenger needs to find a restaurant, so slide right and Waze shrinks to a strip while the secondary app takes most of the screen.
- Map only: a small clock and the slider float over the primary app, top right.
- Later: smarter automatic switching (to be designed).

## 4. Choosing apps
- Tap **Primary** (top left) to choose the primary app from a grid of all apps.
- The secondary zone shows the **3 most recent apps** as quick buttons, plus **All apps**.
- Choosing an app that is already in the other zone swaps the two. A **Swap** button swaps them directly.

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
- **Bottom bar**: keep it or drop it? The iDrive has its own Nav, Media and Phone buttons.
- Radio: stations that send no song metadata: fall back to silence detection to split songs.
- Screens for Media, Phone, Vehicle and Settings are not designed yet.

## 9. Preview on the car
- No-login page: docunest.github.io/ANDROID-APPS/dock-preview/ (refreshes itself within seconds of a new build).
- Source: dock/tools/preview/ on main. This spec: dock/tools/preview/SPEC.md.

## 10. Radio (replaces Spotify)
- **Internet radio** only: there is no FM tuner on the unit. Stations come from a free directory, no account needed.
- Easy tuning: big ◀ ▶ buttons and a strip of 5 stations with the current one in the middle. The iDrive knob turns the strip.
- **Taste**: the owner likes **pop, dance and rock**. The app should work out the best way to find and rank stations for these genres (directory tags, the 3-minute keep/skip signal, favourites), learn from what is kept or skipped, and suggest similar stations.
- **Track what plays (important)**: log every station played and, where the stream sends it, the **now-playing metadata** (ICY StreamTitle: artist and title), with time listened. Use it to show the song on screen, split recordings into songs, and **guess what the owner likes** (kept 3+ min, favourited, repeated) and dislikes (skipped early, blocked), by song, artist, genre and station.
- Genre filters (in the prototype): Favourites (default), All, Chill, Rock, Local, News, Kids.
- Player **simple mode**: only ◀ back, play/pause, ▶ forward. Back/forward jump between radio stations, so tapping keeps flicking through streams.
- Player **directory mode** has four sections: **Favourites** (a station marked as favourite stays there), **Lithuanian**, **Local** (stations near the car's GPS position, from the directory's country/town/coordinates) and **Global**. Own recordings are browsable too. A **block** button removes a station for good: it never reappears in any list, shuffle or suggestion. Must also allow blocking a whole kind, e.g. all Russian stations (by language/country).
- Two sizes: **mini view** in the secondary zone with only the simple-mode controls (back, play/pause, forward), or **full view** that takes the whole secondary zone for browsing the directory and picking stations.
- **Steering wheel buttons** must work: next/previous = next/previous station (or recording in Offline mode), plus play/pause. The wheel's station button already works with Spotify, so it reaches apps (media key / media session, or the MCU: see Dock's McuKeys.kt). If the signal isn't known yet, the app asks the owner to press the buttons and records what arrives (like Dock's iDrive test).
- Now playing: station tile, name, stream info, big play/pause.

## 11. Offline radio library (dead zones)
- Everything played from internet radio is **recorded while it plays**. That costs no extra data.
- Rule: a song listened to for **3 minutes or more is kept**. Changed or skipped before 3 minutes → **dropped**, and counted as a "don't like this kind of song" signal.
- Extra background recording of favourite music stations **only on unmetered Wi-Fi** (Starlink, campsite), never on the phone hotspot.
- Setting: **maximum storage** for recordings, default **4 GB**. When full, the **most recent recordings win**: the oldest are removed first.
- Two radio modes: **Online** (live stations) and **Offline** (keeps cycling through different saved recordings). Signal lost → switches to Offline; signal back → returns to Online.
- Live radio plays a few minutes behind real time, so short tunnels and gaps don't interrupt.
- Music stations preferred; news, traffic and talk aren't kept (they go stale).
- Private use in the car only: recordings never leave the unit.
