/*
 * Disko sound engine: listens to the microphone (or to the built-in house tune) and turns it into
 * a few numbers the modes draw with. Everything is normalised 0..1 with an automatic gain, so a quiet
 * room and a loud supermarket both look lively.
 *
 *   S.level   overall loudness          S.bands[16]  equalizer bands (low → high)
 *   S.bass / S.mid / S.high             S.beat       true on the frame a kick drum hits
 *   S.clap    true on the frame of a clap / shout (games)      S.bpm, S.phase (0..1 between beats)
 */
(function () {
  'use strict';
  var P = window.Ponas;
  var NB = 16;
  var S = window.DiskoSound = {
    level: 0, bass: 0, mid: 0, high: 0, bands: new Float32Array(NB),
    beat: false, clap: false, bpm: 0, phase: 0, beats: 0,
    sound: '',           // a recognised sound this frame: tu | tutu | chu | chug | hiss | hum
    pitch: 0,            // voice pitch in Hz while he makes a tone, else 0
    mic: 'off',          // off | asking | on | denied
    micError: '',        // why the mic failed (shown small under the mic button for the parent)
    source: 'mic',       // what the visualizers listen to: mic | music
    musicOn: false,
    meter: 0,            // loudness above the room for the side bar: 0..1 = 0..30 dB (not auto-gained)
    deafNow: false,      // true while our own sound effect plays (the mic hears it)
    fromTap: false,      // this frame's clap came from a screen tap, not the mic
    sens: 2,             // sensitivity 0 (hears the quietest clap) … 4 (only loud), see SENS
    line: 0.25           // the line on the side bar for this sensitivity (same 0..1 scale as meter)
  };
  // Sensitivity levels (🐭 … 🦁). db: how far above the room a clap must peak (also the bar's line);
  // cen: how bright it must sound (a tablet in a cover muffles the highs); dur: longest clap.
  var SENS = S.SENS = [
    { icon: '🐭', db: 3, cen: 600, dur: 0.26 },
    { icon: '🐱', db: 5, cen: 800, dur: 0.23 },
    { icon: '🐶', db: 7.5, cen: 1000, dur: 0.2 },
    { icon: '🐻', db: 10, cen: 1200, dur: 0.18 },
    { icon: '🦁', db: 14, cen: 1400, dur: 0.18 }
  ];
  var REF = 0.0007;      // quietest "room" we measure against
  var need = 2.4;        // peak / room ratio a clap needs (from SENS)
  S.setSens = function (i) {
    i = Math.max(0, Math.min(SENS.length - 1, i | 0));
    S.sens = i; S.line = SENS[i].db / 30; need = Math.pow(10, SENS[i].db / 20);
    P.save('sens', i);
  };

  var ac = null, micAn = null, musAn = null, stream = null, micSrc = null;
  var buf = null, tbuf = null, binHz = 23.4;
  // Auto gain + noise floor, so a quiet tablet mic and loud music both work.
  var bandPeak = 0.15, levelPeak = 0.01, noise = 0.002, rmsAvg = 0.002, bassAvg = 0.02, hiAvg = 0.01, bassNoise = 0.01;
  var waiting = [], micAt = 0;
  var lastBeat = 0, lastClap = 0, intervals = [], deafUntil = 0;

  function ctx() { return ac || (ac = P.audio()); }

  function makeAnalyser() {
    var a = ac.createAnalyser();
    a.fftSize = 2048;   // 43 ms at 48 kHz: longer than one 30 fps frame, so a short clap is never missed
    a.smoothingTimeConstant = 0.45;
    a.minDecibels = -88; a.maxDecibels = -22;
    return a;
  }

  function setup() {
    if (micAn || !ctx()) return !!micAn;
    micAn = makeAnalyser();
    musAn = makeAnalyser();
    musAn.minDecibels = -80; musAn.maxDecibels = -12;
    buf = new Uint8Array(micAn.frequencyBinCount);
    tbuf = new Uint8Array(micAn.fftSize);
    binHz = ac.sampleRate / micAn.fftSize;
    return true;
  }

  /** Ask for the microphone (once allowed, Android/browsers don't ask again). */
  S.startMic = function (done) {
    if (!setup()) { if (done) done(false); return; }
    if (stream) { if (done) done(true); return; }
    if (S.mic === 'asking') { if (done) waiting.push(done); return; }
    var md = navigator.mediaDevices;
    if (!md || !md.getUserMedia) { S.mic = 'denied'; S.micError = 'no getUserMedia'; if (done) done(false); return; }
    S.mic = 'asking';
    if (done) waiting.push(done);
    function finish(ok) { var w = waiting; waiting = []; w.forEach(function (f) { try { f(ok); } catch (e) { console.error(e); } }); }
    md.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false } })
      .then(function (s) {
        if (P.paused) { s.getTracks().forEach(function (t) { t.stop(); }); S.mic = 'off'; finish(false); return; }
        stream = s;
        micSrc = ac.createMediaStreamSource(s);
        micSrc.connect(micAn);           // analyser only: never to the speaker (no feedback)
        S.mic = 'on'; S.micError = ''; micAt = performance.now();
        if (ac.state === 'suspended' && !P.paused) ac.resume();
        finish(true);
      })
      .catch(function (e) {
        S.mic = 'denied'; S.micError = (e && (e.name || e.message)) || 'error';
        P.save('micError', S.micError + ' ' + new Date().toISOString());
        finish(false);
      });
  };

  /** Let go of the microphone (pause, background): Android's mic dot goes away. */
  S.stopMic = function () {
    if (micSrc) { try { micSrc.disconnect(); } catch (e) { /* gone */ } micSrc = null; }
    if (stream) { stream.getTracks().forEach(function (t) { t.stop(); }); stream = null; }
    if (S.mic === 'on' || S.mic === 'asking') S.mic = 'off';
  };

  S.musicNode = function () { setup(); return musAn; };

  /** Our own beeps reach the mic too: games call this so a "ding" isn't taken for a clap. */
  S.deaf = function (ms) { deafUntil = Math.max(deafUntil, performance.now() + (ms || 350)); };

  /** A tap on the screen counts as a clap and a beat (works with no microphone at all). */
  var tapPending = false;
  S.tap = function () { tapPending = true; };

  function bandEnergy(lo, hi) {
    var a = Math.max(1, Math.floor(lo / binHz)), b = Math.max(a + 1, Math.ceil(hi / binHz));
    var s = 0;
    for (var i = a; i < b && i < buf.length; i++) s += buf[i];
    return s / ((b - a) * 255);
  }

  // Log-spaced band edges, 40 Hz – 12 kHz.
  var edges = [];
  for (var i = 0; i <= NB; i++) edges.push(40 * Math.pow(300, i / NB));

  S.update = function (now) {
    S.beat = false; S.clap = false; S.sound = ''; S.fromTap = false;
    S.deafNow = now < deafUntil;
    var an = S.source === 'music' && S.musicOn ? musAn : (S.mic === 'on' ? micAn : null);
    if (an) {
      an.getByteFrequencyData(buf);
      if (!fbuf) fbuf = new Float32Array(an.fftSize);
      an.getFloatTimeDomainData(fbuf);        // full precision: quiet sounds matter
      var sum = 0;
      for (var k = 0; k < fbuf.length; k++) sum += fbuf[k] * fbuf[k];
      var rms = Math.sqrt(sum / fbuf.length);

      // Noise floor: drops fast to the quietest recent level, creeps up slowly.
      // (first second after the mic opens: learn the room quickly)
      var learn = now - micAt < 1000;
      noise = learn ? noise * 0.8 + rms * 0.2 : rms < noise ? noise * 0.8 + rms * 0.2 : noise * 0.998 + rms * 0.002;
      noise = Math.min(noise, 0.005);         // music playing for minutes is not "room noise"
      // Side bar: decibels above the room (fixed scale, so a threshold line on it means the same every time).
      var db = 20 * Math.log(Math.max(rms, 1e-7) / Math.max(noise, REF)) / Math.LN10;
      S.meter = Math.max(0, Math.min(1, db / 30));
      var sig = Math.max(0, rms - noise * 1.5);
      // Automatic gain: follow the loudest recent sound, slowly forget it.
      levelPeak = Math.max(sig, levelPeak * 0.997, 0.005, noise * 4);
      S.level = Math.min(1, sig / levelPeak);

      var mx = 0;
      for (var b = 0; b < NB; b++) {
        var e = bandEnergy(edges[b], edges[b + 1]);
        S.bands[b] = e; if (e > mx) mx = e;
      }
      bandPeak = Math.max(mx, bandPeak * 0.996, 0.06);
      for (b = 0; b < NB; b++) S.bands[b] = Math.min(1, S.bands[b] / bandPeak);
      var bass = bandEnergy(40, 140), hi = bandEnergy(2000, 9000);
      S.bass = Math.min(1, bass / bandPeak); S.mid = Math.min(1, bandEnergy(300, 2000) / bandPeak);
      S.high = Math.min(1, hi / bandPeak);

      // Kick drum (house: four on the floor, ~120–130 BPM): low band jumps above its recent average.
      bassNoise = bass < bassNoise ? bassNoise * 0.9 + bass * 0.1 : bassNoise * 0.999 + bass * 0.001;
      if (bass > bassAvg * 1.25 && bass > bassNoise + 0.04 && now - lastBeat > 280) markBeat(now);
      bassAvg = bassAvg * 0.92 + bass * 0.08;

      // Clap: judged when the sound ends (short, no voice in it) — see endEvent. Only the built-in
      // music path has no mic, so nothing to do here for it.
      rmsAvg = rmsAvg * 0.93 + rms * 0.07;
      hiAvg = hiAvg * 0.93 + hi * 0.07;
      S.rms = rms; S.noise = noise;
      if (an === micAn && !learn) listen(an, now, rms); else S.pitch = 0;
    } else {
      S.meter *= 0.85; S.level *= 0.9; S.bass *= 0.9; S.mid *= 0.9; S.high *= 0.9;
      for (var j = 0; j < NB; j++) S.bands[j] *= 0.9;
    }
    if (tapPending) {
      tapPending = false;
      S.clap = true; S.fromTap = true; lastClap = now;
      if (!S.beat) markBeat(now);
      S.level = Math.max(S.level, 0.9); S.bass = Math.max(S.bass, 0.9);
      for (var t = 0; t < NB; t++) S.bands[t] = Math.max(S.bands[t], 0.5 + 0.5 * Math.random());
    }
    // Smooth beat clock for dancing, locked to the measured tempo.
    var period = S.bpm ? 60000 / S.bpm : 500;
    S.phase = Math.min(1, (now - lastBeat) / period);
  };

  // ---------- sound recognition (no AI: the shape of the sound) ----------
  // A "sound" is a stretch louder than the room. When it ends we look at how long it was, whether it
  // had a steady voice pitch (vowel "ū", humming) and how hissy its start was ("č", "s"):
  //   tū      voiced, steady pitch, 0.12–1.1 s, soft start        two within 1.4 s (or one long) → tutu
  //   čiu     short (≤0.5 s) with a hissy start or mostly unvoiced  two within 1.2 s → chug
  //   sss     long, unvoiced, hissy                                → hiss
  //   mmm/laa voiced longer than 1.1 s                             → hum
  var fbuf = null, dec = null, rr = null, ev = null, quiet = 0, lastTu = 0, chus = [];
  function voicePitch(an) {
    if (!dec) { dec = new Float32Array(an.fftSize >> 1); rr = new Float32Array(400); }
    var N = dec.length, i;
    for (i = 0; i < N; i++) dec[i] = fbuf[2 * i] + fbuf[2 * i + 1];   // half sample rate is plenty for a voice
    var sr = ac.sampleRate / 2, minL = Math.floor(sr / 1000), maxL = Math.min(rr.length - 1, Math.ceil(sr / 140)), n = N - maxL;
    if (n < 64) return [0, 0];
    var e0 = 0; for (i = 0; i < n; i++) e0 += dec[i] * dec[i];
    var best = 0;
    for (var L = minL; L <= maxL; L++) {
      var c = 0, e = 0;
      for (i = 0; i < n; i++) { var y = dec[i + L]; c += dec[i] * y; e += y * y; }
      rr[L] = c / (Math.sqrt(e0 * e) + 1e-9);
      if (rr[L] > best) best = rr[L];
    }
    if (best < 0.75) return [0, best];
    // first strong peak (avoids picking an octave too low)
    for (L = minL + 1; L < maxL; L++) {
      if (rr[L] >= best * 0.92 && rr[L] >= rr[L - 1] && rr[L] >= rr[L + 1]) return [sr / L, best];
    }
    return [0, best];
  }
  var dbLin = null;
  function centroid(an) {
    if (!dbLin) {
      dbLin = new Float32Array(256);
      for (var k = 0; k < 256; k++) dbLin[k] = Math.pow(10, (an.minDecibels + k / 255 * (an.maxDecibels - an.minDecibels)) / 20);
    }
    var a = Math.floor(80 / binHz), b = Math.min(buf.length, Math.ceil(10000 / binHz)), sw = 0, sm = 0;
    for (var i = a; i < b; i++) { var m = buf[i] ? dbLin[buf[i]] : 0; sw += m * i * binHz; sm += m; }
    return sm ? sw / sm : 0;
  }
  function emit(name) { S.sound = name; S.lastSound = name; S.lastSoundAt = performance.now(); }
  function endEvent(now) {
    var e = ev; ev = null;
    var dur = (now - e.t0) / 1000 - quiet * 0.033;
    var vr0 = e.v / e.n;
    var cen0 = e.cen / e.n;
    S.dbgEnd = { dur: +dur.toFixed(2), vr: +vr0.toFixed(2), cen: Math.round(cen0), peak: +(e.peak / e.start).toFixed(1), n: e.n };
    var sn = SENS[S.sens];
    if (dur <= sn.dur && vr0 < 0.34 && cen0 > sn.cen && e.peak > e.start * need && now - lastClap > 250) {
      S.clap = true; lastClap = now; S.lastEvent = { kind: 'clap', dur: +dur.toFixed(2) }; return;
    }
    if (e.n < 2) return;
    var vr = e.v / e.n, cen = e.cen / e.n, on = e.on / Math.max(1, e.onN);
    var ps = e.ps.sort(function (a, b) { return a - b; });
    var med = ps.length ? ps[ps.length >> 1] : 0;
    var spread = ps.length > 2 ? (ps[Math.floor(ps.length * 0.8)] - ps[Math.floor(ps.length * 0.2)]) / med : 1;
    var kind = '';
    if (vr >= 0.5 && dur >= 0.12 && dur <= 1.1 && spread < 0.3 && on < 2600) kind = 'tu';
    else if (vr >= 0.5 && dur > 1.1) kind = 'hum';
    else if (vr < 0.3 && dur > 0.5 && cen > 2200) kind = 'hiss';
    else if (dur >= 0.06 && dur <= 0.5 && (on > 2300 || vr < 0.5)) kind = 'chu';
    S.lastEvent = { kind: kind, dur: +dur.toFixed(2), voiced: +vr.toFixed(2), pitch: Math.round(med), onset: Math.round(on), centroid: Math.round(cen) };
    if (kind === 'tu') {
      if (dur >= 0.55) { emit('tutu'); lastTu = 0; }
      else if (lastTu && now - lastTu < 1400) { emit('tutu'); lastTu = 0; }
      else { lastTu = now; emit('tu'); }
    } else if (kind === 'chu') {
      chus = chus.filter(function (t) { return now - t < 1200; }); chus.push(now);
      emit(chus.length >= 2 ? 'chug' : 'chu');
    } else if (kind) emit(kind);
  }
  function listen(an, now, rms) {
    var deaf = now < deafUntil;
    // A sound starts a little below the clap line, so a quiet clap is still measured whole.
    var act = Math.min(2.5, need * 0.85);
    var active = rms > Math.max(noise * act, 0.002 * Math.min(1, act / 2.5)) && !deaf;
    S.dbgRms = rms;
    if (active) {
      var pc = voicePitch(an);
      var voiced = pc[0] > 140 && pc[0] < 1000;
      S.pitch = voiced ? pc[0] : 0;
      var cen = centroid(an);
      if (!ev) ev = { t0: now, n: 0, v: 0, ps: [], cen: 0, on: 0, onN: 0, start: Math.max(noise, REF), peak: 0 };
      if (rms > ev.peak) ev.peak = rms;
      ev.n++; if (voiced) { ev.v++; ev.ps.push(pc[0]); }
      ev.cen += cen; if (ev.n <= 3) { ev.on += cen; ev.onN++; }
      quiet = 0;
      if (now - ev.t0 > 2500) { quiet = 0; endEvent(now); }   // very long: judge it now
    } else {
      S.pitch = 0;
      if (ev) { quiet++; if (quiet >= 3 || deaf) endEvent(now); }
    }
  }

  S.setSens(P.load('sens', 2));

  function markBeat(now) {
    var d = now - lastBeat;
    lastBeat = now; S.beat = true; S.beats++;
    if (d > 280 && d < 1000) {
      intervals.push(d); if (intervals.length > 12) intervals.shift();
      var sorted = intervals.slice().sort(function (a, b) { return a - b; });
      var med = sorted[sorted.length >> 1];
      var bpm = 60000 / med;
      while (bpm < 95) bpm *= 2;
      while (bpm > 160) bpm /= 2;
      if (intervals.length >= 4) S.bpm = Math.round(bpm);
    }
  }
})();
