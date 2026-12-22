# FI: films inside Car home (Video → FI)

The owner's films and series on filmai.in. Part of Car home, **not an app of its own** (owner, 2026-12-22).
The car's side of Kino (MapPal `domains/kino`; provider facts in its `docs/ANDROID-PLAYER.md`).

- **filmai.in is asked only from the car** (`data/Filmai.kt`): sign-in, original-title search, versions, links, video.
  filmai.in blocks our server's address, so never move these calls to the backend. The login is encrypted with the unit's
  Keystore key and is sent to nobody else, over https only.
- **Kino keeps bookmarks, tags, history, preferences and the film index** (`data/Library.kt`). The car needs its own link
  (`issue_kino_link` on the MapPal connector): send it to the car and open it in Video. Without it everything stays in the
  car. Changes made offline wait and are sent with their own time.
- **Add-on address:** needed to choose language and quality. Typed on the sign-in page, or sent to the car from
  filmai.in/apps and opened in Video. Without it only the version chosen on the website plays.
- **Same rules as Kino:** `domain/Logic.kt`, tested with the same cases (`FiTest.kt`).
- **Player** (`ui/FiPlayer.kt`): a view inside the panel, so the map stays visible. Wheel keys: play/pause, next episode,
  previous = 30 s back. The radio pauses while a film plays and comes back when Video closes.
- **Downloads** (`data/Downloads.kt`, `DownloadService.kt`): one file at a time, continues after a break, a new link each time.
  A refusal (401, 402, 403, 429) stops the queue: it is nearly always the daily limit. Uninstalling Car home deletes the files.
- **Opening a file counts** toward the daily limit. Nothing opens before Play or Download; a refusal is never retried by itself.
- FI doesn't pretend to be another player. filmai.in answered 403 to the name `Reelbox` once: if Android's default name is
  refused too, ask filmai.in which players they allow.
- No Android dialogs: they would cover the map. Popups are drawn inside the panel.

`-PkinoUrl=` points a debug build at a test server.
