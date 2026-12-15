# Disko (sound and music game)

The kid's "supermarket LED equalizer", plus games he controls with his voice and claps. It listens to
the tablet microphone (`meta.json` `"permissions": ["mic"]`) or plays its own house tune.

| Tile | Mode | How it reacts |
|---|---|---|
| 🌈 | Spalvos | whole screen glows with loudness, colours jump on every beat |
| LED bars | Lempos | the LED equalizer: green/yellow/red lights, falling peaks |
| 🌸 | Gėlė | a flower of 32 petals, one per pitch, spins faster when loud |
| 🪩 | Disko | disco ball, light beams, dance floor that changes on each kick |
| 🤖 | Šokėjas | robot dances: new move on each kick, bigger when loud |
| 🎧 | DJ | 7 pads switch instruments of the built-in house track (kick, clap, hats, bass, chords, melody, 🔔 Jingle Bells) |
| 🐍 ★ | Gyvatė | snake: each clap turns it clockwise; apples = stars; bumping itself only shortens it |
| 🐰 ★ | Zuikis | clap/shout → bunny jumps the bushes; each bush = star |
| 🚀 ★ | Raketa | hum or sing to fly up, quiet to sink; catch stars |
| 🎄 | Eglutė (Christmas) | tree lights each follow a pitch, the top star shines on the beat, snow |
| ⛄ ★ | Senis besmegenis (Christmas) | every clap adds a snowman part; 9 parts = star |
| 🎅 ★ | Rogės (Christmas) | Santa flies over houses; clap to drop a present into a chimney |

- Christmas tiles come first in December and until 6 January.
- Bottom-right 🎤 is always shown: purple with a ring that grows with the sound = the mic hears him;
  red and crossed out = the mic doesn't work (the tiny text under it is the reason, for the parent;
  tap it to try again). The game never plays music by itself: 🎵 (light modes) or the DJ pads start it.
- The tablet needs Ponas app 1.19 or newer (RECORD_AUDIO + MODIFY_AUDIO_SETTINGS; without the
  second one Android's WebView can't open the mic). The last mic error is kept as `disko:micError`.
- Tested with recorded sound fed in as the mic: quiet claps 2 m away 6/6 caught, distant 124 BPM house
  ~1 beat per kick (tempo read as 120), silence 0 claps.
- Games: a tap anywhere also counts as a clap, so they work with no microphone too. The game's own
  sounds don't count as claps (the detector is "deaf" for a moment after each one).
- The built-in music is synthesised live (no recordings, no copyright): 124 BPM, happy major
  chords, a build-up and "drop" every 8 bars. Jingle Bells is public domain. No hard strobe: beat
  flashes are soft (≤12 % white).
- Beat detection is tuned for house/dance music: kick drum in 40–140 Hz, tempo folded into 95–160 BPM.
- Weak tablet: 30 fps, canvas at 1× (≤1.5× on phones), and it lowers the resolution by itself if
  frames get slow.

Check it: `node tools/build-site.mjs && node tools/smoke-test.mjs disko`. Try it:
https://docunest.github.io/ANDROID-APPS/ponas/games/disko/
