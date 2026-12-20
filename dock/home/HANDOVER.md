# Car home (Dock v2) — handover, 2026-12-20

For the next session (cloud). Read this, then `README.md` here, `../tools/preview/SPEC.md` (design
decisions) and the repo's `CLAUDE.md` + `.claude/skills/docunest-hosting` (hard rules).

## Where things are

| What | Where | Released as |
|---|---|---|
| Car home (v2) | `dock/home/` (own Gradle build, `com.docunest.dock.home`) | `dock-home-v<N>` via `.github/workflows/dock-home.yml` (main only) |
| Dock (v1) | `dock/app/` (`com.docunest.dock`) | `dock-v<N>` via `dock.yml` (ignores `dock/home/**`) |
| MapPal backend | repo `docunest/MapPal` (`lib/dock/*`, `app/api/dock/*`) | push `main` → Vercel |

- Branch `dock-v2` = `main` (everything is fast-forwarded to main; main ships). Push with full refs:
  `git push origin refs/heads/dock-v2:refs/heads/main` — a **tag** `dock-v2` exists (old Dock build 2).
- Dock installs/updates Car home on the head unit (`HomeInstaller.kt`) from `dock-home-v*` releases.
- The two apps talk only through Dock's `HomeLink` provider (signature permission; see its KDoc for
  every method and the root allowlist, tested in `HomeLinkTest`).
- Owner's decision: two apps while v2 is built (memory: car-home-two-apps). Car home is now the
  **HOME screen** (Dock's `HomeScreen.kt` puts the old launcher back if Car home doesn't show up
  within 3 min of a start; Settings → Home screen switches back).

## Status (all published unless noted)

Phases 1–4 of the handover are built (see README "What's in it"), plus the owner's later lists:
destination from Waze (via Dock's Trip), weather map (Open-Meteo grid, zoom, rain/wind/clouds/radar,
wide layout), GPS doctor page, long-press Home = restart Waze to the last sent place, single-page
widgets, Bookmarks filters, Explore (map + G swap to Google Maps + one-button offline download),
What's here (photos, own map, live + pause), Video (YouTube / Filmai.in / Chrome / video apps, sent
links), YouTube links via MapPal (no geocoding), wheel keys → YouTube player, keyboard moved from Dock
into Car home, trip averages, wheel test page, offline OSM tile cache, radio taste sync
(`/api/dock/radio`, table `mappal_dock_radio`).

### Last commit of this session (published together with this file)

1. **TOP BUG (owner): "app does not support secondary displays", Waze thrown full screen.**
   Cause: the KSW unit lacks the "activities on secondary displays" system feature; Android 10 also
   needs `force_resizable_activities` (read only at boot). The emulator has the feature built in, so
   it never showed there. Fix in this commit:
   - Dock's installer and Car home set `force_resizable_activities=1` and `enable_freeform_support=1`.
   - `Embed` **probes** first with an invisible `ProbeActivity` on its own display; refused → a second
     probe for freeform windows; both refused → Waze is **not touched**, the zone shows a card
     ("works from the next start of the car", *Open Waze full screen*, *Restart head unit now* = tap
     twice → Dock `reboot`). If Android still throws an app full screen, Car home brings itself back.
   - Debug-only switches to simulate the car on the emulator:
     `adb shell settings put global carhome_debug_refuse 1` (and `carhome_debug_nofreeform 1`).
   - **Not verified on the car.** Likely outcome there: display probe refused even after a restart
     (Android 10 may not grant secondary displays via the dev setting), freeform probe OK after the
     restart → Waze as a freeform window. If freeform also fails after a restart, see "Options" below.
2. **OSM tiles showed "Access blocked"**: OSM blocks the WebView's browser-style User-Agent (HTTP 200
   with header `x-blocked`). `TileCache` now fetches with `DockCarHome/<ver>` UA, never stores
   `x-blocked` answers, wiped the old cache once, and the WebView cache is cleared once.
3. Radio resumes after Video closes (`videoDone`), taste sync (device "emulator" on emulators;
   a first sync with existing taste uploads), wheel test page, Car home as HOME, route restored after
   a cold start (`restoreRoute`, Dock's trip ≤ 6 h old).

## Update 2026-12-20 night (read first)

- **Waze code rolled back to Car home 2.23** (owner: "the original release was working"). Embed.kt is
  the 2.23 file. The health check only wakes Dock and logs memory: no map-area retries, no page
  reloads, never starts or moves Waze.
- **Freeform windows OFF for good.** `enable_freeform_support` is set to 0 by Car home's
  checkWindowing and Dock's installer, and never set to 1. A maximised freeform Waze stayed above
  the home screen: Home "did nothing" until Waze was killed. It takes effect after the unit's next
  start. Side effect: apps "beside" the map (Video's Chrome and apps, Explore's Google Maps) open
  full screen.
- **Floating button in v2** (`FloatButton.kt`). Shown only when Car home isn't in front and Waze is
  (usage events; GET_USAGE_STATS granted through Dock's root allowlist). Tap: the last 6 sent places
  (Waze link with coordinates, `opened`) and Car home.
- **Dock updater:** no root yet → retry at the next check, not 30 min later.

## Update 2026-12-20 evening: v2 by default, v1 only on request (owner's decision)

Car home (v2) is the only UI. Dock (v1) runs as its **backend only** whenever Car home is installed
(`DockMode` in Dock: root, inbox sync, debug log, remote debugging, updates, GPS/Wi-Fi doctors, trip
from Waze, police and average-speed alerts). v1's own screens (floating button, place cards, new-place
notifications, mini-map) come up only when the owner opens v1: Car home rail **Dock v1** (Waze full
screen with v1's tools), Dock's icon, "Show button" or the mini-map shortcut. They go away when Car
home comes back to the front (`HomeLink v1 off` in Car home's `onStart`).

Why: v1 and v2 fought over Waze. v1's card sent a name-only Waze link, and v1's link check
force-restarted Waze. Car home's health check then fell back to a freeform window (the owner's photo:
Waze with a title bar), and before that it restarted Waze by itself.

Now:
- New places sent to the car show as a **card in Car home**: Drive with Waze = Car home's link with
  coordinates (also the trip's destination via `HomeLink opened`), or Later (`seen`).
- Car home's health check **never starts or moves Waze**. A map-area failure that can pass (Dock or
  root not ready) is retried in place. Only Android refusing displays uses the window.

v1 features with no v2 equivalent yet (decide with the owner):
- **mini-map**: v2 has the travel map;
- **detours / nearby list from the button**: v2 has Explore and What's here;
- **hold 3 s on a Waze button = restart Waze, then send**: v2 has long-press Home;
- **police and average-speed zone flashes**: still Dock overlays, kept on as alerts.

Drives backup got HTTP 400 for 2026-12-20. Car home 2.34 logs MapPal's reason
(`DRIVES to MapPal … HTTP 400 …`): check it.

## Update 2026-12-20 afternoon (next session: read this first)

**Open incident: read [`INCIDENT-2026-12-20.md`](INCIDENT-2026-12-20.md) first.** It has the timeline,
what is and isn't understood, what was shipped, and step by step how to finish the fix once the car
talks again.

- **Waze in the map area works** (owner confirmed). The KSW unit embeds via `am display move-stack`.
- **Remote debugging** (Dock ≥ 118): queue a root shell command or `#screenshot` on MapPal
  `POST /api/dock/debug {cmd, wait}` with an agent token (issue one with the MapPal connector's
  `issue_agent_token`; the public dock token can't queue). Dock polls every 20 s (3 s right after a
  command), output back in the same answer. Commands not fetched within 10 min expire.
- **Incident 09:53**: unit froze on the weather page, Android restarted its system process (~10:12,
  not a real boot). Car home started before Dock had root → first embed failed permanently → Waze
  out of the zone, menus black. Fixed in Car home 2.25 / Dock 120–122: health check every 15 s
  (retry transient failures, put Waze back, wake Dock unless the owner stopped it, reload a frozen
  page, recreate on renderer death), memory logged every 10 min, early log lines buffered.
  **Cause of the freeze itself unknown**: check `HEALTH memory …` lines and the weather page.
- **Not verified in the car**: since 10:16 the unit sent nothing (even after a restart with hotspot
  on); the owner will hard-reboot later. No remote reboots until then (owner).
- Also shipped today: radio best stream ≤ 192 kbit/s, like + source mode (Starred/LT/Global, hold =
  menu with most played), map above radio, weather as a full map with floating buttons, no bottom
  dots bar, honest 15-min average, drive history (`Drives.kt`, MapPal `/api/dock/drives`, colours:
  light/dark/bright green + blue route; FindPenguins trips imported as `fp:<trip>`), radio pauses for
  Chrome/video apps and no longer restarts when paused mid-connect.

## Open bugs / next steps (in order)

1. **Verify the top bug fix in the car** (ask the owner before anything that needs button presses).
   Read Dock's debug log (MapPal `/api/dock/logs?tag=HOME` / Car home Settings → Log): lines
   `ZONE windows this start …`, `EMBED probe …`, `window probe …`.
2. **Radio doesn't pause when YouTube opens** (emulator test: media session stayed PLAYING with the
   YouTube browser open). `Bridge.videoOpen` calls `Radio.pause()`; check `pause()` →
   `pauseNow()` → `updateSession()`, and that the YouTube tile path really reaches `videoOpen`.
3. If neither embedding nor freeform works on the unit after a restart — **options to put Waze in the
   zone** (owner asked "other options to embed Waze?"; not answered in detail yet):
   - **Split screen** (Android's docked stack): works on this unit today without flags (Dock v1
     already does it: `RootSplit primary`). Waze = one half, Car home = the other; the divider can be
     moved as root (resize the docked stack). Constraint: Waze must be at a screen edge, so the menu
     strip would sit inside Car home's half (or Waze on the right, rail on the left of Car home).
   - **True embedding as a privileged app**: add the system feature
     (`/system/etc/permissions/android.software.activities_on_secondary_displays.xml`) and/or install
     Car home in `/system/priv-app` with `ACTIVITY_EMBEDDING`, via root remount on this userdebug
     build. Most capable, but touches the system partition: owner's yes first.
   - **Overlays**: Waze full screen behind; Car home's rail and secondary zone as overlay windows over
     Waze's edges (Waze's own buttons partly hidden; no app changes needed).
4. Touch on the embedded display uses `InputManager.createInputForwarder` (exists on Android 10,
   not on the Android 11 emulator, which falls back to root `input -d`). Unverified on the car.
5. Older-WebView compatibility (head unit WebView < Chrome 86): page avoids `?.`, `??`,
   `replaceChildren`, flex gap (fallback `fixGaps`). Keep it that way.

## How to test on the Mac

- `dock/tools/emulator.sh` (1920×720 Android 11). For Dock's root there:
  `adb root`, `adb shell setprop persist.adb.tcp.port 5555`, reboot, then `adb reverse tcp:5555 tcp:5555`.
- Build test APKs with `-PbuildNumber=9999` or Dock's updater replaces them with the release.
- First `am start` after reinstalling Car home sometimes needs a second `am start`.
- JDK: `JAVA_HOME=~/.local/jdk-17.0.21+9/Contents/Home`. Tests: `./gradlew testDebugUnitTest` in
  `dock/` and `dock/home/`; MapPal: `npm test` (101 old type errors in stale `.next/types` are known).
- Don't send test links to the real inbox (they land in the owner's car); the emulator syncs radio
  taste as device "emulator", never "car".

## Not mine, left uncommitted

`dock/tools/emulator.sh` had an uncommitted change before this session (installs a Waze-signed APK
from ~/Downloads into the emulator). Left as it was on the Mac; commit it if the owner wants it.
