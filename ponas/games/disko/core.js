/* Disko core: canvas, shared drawing helpers, sound effects, stars, confetti, snow. */
(function () {
  'use strict';
  var P = window.Ponas, S = window.DiskoSound;
  var cv = document.getElementById('cv');
  var D = window.Disko = {
    g: cv.getContext('2d', { alpha: false }), cv: cv,
    W: 640, H: 375, T: 72, q: Math.min(window.devicePixelRatio || 1, 1.5),
    modes: [], stars: P.load('stars', 0), idle: 0
  };

  D.add = function (m) { D.modes.push(m); };

  D.resize = function () {
    D.W = window.innerWidth; D.H = window.innerHeight;
    cv.width = Math.round(D.W * D.q); cv.height = Math.round(D.H * D.q);
    D.g.setTransform(D.q, 0, 0, D.q, 0, 0);
    D.PH = D.H - D.T;
    D.portrait = D.H > D.W;
  };

  /** Offscreen picture drawn once (backgrounds, the tree…): cheap to paint every frame. */
  D.sprite = function (w, h, draw) {
    var c = document.createElement('canvas');
    c.width = Math.max(1, Math.round(w * D.q)); c.height = Math.max(1, Math.round(h * D.q));
    var g = c.getContext('2d'); g.scale(D.q, D.q); draw(g, w, h);
    return c;
  };

  D.rr = function (g, x, y, w, h, r) {
    r = Math.min(r, w / 2, h / 2);
    g.beginPath();
    g.moveTo(x + r, y); g.arcTo(x + w, y, x + w, y + h, r); g.arcTo(x + w, y + h, x, y + h, r);
    g.arcTo(x, y + h, x, y, r); g.arcTo(x, y, x + w, y, r); g.closePath();
  };
  D.circle = function (g, x, y, r, color) {
    g.fillStyle = color; g.beginPath(); g.arc(x, y, Math.max(0.5, r), 0, 6.2832); g.fill();
  };
  D.star5 = function (g, x, y, r, color) {
    g.fillStyle = color; g.beginPath();
    for (var i = 0; i < 10; i++) {
      var a = -Math.PI / 2 + i * Math.PI / 5, rr = i % 2 ? r * 0.45 : r;
      g.lineTo(x + Math.cos(a) * rr, y + Math.sin(a) * rr);
    }
    g.closePath(); g.fill();
  };
  D.hsl = function (h, s, l, a) {
    return 'hsla(' + Math.round(((h % 360) + 360) % 360) + ',' + s + '%,' + Math.round(l) + '%,' + (a === undefined ? 1 : a) + ')';
  };
  D.rand = function (a, b) { return a + Math.random() * (b - a); };
  D.PARTY = ['#FF4081', '#FFC400', '#00E5FF', '#76FF03', '#E040FB', '#FF6E40'];

  // ---------- sound effects (games) ----------
  // Our own beeps reach the microphone too, so each one makes the clap detector deaf for a moment.
  D.sfx = {
    good: function () { S.deaf(500); P.tone(784, { dur: 0.12, vol: 0.2 }); P.tone(1047, { delay: 0.1, dur: 0.22, vol: 0.2 }); },
    oops: function () { S.deaf(450); P.tone(260, { dur: 0.18, type: 'triangle', vol: 0.15 }); P.tone(200, { delay: 0.14, dur: 0.25, type: 'triangle', vol: 0.12 }); },
    hop: function () { S.deaf(300); P.tone(440, { dur: 0.08, type: 'square', vol: 0.06 }); P.tone(660, { delay: 0.06, dur: 0.1, type: 'square', vol: 0.06 }); },
    pop: function (n) { S.deaf(350); P.tone(400 + (n || 0) * 70, { dur: 0.14, type: 'triangle', vol: 0.18 }); },
    bell: function () { S.deaf(700); P.tone(1319, { dur: 0.5, vol: 0.15 }); P.tone(1568, { delay: 0.12, dur: 0.6, vol: 0.13 }); P.tone(2093, { delay: 0.24, dur: 0.7, vol: 0.1 }); },
    whistle: function () {   // two-tone steam whistle answer: "tūū-tūū"
      S.deaf(1500);
      var ac = P.audio(); if (!ac) return;
      [0, 0.55].forEach(function (d) {
        [440, 554, 659].forEach(function (f) {
          var o = ac.createOscillator(), fl = ac.createBiquadFilter(), g = ac.createGain(), t = ac.currentTime + d;
          o.type = 'sawtooth'; o.frequency.setValueAtTime(f * 0.97, t); o.frequency.linearRampToValueAtTime(f, t + 0.08);
          fl.type = 'bandpass'; fl.frequency.value = 1400; fl.Q.value = 1.2;
          g.gain.setValueAtTime(0.0001, t); g.gain.exponentialRampToValueAtTime(0.07, t + 0.06);
          g.gain.setValueAtTime(0.07, t + 0.38); g.gain.exponentialRampToValueAtTime(0.0001, t + 0.48);
          o.connect(fl); fl.connect(g); g.connect(ac.destination); o.start(t); o.stop(t + 0.5);
        });
      });
    },
    chuff: function () {     // a little steam puff
      S.deaf(400);
      var ac = P.audio(); if (!ac) return;
      var n = ac.createBuffer(1, ac.sampleRate * 0.15, ac.sampleRate), d = n.getChannelData(0);
      for (var i = 0; i < d.length; i++) d[i] = (Math.random() * 2 - 1) * (1 - i / d.length);
      var src = ac.createBufferSource(), fl = ac.createBiquadFilter(), g = ac.createGain();
      src.buffer = n; fl.type = 'bandpass'; fl.frequency.value = 900; g.gain.value = 0.25;
      src.connect(fl); fl.connect(g); g.connect(ac.destination); src.start();
    },
    drop: function () { S.deaf(160); P.tone(1046, { dur: 0.05, type: 'triangle', vol: 0.08 }); P.tone(784, { delay: 0.04, dur: 0.07, type: 'triangle', vol: 0.07 }); },
    empty: function () { S.deaf(250); P.tone(220, { dur: 0.09, type: 'triangle', vol: 0.08 }); },
    fanfare: function () {
      S.deaf(1500);
      [523, 659, 784, 1047, 784, 1047].forEach(function (f, i) { P.tone(f, { delay: i * 0.13, dur: i === 5 ? 0.6 : 0.16, type: 'triangle', vol: 0.22 }); });
    }
  };

  // ---------- stars (games): 5 stars → celebration ----------
  var starsEl = document.getElementById('stars');
  D.drawStars = function () {
    var n = D.stars % 5;
    var h = '';
    for (var i = 0; i < 5; i++) h += '<div class="star' + (i < n ? ' on' : '') + '"></div>';
    starsEl.innerHTML = h;
  };
  D.addStar = function (x, y) {
    D.stars++; P.save('stars', D.stars);
    if (D.stars % 5 === 0) {
      var all = document.querySelectorAll('.star');
      for (var i = 0; i < all.length; i++) all[i].className = 'star on';
      D.sfx.fanfare();
      for (var k = 0; k < 4; k++) D.burst(D.W * (0.2 + 0.2 * k), D.T + D.PH * 0.4, 22, D.PARTY);
      setTimeout(D.drawStars, 1600);
    } else {
      D.sfx.good();
      if (x !== undefined) D.burst(x, y, 12, ['#FFC400', '#FFF59D', '#FFFFFF']);
      D.drawStars();
    }
  };

  // ---------- confetti ----------
  var parts = [];
  D.burst = function (x, y, n, colors) {
    for (var i = 0; i < n && parts.length < 140; i++) {
      var a = Math.random() * 6.28, v = D.rand(80, 260);
      parts.push({ x: x, y: y, vx: Math.cos(a) * v, vy: Math.sin(a) * v - 120, life: D.rand(0.8, 1.5),
        c: colors[i % colors.length], s: D.rand(4, 8) });
    }
  };
  D.drawParticles = function (g, dt) {
    for (var i = parts.length - 1; i >= 0; i--) {
      var p = parts[i];
      p.life -= dt; if (p.life <= 0) { parts.splice(i, 1); continue; }
      p.vy += 420 * dt; p.x += p.vx * dt; p.y += p.vy * dt;
      g.globalAlpha = Math.min(1, p.life * 2);
      g.fillStyle = p.c; g.fillRect(p.x - p.s / 2, p.y - p.s / 2, p.s, p.s);
    }
    g.globalAlpha = 1;
  };
  D.clearParticles = function () { parts.length = 0; };

  // ---------- snow ----------
  D.makeSnow = function (n) {
    var a = [];
    for (var i = 0; i < n; i++) a.push({ x: Math.random(), y: Math.random(), r: D.rand(1.2, 3.5), v: D.rand(0.04, 0.1), w: Math.random() * 6 });
    return a;
  };
  D.drawSnow = function (g, snow, dt, wind, t) {
    g.fillStyle = 'rgba(255,255,255,.85)';
    g.beginPath();
    for (var i = 0; i < snow.length; i++) {
      var f = snow[i];
      f.y += f.v * dt * (1 + wind * 2); f.x += (Math.sin(t + f.w) * 0.01 + wind * 0.25) * dt;
      if (f.y > 1) { f.y = 0; f.x = Math.random(); }
      if (f.x > 1) f.x -= 1; if (f.x < 0) f.x += 1;
      var x = f.x * D.W, y = f.y * D.H;
      g.moveTo(x + f.r, y); g.arc(x, y, f.r, 0, 6.2832);
    }
    g.fill();
  };

  // ---------- sound bar (games): loudness above the room + the line a sound must reach ----------
  var mBox = document.getElementById('meterbox'), mEl = document.getElementById('meter');
  var mCover = document.getElementById('mcover'), mPeak = document.getElementById('mpeak');
  var mLine = document.getElementById('mline'), mIcon = mLine.querySelector('span');
  var mShown = false, mv = -1, mp = 0, mpv = -1, mlv = -1, mHitT = 0;
  D.meter = {
    show: function (on, icon) {
      mShown = !!on; mBox.classList.toggle('hidden', !on);
      if (icon && mIcon.textContent !== icon) mIcon.textContent = icon;
      mv = mpv = mlv = -1; mp = 0;
    },
    hit: function () { mHitT = 0.18; mEl.classList.add('hit'); },
    update: function (dt) {
      if (!mShown) return;
      var v = S.meter;
      mp = Math.max(v, mp - dt * 0.45);
      if (Math.abs(v - mv) > 0.008) { mv = v; mCover.style.transform = 'translateY(' + (-v * 100).toFixed(1) + '%)'; }
      if (Math.abs(mp - mpv) > 0.008) { mpv = mp; mPeak.style.transform = 'translateY(' + ((1 - mp) * 100).toFixed(1) + '%)'; }
      if (S.line !== mlv) { mlv = S.line; mLine.style.transform = 'translateY(' + ((1 - mlv) * 100).toFixed(1) + '%)'; }
      if (mHitT > 0) { mHitT -= dt; if (mHitT <= 0) mEl.classList.remove('hit'); }
      mBox.classList.toggle('off', S.mic !== 'on');
    }
  };

  // ---------- "clap!" hint ----------
  var cue = document.getElementById('cue');
  D.cue = function (x, y, icon) {
    if (x === undefined) { cue.classList.add('hidden'); return; }
    var want = icon || '👏';
    if (cue.textContent !== want) cue.textContent = want;
    cue.style.left = Math.round(x) + 'px'; cue.style.top = Math.round(y) + 'px';
    cue.classList.remove('hidden');
  };
})();
