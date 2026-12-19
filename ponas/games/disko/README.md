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
| 🎧 | DJ | 8 round slots = his track (tap = on/off). The strip at the bottom holds 24 more sound blocks (32 in all: drums, animals, lasers, organ, wobble…): tap one to hear it, pull it up (or hold it) onto a slot to swap it in; drag slots onto each other to swap, or back to the strip to empty one. Every sound sends a ring out of its slot when it plays. A robot (arms = bass/mids, eyes = highs, jumps when busy) and a caterpillar (each segment = one frequency band) dance more the more sounds play. `dj.js`, saved as `disko:dj` |
| 🐍 ★ | Gyvatė | snake: each clap turns it clockwise; apples = stars; bumping itself only shortens it |
| 🐰 ★ | Zuikis | clap/shout → bunny jumps the bushes; each bush = star |
| 🚀 ★ | Raketa | hum or sing to fly up, quiet to sink; catch stars |
| 🎄 | Eglutė (Christmas) | tree lights each follow a pitch, the top star shines on the beat, snow |
| ⛄ ★ | Senis besmegenis (Christmas) | every clap adds a snowman part; 9 parts = star |
| 🎅 ★ | Rogės (Christmas) | Santa flies over houses; a sound above the line on the sound bar (or a tap) drops a present into a chimney. He carries 3 (shown at the top and in the sleigh); each used one comes back after 1.8 s |
| 🚂 ★ | Traukinys | "tū-tū!" (or "čiu-čiu") → the train leaves; at the next station an animal gets on = star. "čiu-čiu" while moving = faster, "sss" = steam. Tap the screen = tū-tū |
| 👂 | Klausau | every recognised sound pops up as a picture (🚂 💨 👏 🐍 🎵), the tablet answers, his voice draws a line (high/low) |

## Sound recognition (sound.js, no AI, works offline)

A "sound" is a stretch louder than the room. When it ends, its length, how much of it had a steady
voice pitch and how hissy its start was decide what it was:

| Name | He says | Rule |
|---|---|---|
| `tu` → `tutu` | "tū", "tū-tū", "tuuuu" | voiced, steady pitch, 0.12–1.1 s, soft start; two within 1.4 s or one ≥ 0.55 s = `tutu` |
| `chu` → `chug` | "čiu-čiu", "ču-ču" | ≤ 0.5 s with a hissy start or mostly unvoiced; two within 1.2 s = `chug` |
| `hiss` | "ssss", "šššš" | unvoiced, hissy, > 0.5 s |
| `hum` | "mmmm", singing "laaa" | voiced > 1.1 s |
| clap | 👏 | ≤ 0.18 s, no voice, bright, ≥ 3× the room noise |

Every other game takes any of these as "a sound" (the bunny jumps on "tū" too). Tested with
recorded child-like sounds fed in as the mic: 15/15 recognised (tū-tū, čiu-čiu ×3, sss, hum, 2 claps,
long tuuu, single tū, quiet tū-tū); distant house music: beats, 0 false claps; silence: nothing.
Not yet tuned on the real child's voice: if a sound is missed, the last one heard is in
`DiskoSound.lastEvent` (length, voiced share, pitch, hissiness), which is what to adjust.

- **Sound bar** (right edge, every clap game except Raketa, which has its own): how far above the room the
  mic hears him (0–30 dB, fixed scale), a peak mark, and the line a clap must reach. It flashes yellow when a
  sound counts. In Rogės the line itself is the trigger (🎁 marker): crossing it drops a present, it must get
  quiet again before the next.
- **Sensitivity**: tap 🎤 → 🐭 🐱 🐶 🐻 🦁 (🐭 hears the softest clap, e.g. a tablet in a cover). It moves the line
  (3 / 5 / 7.5 / 10 / 14 dB above the room) and relaxes the clap test (brightness, length) for muffled mics.
  Saved as `disko:sens`, default 🐶. The menu has a live bar: clap and watch it cross the line.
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
