# FI

Android player for the owner's films and series on filmai.in: phones, tablets and TV boxes (touch or remote, Android 8+).
The Android side of Kino (MapPal `domains/kino`; provider facts in its `docs/ANDROID-PLAYER.md`).

- **filmai.in is asked only from the device** (`data/Filmai.kt`): sign-in, original-title search, versions, links, video.
  filmai.in blocks our server's address, so never move these calls to the backend. The login is encrypted with the device's
  Keystore key and is sent to nobody else, over https only.
- **Kino keeps bookmarks, tags, history, preferences and the film index** (`data/Library.kt`). Give the device its own link
  (`issue_kino_link` on the MapPal connector) and open it there, or share it to FI. Without it everything stays on the device.
  Changes made offline wait and are sent with their own time.
- **Add-on address:** needed to choose language and quality. Typed on the sign-in screen, or opened from filmai.in/apps
  (`stremio://…`). Without it only the version chosen on the website plays.
- **Same rules as Kino:** `domain/Logic.kt`, tested with the same cases.
- **Downloads** (`data/Downloads.kt`, `DownloadService.kt`): one file at a time, continues after a break, a new link each time.
  A refusal (401, 402, 403, 429) stops the queue: it is nearly always the daily limit. Files are the app's own; uninstalling deletes them.
- **Opening a file counts** toward the daily limit. Nothing opens before Play or Download, and a refusal is never retried by itself.
- FI doesn't pretend to be another player. filmai.in answered 403 to the name `Reelbox` once: if Android's default name is
  refused too, ask filmai.in which players they allow.

Build: `./gradlew testDebugUnitTest assembleRelease -PbuildNumber=<N>` (JDK 17). `-PkinoUrl=` points it at a test server.
Pushing `main` publishes `fi-v<N>`; the app offers the update in Settings, where its version is shown.
