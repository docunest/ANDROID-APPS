/* Disko: menu, frame loop, buttons, microphone vs. built-in music. */
(function () {
  'use strict';
  var P = window.Ponas, S = window.DiskoSound, M = window.DiskoMusic, D = window.Disko;
  var menu = document.getElementById('menu'), home = document.getElementById('home');
  var src = document.getElementById('src'), srcIcon = src.querySelector('span'), srcRing = src.querySelector('b');
  var starsEl = document.getElementById('stars');
  var cur = null, raf = 0, last = 0, slow = 0, menuDots = null, ringN = 0;
  var FPS = 30;
  var dec = new Date().getMonth() === 11 || new Date().getMonth() === 0 && new Date().getDate() <= 6;
  var wantSource = P.load('source', 'mic');

  // ---------- menu ----------
  function buildMenu() {
    menu.innerHTML = '';
    // Christmas modes first in December.
    var list = D.modes.slice().sort(function (a, b) { return dec ? (b.xmas ? 1 : 0) - (a.xmas ? 1 : 0) : 0; });
    list.forEach(function (m) {
      var t = document.createElement('div');
      t.className = 'tile' + (m.xmas ? ' xmas' : '') + (m.game ? ' game' : '');
      t.style.background = m.color;
      if (m.icon === 'eq') t.innerHTML = '<div class="eq"><i style="height:40%"></i><i style="height:80%"></i><i style="height:100%"></i><i style="height:60%"></i><i style="height:30%"></i></div>';
      else t.textContent = m.icon;
      t.addEventListener('pointerdown', function (e) {
        e.preventDefault(); e.stopPropagation();
        if (!P.paused) open(m);
      });
      menu.appendChild(t);
    });
  }

  function open(m) {
    if (cur && cur.leave) cur.leave();
    cur = m;
    P.save('mode', m ? m.id : null);
    D.clearParticles(); D.cue();
    menu.classList.toggle('hidden', !!m);
    home.classList.toggle('hidden', !m);
    starsEl.classList.toggle('hidden', !(m && m.game));
    if (m && m.game) D.drawStars();
    // Visualizers: the button switches between the microphone and our own music. Games listen to the mic.
    src.classList.toggle('hidden', !m || m.game || m.music);
    if (m && m.music) { M.layers.jingle = false; M.start(); S.source = 'music'; }
    else if (m && !m.game) setSource(wantSource === 'music' || S.mic === 'denied' ? 'music' : 'mic', m);
    else { M.stop(); S.source = 'mic'; }
    if (m && m.enter) m.enter();
    if (P.started && (S.mic === 'off') && (!m || m.game || S.source === 'mic')) S.startMic(micReady);
    if (m && m.game) P.tone(660, { dur: 0.1, vol: 0.12 });
  }

  function setSource(which, m) {
    m = m || cur;
    S.source = which;
    if (which === 'music') {
      M.xmas(!!(m && m.xmas)); M.layers.melody = !(m && m.xmas);
      M.layers.kick = M.layers.clap = M.layers.hat = M.layers.bass = M.layers.chords = true;
      M.start();
      srcIcon.textContent = '🎵';
    } else {
      M.stop();
      srcIcon.textContent = '🎤';
    }
  }

  function micReady(ok) {
    // No microphone (old app, or not allowed): visualizers play our own music instead.
    if (!ok && cur && !cur.game && !cur.music && S.source === 'mic') setSource('music');
  }

  src.addEventListener('pointerdown', function (e) {
    e.preventDefault(); e.stopPropagation();
    if (P.paused || !cur) return;
    if (S.source === 'mic') { wantSource = 'music'; setSource('music'); }
    else {
      wantSource = 'mic'; setSource('mic');
      if (S.mic !== 'on') S.startMic(function (ok) { if (!ok) { wantSource = 'music'; setSource('music'); } });
    }
    P.save('source', wantSource);
  });
  home.addEventListener('pointerdown', function (e) {
    e.preventDefault(); e.stopPropagation();
    if (!P.paused) open(null);
  });

  // ---------- taps: a tap is a clap (and a beat) ----------
  var tapEl = document.getElementById('tap');
  tapEl.addEventListener('pointerdown', function (e) {
    e.preventDefault();
    if (P.paused || !P.started || !cur) return;
    if (cur.down) cur.down(e.clientX, e.clientY);
    else S.tap();
  });
  function up() { if (cur && cur.up) cur.up(); }
  tapEl.addEventListener('pointerup', up);
  tapEl.addEventListener('pointercancel', up);
  tapEl.addEventListener('pointerleave', up);

  // ---------- menu background: soft dots that bounce with the sound ----------
  function drawMenuBg(g, dt, t) {
    if (!menuDots) { menuDots = []; for (var i = 0; i < 14; i++) menuDots.push({ x: Math.random(), y: Math.random(), r: D.rand(10, 40), h: Math.random() * 360 }); }
    g.fillStyle = '#120A2A'; g.fillRect(0, 0, D.W, D.H);
    for (var k = 0; k < menuDots.length; k++) {
      var d = menuDots[k];
      d.y -= dt * 0.03; if (d.y < -0.1) d.y = 1.1;
      D.circle(g, d.x * D.W, d.y * D.H, d.r * (1 + S.bands[k] * 0.8), D.hsl(d.h + t * 20, 80, 55, 0.35));
    }
  }

  // ---------- frame loop (30 fps, lower resolution if the tablet is slow) ----------
  function frame(ts) {
    raf = requestAnimationFrame(frame);
    if (P.paused) return;
    if (ts - last < 1000 / FPS - 3) return;
    var dt = Math.min(0.1, (ts - last) / 1000 || 0.033);
    last = ts;
    var t0 = performance.now();
    S.update(ts);
    if (S.clap && cur && cur.clap) cur.clap();
    var g = D.g;
    if (cur) cur.frame(g, dt, ts / 1000); else drawMenuBg(g, dt, ts / 1000);
    D.drawParticles(g, dt);
    if (++ringN % 2 === 0 && !src.classList.contains('hidden')) srcRing.style.transform = 'scale(' + S.level.toFixed(2) + ')';
    var spent = performance.now() - t0;
    slow = slow * 0.95 + (spent > 24 ? 1 : 0) * 0.05;
    if (slow > 0.6 && D.q > 0.6) { D.q = Math.max(0.6, D.q - 0.25); slow = 0; resize(); }
  }
  function resize() {
    D.resize();
    if (cur && cur.resize) cur.resize();
  }
  P.onResize(function () { resize(); });

  P.onStart(function () {
    var saved = P.load('mode', null);
    var m = D.modes.filter(function (x) { return x.id === saved; })[0] || null;
    open(m);
    S.startMic(micReady);
    last = 0; cancelAnimationFrame(raf); raf = requestAnimationFrame(frame);
  });
  P.onPause(function () { cancelAnimationFrame(raf); raf = 0; S.stopMic(); D.cue(); if (cur && cur.up) cur.up(); });
  P.onResume(function () {
    if (!cur || cur.game || S.source === 'mic') S.startMic(micReady);
    last = 0; cancelAnimationFrame(raf); raf = requestAnimationFrame(frame);
  });

  buildMenu();
  D.resize();
  drawMenuBg(D.g, 0, 0);
})();
