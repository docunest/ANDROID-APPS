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
    mic: 'off',          // off | asking | on | denied
    micError: '',        // why the mic failed (shown small under the mic button for the parent)
    source: 'mic',       // what the visualizers listen to: mic | music
    musicOn: false
  };

  var ac = null, micAn = null, musAn = null, stream = null, micSrc = null;
  var buf = null, tbuf = null, binHz = 23.4;
  // Auto gain + noise floor, so a quiet tablet mic and loud music both work.
  var bandPeak = 0.15, levelPeak = 0.01, noise = 0.002, rmsAvg = 0.002, bassAvg = 0.02, hiAvg = 0.01, bassNoise = 0.01;
  var waiting = [];
  var lastBeat = 0, lastClap = 0, intervals = [], deafUntil = 0;

  function ctx() { return ac || (ac = P.audio()); }

  function makeAnalyser() {
    var a = ac.createAnalyser();
    a.fftSize = 1024;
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
        S.mic = 'on'; S.micError = '';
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
    S.beat = false; S.clap = false;
    var an = S.source === 'music' && S.musicOn ? musAn : (S.mic === 'on' ? micAn : null);
    if (an) {
      an.getByteFrequencyData(buf);
      an.getByteTimeDomainData(tbuf);
      var sum = 0;
      for (var k = 0; k < tbuf.length; k++) { var v = (tbuf[k] - 128) / 128; sum += v * v; }
      var rms = Math.sqrt(sum / tbuf.length);

      // Noise floor: drops fast to the quietest recent level, creeps up slowly.
      noise = rms < noise ? noise * 0.8 + rms * 0.2 : noise * 0.998 + rms * 0.002;
      var sig = Math.max(0, rms - noise * 1.8);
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

      // Clap / shout / bang: a sudden jump well above the room's noise (a steady kick doesn't count).
      if (now > deafUntil && now - lastClap > 300 && rms > rmsAvg * 2 && rms > noise * 4 && rms > 0.006 && hi > hiAvg * 1.3) {
        S.clap = true; lastClap = now;
      }
      rmsAvg = rmsAvg * 0.93 + rms * 0.07;
      hiAvg = hiAvg * 0.93 + hi * 0.07;
      S.rms = rms; S.noise = noise;
    } else {
      S.level *= 0.9; S.bass *= 0.9; S.mid *= 0.9; S.high *= 0.9;
      for (var j = 0; j < NB; j++) S.bands[j] *= 0.9;
    }
    if (tapPending) {
      tapPending = false;
      S.clap = true; lastClap = now;
      if (!S.beat) markBeat(now);
      S.level = Math.max(S.level, 0.9); S.bass = Math.max(S.bass, 0.9);
      for (var t = 0; t < NB; t++) S.bands[t] = Math.max(S.bands[t], 0.5 + 0.5 * Math.random());
    }
    // Smooth beat clock for dancing, locked to the measured tempo.
    var period = S.bpm ? 60000 / S.bpm : 500;
    S.phase = Math.min(1, (now - lastBeat) / period);
  };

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
