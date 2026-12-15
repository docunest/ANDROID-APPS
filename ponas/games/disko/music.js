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
