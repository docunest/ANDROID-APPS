# Video → iPhone / Mac (AirPlay receiver)

Shows an iPhone's or Mac's screen in Car home: Control Centre → Screen Mirroring → **Car home**. The car can be found
only while this screen is open. Picture and sound come in; touches don't go back.

- `cpp/cast.c`: bridge to [UxPlay](https://github.com/FDH2/UxPlay)'s library (GPL-3.0), libplist (LGPL-2.1) and
  BoringSSL, fetched at a fixed commit by `cpp/CMakeLists.txt`. Needs NDK 27.2.12479018 and CMake 3.22.1 (Gradle installs them).
- `AirPlay.kt`: its calls in Kotlin. `Decoders.kt`: H.264 and AAC through MediaCodec. `CastView.kt`: the screen.
- Tap the picture for its size and frames per second. Log lines: `CAST` in Car home's log, `CarHomeCast` in logcat.
- Not there: AirPlay music without a picture (ALAC), web videos sent as a link, protected video (Netflix shows black).
- Upkeep: a new UxPlay commit when iOS stops connecting; BoringSSL's version is in `app/build.gradle.kts`.
