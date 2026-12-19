/*
 * Disko music: a happy, kid-friendly house loop made live with Web Audio (no recordings, no
 * copyright). 124 BPM, four-on-the-floor kick, off-beat hats, claps on 2 and 4, bouncy bass,
 * major chords, a little hook, and every 8 bars a build-up and a "drop". Christmas: Jingle Bells
 * (public domain) as the melody, with sleigh bells.
 *
 *   DiskoMusic.start() / stop()         DiskoMusic.layers.kick = false …
 *   DiskoMusic.xmas(true)               DiskoMusic.step()  → current 16th (0..15) for visuals
 */
(function () {
  'use strict';
  var P = window.Ponas, S = window.DiskoSound;
  var BPM = 124, STEP = 60 / BPM / 4;
  var M = window.DiskoMusic = {
    playing: false,
    layers: { kick: true, clap: true, hat: true, bass: true, chords: true, melody: true, jingle: false }
  };
  var ac = null, bus = null, noise = null, timer = 0, nextT = 0, step = 0, bar = 0, startT = 0, jbar = 0;

  function f(m) { return 440 * Math.pow(2, (m - 69) / 12); }

  function init() {
    if (bus) return true;
    ac = P.audio(); if (!ac) return false;
    var comp = ac.createDynamicsCompressor();
    comp.threshold.value = -14; comp.ratio.value = 4;
    bus = ac.createGain(); bus.gain.value = 0.55;
    bus.connect(comp); comp.connect(ac.destination);
    comp.connect(S.musicNode());
    noise = ac.createBuffer(1, ac.sampleRate, ac.sampleRate);
    var d = noise.getChannelData(0);
    for (var i = 0; i < d.length; i++) d[i] = Math.random() * 2 - 1;
    return true;
  }

  function env(g, t, a, peak, dec) {
    g.gain.setValueAtTime(0.0001, t);
    g.gain.exponentialRampToValueAtTime(peak, t + a);
    g.gain.exponentialRampToValueAtTime(0.0001, t + a + dec);
  }

  function kick(t) {
    var o = ac.createOscillator(), g = ac.createGain();
    o.frequency.setValueAtTime(150, t);
    o.frequency.exponentialRampToValueAtTime(45, t + 0.12);
    env(g, t, 0.003, 1.0, 0.32);
    o.connect(g); g.connect(bus); o.start(t); o.stop(t + 0.4);
  }
  function noiseHit(t, type, freq, q, peak, dec) {
    var s = ac.createBufferSource(), fl = ac.createBiquadFilter(), g = ac.createGain();
    s.buffer = noise; fl.type = type; fl.frequency.value = freq; fl.Q.value = q;
    env(g, t, 0.002, peak, dec);
    s.connect(fl); fl.connect(g); g.connect(bus);
    s.start(t, Math.random() * 0.5); s.stop(t + dec + 0.05);
  }
  function clap(t) {
    noiseHit(t, 'bandpass', 1400, 1.2, 0.5, 0.03);
    noiseHit(t + 0.012, 'bandpass', 1300, 1.2, 0.5, 0.03);
    noiseHit(t + 0.024, 'bandpass', 1200, 1.0, 0.6, 0.16);
  }
  function hat(t, open) { noiseHit(t, 'highpass', 7500, 0.7, open ? 0.22 : 0.12, open ? 0.12 : 0.04); }
  function synth(t, midi, type, peak, dec, cutoff) {
    var o = ac.createOscillator(), fl = ac.createBiquadFilter(), g = ac.createGain();
    o.type = type; o.frequency.value = f(midi);
    fl.type = 'lowpass'; fl.frequency.value = cutoff; fl.Q.value = 4;
    env(g, t, 0.005, peak, dec);
    o.connect(fl); fl.connect(g); g.connect(bus); o.start(t); o.stop(t + dec + 0.05);
  }
  function bell(t, midi, len) {
    var dec = Math.min(1.2, len * STEP + 0.3);
    [[1, 0.22], [2.76, 0.06], [5.4, 0.03]].forEach(function (p) {
      var o = ac.createOscillator(), g = ac.createGain();
      o.frequency.value = f(midi) * p[0];
      env(g, t, 0.004, p[1], dec / p[0] + 0.1);
      o.connect(g); g.connect(bus); o.start(t); o.stop(t + dec + 0.2);
    });
  }
  function riser(t) {
    var s = ac.createBufferSource(), fl = ac.createBiquadFilter(), g = ac.createGain(), len = STEP * 16;
    s.buffer = noise; s.loop = true; fl.type = 'bandpass'; fl.Q.value = 3;
    fl.frequency.setValueAtTime(400, t); fl.frequency.exponentialRampToValueAtTime(7000, t + len);
    g.gain.setValueAtTime(0.0001, t); g.gain.exponentialRampToValueAtTime(0.18, t + len);
    g.gain.exponentialRampToValueAtTime(0.0001, t + len + 0.05);
    s.connect(fl); fl.connect(g); g.connect(bus); s.start(t); s.stop(t + len + 0.1);
  }

  function tone(t, freq, type, peak, dec, cutoff, a) {
    var o = ac.createOscillator(), fl = ac.createBiquadFilter(), g = ac.createGain();
    o.type = type; o.frequency.value = freq;
    fl.type = 'lowpass'; fl.frequency.value = cutoff || 8000; fl.Q.value = 1;
    env(g, t, a || 0.004, peak, dec);
    o.connect(fl); fl.connect(g); g.connect(bus); o.start(t); o.stop(t + (a || 0.004) + dec + 0.05);
    return o;
  }
  function glide(t, f0, f1, dur, type, peak, cutoff) {
    var o = tone(t, f0, type, peak, dur, cutoff);
    o.frequency.setValueAtTime(f0, t); o.frequency.exponentialRampToValueAtTime(f1, t + dur);
    return o;
  }
  function wobbly(o, t, rate, depth, dur, param) {   // vibrato / filter wobble
    var l = ac.createOscillator(), lg = ac.createGain();
    l.frequency.value = rate; lg.gain.value = depth;
    l.connect(lg); lg.connect(param || o.frequency); l.start(t); l.stop(t + dur + 0.1);
  }

  // ---------- the 32 sound blocks of the DJ (7 classic layers + 25 more) ----------
  // pat: 16ths in the bar it plays on; every/off: only on bars where bar % every === off.
  var PENTA = [72, 74, 76, 79, 81, 84];
  var XYLO = { 0: 4, 3: 2, 6: 3, 8: 1, 11: 2, 14: 0 };
  var INST = M.INST = [
    { id: 'kick', icon: '🥁', color: '#FF4081', pat: [0, 4, 8, 12] },
    { id: 'clap', icon: '👏', color: '#FFC400', pat: [4, 12] },
    { id: 'hat', icon: '✨', color: '#00E5FF', pat: [1, 2, 3, 5, 6, 7, 9, 10, 11, 13, 14, 15] },
    { id: 'bass', icon: '🎸', color: '#76FF03', pat: [2, 6, 7, 10, 14, 15] },
    { id: 'chords', icon: '🎹', color: '#E040FB', pat: [3, 6, 10, 14] },
    { id: 'melody', icon: '🎵', color: '#FF6E40', pat: [0, 2, 4, 6, 8, 10, 12, 14] },
    { id: 'jingle', icon: '🔔', color: '#FF1744', pat: [0, 4, 8, 12] },
    { id: 'snare', icon: '💥', color: '#FF5252', pat: [4, 12], play: function (t) { noiseHit(t, 'bandpass', 2500, 0.8, 0.35, 0.12); tone(t, 190, 'sine', 0.3, 0.08); } },
    { id: 'shaker', icon: '🌾', color: '#C0CA33', pat: [1, 3, 5, 7, 9, 11, 13, 15], play: function (t) { noiseHit(t, 'highpass', 6000, 0.5, 0.1, 0.05); } },
    { id: 'cowbell', icon: '🐄', color: '#8D6E63', pat: [0, 3, 6, 10], play: function (t) { tone(t, 587, 'square', 0.06, 0.14, 1800); tone(t, 845, 'square', 0.05, 0.12, 1800); } },
    { id: 'tom', icon: '🛢️', color: '#795548', pat: [12, 13, 14, 15], every: 2, off: 1, play: function (t, c) { var f = [220, 180, 150, 120][c.inBar - 12] || 180; glide(t, f, f * 0.6, 0.22, 'sine', 0.5); } },
    { id: 'boom', icon: '💣', color: '#455A64', pat: [0], every: 2, play: function (t) { glide(t, 90, 28, 0.9, 'sine', 0.8); } },
    { id: 'crash', icon: '🌊', color: '#29B6F6', pat: [0], every: 4, play: function (t) { noiseHit(t, 'highpass', 4000, 0.3, 0.25, 1.4); } },
    { id: 'laser', icon: '⚡', color: '#FFEB3B', pat: [7, 15], play: function (t) { glide(t, 2400, 180, 0.18, 'square', 0.06, 3000); } },
    { id: 'rocket', icon: '🚀', color: '#3D5AFE', pat: [8], every: 2, off: 1, play: function (t) { glide(t, 180, 1800, 0.5, 'sawtooth', 0.07, 2500); } },
    { id: 'frog', icon: '🐸', color: '#66BB6A', pat: [6, 14], play: function (t) { glide(t, 260, 180, 0.07, 'square', 0.12, 900); glide(t + 0.09, 240, 170, 0.08, 'square', 0.12, 900); } },
    { id: 'duck', icon: '🦆', color: '#FFCA28', pat: [3, 11], play: function (t) { glide(t, 620, 420, 0.14, 'sawtooth', 0.1, 1300); } },
    { id: 'cat', icon: '🐱', color: '#FF8A65', pat: [8], every: 2, play: function (t) {
      var o = tone(t, 500, 'triangle', 0.16, 0.45, 3000, 0.03);
      o.frequency.setValueAtTime(500, t); o.frequency.exponentialRampToValueAtTime(860, t + 0.15); o.frequency.exponentialRampToValueAtTime(450, t + 0.45);
    } },
    { id: 'dog', icon: '🐶', color: '#A1887F', pat: [10, 11], play: function (t) { glide(t, 340, 170, 0.12, 'square', 0.14, 700); } },
    { id: 'bird', icon: '🐦', color: '#4FC3F7', pat: [1, 5, 9, 13], play: function (t, c) { glide(t, 2600, 3600, 0.07, 'sine', 0.07); if (c.inBar === 13) glide(t + 0.08, 3000, 4000, 0.06, 'sine', 0.06); } },
    { id: 'owl', icon: '🦉', color: '#8E24AA', pat: [0, 4], every: 2, play: function (t) { glide(t, 420, 380, 0.35, 'sine', 0.18); } },
    { id: 'bee', icon: '🐝', color: '#FFD600', pat: [0], play: function (t) { var o = tone(t, 200, 'sawtooth', 0.045, 0.9, 1200, 0.05); wobbly(o, t, 28, 14, 1); } },
    { id: 'train', icon: '🚂', color: '#E53935', pat: [0], every: 4, off: 2, play: function (t) { [554, 659, 880].forEach(function (f) { tone(t, f, 'sawtooth', 0.035, 0.6, 1500, 0.06); }); } },
    { id: 'heart', icon: '❤️', color: '#E91E63', pat: [0, 8], play: function (t) { tone(t, 65, 'sine', 0.6, 0.15); tone(t + 0.14, 55, 'sine', 0.45, 0.15); } },
    { id: 'arp', icon: '🌈', color: '#AB47BC', pat: [0, 2, 4, 6, 8, 10, 12, 14], play: function (t, c) { var i = c.inBar / 2; synth(t, c.chord[i % 3] + 12 * (((i / 3) | 0) % 2) + 12, 'triangle', 0.08, 0.15, 5000); } },
    { id: 'chimes', icon: '⭐', color: '#FFF176', pat: [0, 8], play: function (t, c) { bell(t, c.chord[(c.bar + c.inBar / 8) % 3] + 24, 4); } },
    { id: 'organ', icon: '⛪', color: '#5C6BC0', pat: [0], play: function (t, c) { c.chord.forEach(function (m) { synth(t, m, 'sine', 0.06, 1.7, 3000); synth(t, m + 12, 'sine', 0.025, 1.5, 3000); }); } },
    { id: 'wobble', icon: '🌀', color: '#00BFA5', pat: [0, 8], play: function (t, c) {
      var o = ac.createOscillator(), fl = ac.createBiquadFilter(), g = ac.createGain();
      o.type = 'sawtooth'; o.frequency.value = f(c.root + 12); fl.type = 'lowpass'; fl.frequency.value = 800; fl.Q.value = 8;
      env(g, t, 0.01, 0.12, 0.8); o.connect(fl); fl.connect(g); g.connect(bus); o.start(t); o.stop(t + 0.9);
      wobbly(o, t, 8, 650, 0.9, fl.frequency);
    } },
    { id: 'robot', icon: '🤖', color: '#90A4AE', pat: [2, 10], play: function (t, c) { synth(t, c.chord[(Math.random() * 3) | 0] + 24, 'square', 0.05, 0.06, 3000); synth(t + 0.07, c.chord[(Math.random() * 3) | 0] + 24, 'square', 0.05, 0.06, 3000); } },
    { id: 'trumpet', icon: '🎺', color: '#FFA000', pat: [0, 3, 6], every: 4, off: 3, play: function (t, c) { synth(t, c.chord[c.inBar / 3] + 12, 'sawtooth', 0.1, 0.25, 1800); } },
    { id: 'boing', icon: '⚽', color: '#FF7043', pat: [12], play: function (t) {
      var o = tone(t, 120, 'sine', 0.25, 0.35);
      o.frequency.setValueAtTime(120, t); o.frequency.exponentialRampToValueAtTime(700, t + 0.1); o.frequency.exponentialRampToValueAtTime(300, t + 0.35);
    } },
    { id: 'xylo', icon: '🎶', color: '#26A69A', pat: [0, 3, 6, 8, 11, 14], play: function (t, c) { var n = PENTA[(XYLO[c.inBar] + c.bar) % PENTA.length]; synth(t, n, 'sine', 0.15, 0.25, 6000); synth(t, n + 12, 'sine', 0.04, 0.1, 6000); } }
  ];
  var BYID = {}; INST.forEach(function (x) { BYID[x.id] = x; if (!(x.id in M.layers)) M.layers[x.id] = false; });

  // Happy progression C – G – Am – F (house stab chords).
  var CHORDS = [[60, 64, 67], [59, 62, 67], [57, 60, 64], [57, 60, 65]];
  var ROOTS = [36, 43, 45, 41];
  var HOOK = [76, 0, 79, 0, 81, 0, 79, 76, 0, 74, 0, 72, 74, 0, 76, 0,
              76, 0, 79, 0, 84, 0, 81, 79, 0, 76, 0, 74, 72, 0, 0, 0];
  // Jingle Bells chorus (public domain), [midi, 16ths], 16 bars; chord index per bar.
  var JINGLE = [[76, 4], [76, 4], [76, 8], [76, 4], [76, 4], [76, 8], [76, 4], [79, 4], [72, 6], [74, 2], [76, 16],
    [77, 4], [77, 4], [77, 6], [77, 2], [77, 4], [76, 4], [76, 4], [76, 2], [76, 2], [76, 4], [74, 4], [74, 4], [76, 4],
    [74, 8], [79, 8],
    [76, 4], [76, 4], [76, 8], [76, 4], [76, 4], [76, 8], [76, 4], [79, 4], [72, 6], [74, 2], [76, 16],
    [77, 4], [77, 4], [77, 6], [77, 2], [77, 4], [76, 4], [76, 4], [76, 2], [76, 2], [79, 4], [79, 4], [77, 4], [74, 4],
    [72, 16]];
  var JCH = [0, 0, 0, 0, 3, 0, 1, 1, 0, 0, 0, 0, 3, 0, 1, 0];
  var JCHORDS = [[60, 64, 67], [59, 62, 67], [57, 60, 64], [57, 60, 65]];
  var jStarts = (function () { var a = [], p = 0; JINGLE.forEach(function (n) { a.push(p); p += n[1]; }); return a; })();

  function schedule(t) {
    var L = M.layers, s = step, inBar = s % 16;
    var phrase = bar % 8, build = phrase === 7, jingle = L.jingle;
    var ci = jingle ? JCH[jbar % 16] : bar % 4;
    var chord = (jingle ? JCHORDS : CHORDS)[ci], root = ROOTS[ci];

    if (L.kick && inBar % 4 === 0 && !(build && inBar >= 8)) kick(t);
    if (L.clap && (inBar === 4 || inBar === 12)) clap(t);
    if (build && L.clap && inBar >= 8) clap(t);           // snare-roll feel before the drop
    if (L.hat) { if (inBar % 4 === 2) hat(t, true); else if (inBar % 2 === 1) hat(t, false); }
    if (L.bass && !build && (inBar % 4 === 2 || inBar === 7 || inBar === 15)) synth(t, root, 'sawtooth', 0.32, 0.18, 500);
    if (L.chords && (inBar === 3 || inBar === 6 || inBar === 10 || inBar === 14)) {
      chord.forEach(function (m) { synth(t, m, 'square', 0.07, 0.16, 2200); });
    }
    if (jingle) {
      var pos = (jbar % 16) * 16 + inBar;
      var idx = jStarts.indexOf(pos);
      if (idx >= 0) bell(t, JINGLE[idx][0], JINGLE[idx][1]);
      if (inBar % 2 === 0) noiseHit(t, 'highpass', 9000, 0.5, 0.08, 0.05); // sleigh bells
    } else if (L.melody && !build) {
      var n = HOOK[(bar % 2) * 16 + inBar];
      if (n) synth(t, n, 'triangle', 0.2, 0.22, 4000);
    }
    var ctx = { inBar: inBar, bar: bar, chord: chord, root: root };
    for (var xi = 7; xi < INST.length; xi++) {
      var x = INST[xi];
      if (!L[x.id] || x.pat.indexOf(inBar) < 0 || (x.every && bar % x.every !== (x.off || 0))) continue;
      x.play(t, ctx);
    }
    if (build && inBar === 0) riser(t);
    if (phrase === 0 && inBar === 0 && bar > 0) noiseHit(t, 'highpass', 3000, 0.3, 0.3, 1.0); // crash on the drop

    step = (step + 1) % 16;
    if (step === 0) { bar++; jbar++; }
  }

  function tick() {
    if (!ac || P.paused) return;
    while (nextT < ac.currentTime + 0.15) { schedule(nextT); nextT += STEP; }
  }

  M.start = function () {
    if (!init()) return false;
    if (M.playing) return true;
    M.playing = true; S.musicOn = true;
    nextT = ac.currentTime + 0.06; startT = nextT; step = 0; bar = 0; jbar = 0;
    clearInterval(timer); timer = setInterval(tick, 30); tick();
    return true;
  };
  M.stop = function () {
    M.playing = false; S.musicOn = false;
    clearInterval(timer); timer = 0;
  };
  M.xmas = function (on) {
    M.layers.jingle = !!on;
    if (on) jbar = 0;
  };
  /** Current 16th-note (0..15), for lighting pads in time. */
  M.step = function () {
    if (!M.playing || !ac) return -1;
    return Math.floor((ac.currentTime - startT) / STEP) % 16;
  };
  /** All layers off (the DJ and the 🎵 button each set their own). */
  M.reset = function () { for (var k in M.layers) M.layers[k] = false; };
  /** Does block `id` play on this 16th? (for pad lights and pad rings) */
  M.hits = function (id, st) {
    var x = BYID[id]; if (!x || st < 0 || x.pat.indexOf(st) < 0) return false;
    if (!x.every) return true;
    var b = Math.floor((ac.currentTime - startT) / (STEP * 16));
    return b % x.every === (x.off || 0);
  };
  /** Play one hit of a block right now (a tap on a block in the strip lets him hear it). */
  M.preview = function (id) {
    if (!init()) return;
    if (ac.state === 'suspended') ac.resume();
    var t = ac.currentTime + 0.02, x = BYID[id]; if (!x) return;
    var c = { inBar: x.pat[0], bar: 0, chord: CHORDS[0], root: ROOTS[0] };
    if (x.play) x.play(t, c);
    else if (id === 'kick') kick(t);
    else if (id === 'clap') clap(t);
    else if (id === 'hat') { hat(t, false); hat(t + STEP * 2, true); }
    else if (id === 'bass') { synth(t, 36, 'sawtooth', 0.32, 0.18, 500); synth(t + STEP * 2, 36, 'sawtooth', 0.32, 0.18, 500); }
    else if (id === 'chords') CHORDS[0].forEach(function (m) { synth(t, m, 'square', 0.07, 0.16, 2200); });
    else if (id === 'melody') [76, 79, 81].forEach(function (m, i) { synth(t + i * STEP * 2, m, 'triangle', 0.2, 0.22, 4000); });
    else if (id === 'jingle') [76, 76, 76].forEach(function (m, i) { bell(t + i * STEP * 4, m, i === 2 ? 8 : 4); });
  };
  M.beatFrac = function () {
    if (!M.playing || !ac) return 0;
    var q = (ac.currentTime - startT) / (STEP * 4);
    return q - Math.floor(q);
  };

  P.onPause(function () { clearInterval(timer); timer = 0; });
  P.onResume(function () {
    if (!M.playing || !ac) return;
    nextT = ac.currentTime + 0.08;
    startT = nextT - step * STEP;   // keep the pad lights in time with the music
    clearInterval(timer); timer = setInterval(tick, 30);
  });
})();
