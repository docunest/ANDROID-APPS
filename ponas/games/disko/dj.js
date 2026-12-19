/* Disko DJ — the child builds his own track. 8 round slots on the screen; tap one = that sound on/off.
 * A strip at the bottom holds the other 24 sound blocks: tap one to hear it, pull it up (or hold it)
 * and drop it on a slot to swap it in. Slots can be dragged onto each other (swap) or back into the
 * strip (empty slot). Every sound sends a ring out of its slot when it plays, and two dancers move
 * with the music: a robot (arms = bass, head = mids, eyes = highs, jumps when many sounds play) and
 * a caterpillar whose every segment follows its own frequency band. Saved as disko:dj. */
(function () {
  'use strict';
  var D = window.Disko, S = window.DiskoSound, M = window.DiskoMusic, P = window.Ponas;
  var TAU = Math.PI * 2, NS = 8;
  var padsEl = document.getElementById('pads'), bankEl = document.getElementById('bank'), ghost = document.getElementById('ghost');
  var BY = {}; M.INST.forEach(function (x) { BY[x.id] = x; });
  var DEF = ['kick', 'clap', 'hat', 'bass', 'chords', 'melody', 'jingle', 'frog'];

  var st = P.load('dj', null);
  if (!st || !st.slots || st.slots.length !== NS || !st.on) st = { slots: DEF.slice(), on: [1, 1, 1, 1, 1, 1, 0, 0] };
  var seen = {};
  st.slots = st.slots.map(function (id) { if (!BY[id] || seen[id]) return null; seen[id] = 1; return id; });

  var padEls = [], rings = [], hue = 0, lastStep = -1, centers = [], padR = 40, areaA, areaB, mid = { x: 0, y: 0 };
  var jump = 0, jumpV = 0, shown = false;

  function save() { P.save('dj', st); }
  function apply() {
    M.reset();
    st.slots.forEach(function (id, i) { if (id && st.on[i]) M.layers[id] = true; });
  }

  // ---------- slots and strip ----------
  function renderPads() {
    for (var i = 0; i < NS; i++) {
      var e = padEls[i], id = st.slots[i];
      e.classList.toggle('empty', !id);
      e.classList.toggle('on', !!id && !!st.on[i]);
      e.style.setProperty('--c', id ? BY[id].color : '#ffffff');
      e.textContent = id ? BY[id].icon : '+';
    }
  }
  function renderBank() {
    var keep = bankEl.scrollLeft;
    bankEl.innerHTML = '';
    M.INST.forEach(function (x) {
      if (st.slots.indexOf(x.id) >= 0) return;
      var b = document.createElement('div');
      b.className = 'blk'; b.style.setProperty('--c', x.color); b.textContent = x.icon;
      b.addEventListener('pointerdown', function (e) { grab(e, x.id, 'bank', b); });
      bankEl.appendChild(b);
    });
    bankEl.scrollLeft = keep;
  }
  function build() {
    padsEl.innerHTML = ''; padEls = [];
    for (var i = 0; i < NS; i++) {
      var e = document.createElement('div');
      e.className = 'pad';
      (function (k, el) {
        el.addEventListener('pointerdown', function (ev) {
          ev.preventDefault();
          if (st.slots[k]) grab(ev, st.slots[k], k, el);
        });
      })(i, e);
      padsEl.appendChild(e); padEls.push(e);
    }
    renderPads(); renderBank();
  }

  // ---------- drag and drop ----------
  var drag = null, rects = [];
  function grab(e, id, from, el) {
    e.stopPropagation();
    if (P.paused || drag) return;
    rects = padEls.map(function (p) { return p.getBoundingClientRect(); });
    drag = { id: id, from: from, el: el, x0: e.clientX, y0: e.clientY, x: e.clientX, y: e.clientY, started: false, pid: e.pointerId };
    if (from === 'bank') drag.timer = setTimeout(function () { if (drag && !drag.started) startDrag(); }, 320);
  }
  function startDrag() {
    drag.started = true; clearTimeout(drag.timer);
    var x = BY[drag.id];
    ghost.textContent = x.icon; ghost.style.background = x.color;
    ghost.classList.remove('hidden');
    drag.el.classList.add('lift');
    moveGhost();
    if (drag.from === 'bank') M.preview(drag.id);
  }
  function targetAt(x, y) {
    for (var i = 0; i < rects.length; i++) {
      var r = rects[i];
      if (x >= r.left - 12 && x <= r.right + 12 && y >= r.top - 12 && y <= r.bottom + 12) return i;
    }
    var b = bankEl.getBoundingClientRect();
    if (x >= b.left && x <= b.right && y >= b.top - 10 && y <= b.bottom + 10) return 'bank';
    return null;
  }
  function moveGhost() {
    ghost.style.transform = 'translate(' + Math.round(drag.x) + 'px,' + Math.round(drag.y) + 'px)';
    var t = targetAt(drag.x, drag.y);
    for (var i = 0; i < NS; i++) padEls[i].classList.toggle('target', t === i && drag.from !== i);
    bankEl.classList.toggle('target', t === 'bank' && drag.from !== 'bank');
  }
  function endDrag() {
    if (!drag) return;
    clearTimeout(drag.timer);
    drag.el.classList.remove('lift');
    ghost.classList.add('hidden');
    padEls.forEach(function (p) { p.classList.remove('target'); });
    bankEl.classList.remove('target');
    drag = null;
  }
  window.addEventListener('pointermove', function (e) {
    if (!drag || e.pointerId !== drag.pid) return;
    drag.x = e.clientX; drag.y = e.clientY;
    if (!drag.started) {
      var dx = Math.abs(drag.x - drag.x0), dy = Math.abs(drag.y - drag.y0);
      if (drag.from === 'bank') {
        if (dy > 10 && dy > dx) startDrag();
        else if (dx > 12) { endDrag(); return; }      // sideways: the strip scrolls
      } else if (dx + dy > 14) startDrag();
    }
    if (drag && drag.started) { e.preventDefault(); moveGhost(); }
  }, { passive: false });
  window.addEventListener('pointerup', function (e) {
    if (!drag || e.pointerId !== drag.pid) return;
    var d = drag;
    if (d.started) drop(d, targetAt(d.x, d.y));
    else if (d.from === 'bank') { M.preview(d.id); bounce(d.el); }
    else toggle(d.from);
    endDrag();
  });
  window.addEventListener('pointercancel', function (e) { if (drag && e.pointerId === drag.pid) endDrag(); });

  function bounce(el) { el.classList.remove('boing'); void el.offsetWidth; el.classList.add('boing'); }
  function toggle(i) {
    st.on[i] = st.on[i] ? 0 : 1;
    if (st.on[i] && st.slots[i] === 'jingle') M.xmas(true);
    apply(); renderPads(); save();
    if (st.on[i]) burst(i);
  }
  function drop(d, t) {
    if (t === null || t === d.from) return;
    if (typeof t === 'number') {
      if (d.from === 'bank') { st.slots[t] = d.id; st.on[t] = 1; }
      else {
        var a = st.slots[t], ao = st.on[t];
        st.slots[t] = st.slots[d.from]; st.on[t] = st.on[d.from];
        st.slots[d.from] = a; st.on[d.from] = a ? ao : 0;
      }
      if (st.slots[t] === 'jingle' && st.on[t]) M.xmas(true);
      burst(t); P.tone(880, { dur: 0.08, vol: 0.12 }); P.tone(1175, { delay: 0.07, dur: 0.12, vol: 0.12 });
    } else if (t === 'bank' && d.from !== 'bank') {
      st.slots[d.from] = null; st.on[d.from] = 0;
      P.tone(520, { dur: 0.08, vol: 0.1 }); P.tone(390, { delay: 0.07, dur: 0.1, vol: 0.1 });
    } else return;
    apply(); renderPads(); renderBank(); save();
  }

  // ---------- rings ----------
  function burst(i) {
    var c = centers[i]; if (!c) return;
    var col = BY[st.slots[i]] ? BY[st.slots[i]].color : '#fff';
    for (var k = 0; k < 2; k++) rings.push({ x: c.x, y: c.y, r: padR * (0.6 + k * 0.25), max: padR * 3.2, c: col, w: 7, v: padR * 3 });
  }
  function ring(i) {
    var c = centers[i]; if (!c || rings.length > 40) return;
    rings.push({ x: c.x, y: c.y, r: padR * 0.9, max: padR * 2.3, c: BY[st.slots[i]].color, w: 5, v: padR * 3.2 });
  }

  // ---------- layout: pad centres and the two dancer areas ----------
  function layout() {
    if (!shown) return;
    var pr = padsEl.getBoundingClientRect();
    centers = padEls.map(function (p) { var r = p.getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; });
    padR = padEls[0] ? padEls[0].getBoundingClientRect().width / 2 : 40;
    var first = padEls[0].getBoundingClientRect(), last = padEls[NS - 1].getBoundingClientRect();
    var L = first.left, R = last.right, T = first.top, B = last.bottom;
    mid = { x: (L + R) / 2, y: (T + B) / 2 };
    var bank = bankEl.getBoundingClientRect();
    if (D.portrait) {
      var y0 = D.T + 2, y1 = T - 8;
      areaA = { x0: 6, x1: D.W / 2, y0: y0, y1: y1 };
      areaB = { x0: D.W / 2, x1: D.W - 6, y0: y0, y1: y1 };
    } else {
      areaA = { x0: 4, x1: L - 8, y0: D.T + 4, y1: bank.top - 6 };
      areaB = { x0: R + 8, x1: D.W - 4, y0: D.T + 4, y1: bank.top - 6 };
    }
    void pr;
  }

  // ---------- dancers ----------
  function robot(g, a, t, en) {
    var w = a.x1 - a.x0, h = a.y1 - a.y0;
    if (w < 40 || h < 60) return;
    var s = Math.min(w / 150, h / 215), cx = (a.x0 + a.x1) / 2, base = a.y1 - 2 - jump * s;
    var bob = Math.sin(S.phase * Math.PI) * (2 + 12 * en) * s;
    var hip = base - 48 * s, by = hip - 62 * s + bob * 0.4, sh = by + 12 * s;
    g.lineCap = 'round';
    // legs: step with the beat, wider when it's busy
    var step = Math.sin(S.phase * TAU) * 0.35 * en;
    g.strokeStyle = '#90A4AE'; g.lineWidth = 11 * s;
    g.beginPath(); g.moveTo(cx - 12 * s, hip + bob * 0.3); g.lineTo(cx - (16 + 14 * en) * s + step * 30 * s, base); g.stroke();
    g.beginPath(); g.moveTo(cx + 12 * s, hip + bob * 0.3); g.lineTo(cx + (16 + 14 * en) * s + step * 30 * s, base); g.stroke();
    // arms: left follows the bass (kick, bass, boom), right the mids (chords, melody, voices)
    var amp = 0.35 + en;
    var aL = 1.1 - S.bass * 2.3 * amp + Math.sin(t * 3.1) * 0.25 * en;
    var aR = 1.1 - S.mid * 2.3 * amp + Math.sin(t * 3.7 + 1) * 0.25 * en;
    var ax = 34 * s, al = 52 * s;
    var lx = cx - ax - Math.cos(aL) * al, ly = sh + Math.sin(aL) * al;
    var rx = cx + ax + Math.cos(aR) * al, ry = sh + Math.sin(aR) * al;
    g.strokeStyle = '#B0BEC5'; g.lineWidth = 10 * s;
    g.beginPath(); g.moveTo(cx - ax, sh); g.lineTo(lx, ly); g.stroke();
    g.beginPath(); g.moveTo(cx + ax, sh); g.lineTo(rx, ry); g.stroke();
    D.circle(g, lx, ly, 8 * s, '#FFC400'); D.circle(g, rx, ry, 8 * s, '#FFC400');
    // body with a little equalizer on the chest
    D.rr(g, cx - 38 * s, by, 76 * s, 70 * s, 14 * s); g.fillStyle = D.hsl(hue, 70, 55); g.fill();
    D.rr(g, cx - 22 * s, by + 14 * s, 44 * s, 40 * s, 7 * s); g.fillStyle = '#263238'; g.fill();
    for (var i = 0; i < 4; i++) {
      var v = S.bands[i * 4 + 1];
      g.fillStyle = D.PARTY[i]; g.fillRect(cx - 18 * s + i * 9.5 * s, by + 50 * s - v * 32 * s, 7 * s, v * 32 * s);
    }
    // head: bobs and tilts with the mids, eyes glow with the highs
    var hy = by - 50 * s + bob * 0.2 - S.mid * 6 * en * s, tilt = Math.sin(S.phase * TAU) * 0.28 * en;
    g.save(); g.translate(cx, hy + 22 * s); g.rotate(tilt);
    D.rr(g, -30 * s, -24 * s, 60 * s, 46 * s, 12 * s); g.fillStyle = '#CFD8DC'; g.fill();
    var blink = (t % 3.3) < 0.12, er = blink ? 2 * s : (6 + S.high * 5) * s;
    D.circle(g, -12 * s, -5 * s, er, S.high > 0.55 ? '#FFFFFF' : '#00E5FF');
    D.circle(g, 12 * s, -5 * s, er, S.high > 0.55 ? '#FFFFFF' : '#00E5FF');
    g.strokeStyle = '#37474F'; g.lineWidth = 3.5 * s;
    g.beginPath(); g.arc(0, 6 * s, (7 + en * 5) * s, 0.2, Math.PI - 0.2); g.stroke();
    g.beginPath(); g.moveTo(0, -24 * s); g.lineTo(0, -36 * s - S.high * 6 * s); g.stroke();
    D.circle(g, 0, -40 * s - S.high * 6 * s, 6 * s, S.phase < 0.25 ? '#FF1744' : '#880E4F');
    g.restore();
  }
  function caterpillar(g, a, t, en) {
    var w = a.x1 - a.x0, h = a.y1 - a.y0;
    if (w < 40 || h < 60) return;
    var n = 6, r = Math.min(w * 0.2, h / (n * 1.55 + 1.2)), cx = (a.x0 + a.x1) / 2, y = a.y1 - r * 0.9;
    var pts = [];
    for (var k = 0; k < n; k++) {
      // each segment has its own band: bottom = low notes, top = high notes
      var v = S.bands[1 + k * 2 + (k > 3 ? 1 : 0)];
      var sway = Math.sin(t * 2.6 + k * 0.7) * r * 0.25 * (0.3 + en) + (k % 2 ? 1 : -1) * v * r * 0.9 * (0.4 + en);
      pts.push({ x: cx + sway, y: y, r: r * (0.92 + v * 0.3), v: v });
      y -= r * (1.45 - v * 0.25 * en);
    }
    // feet
    g.strokeStyle = '#5D4037'; g.lineWidth = Math.max(2, r * 0.18); g.lineCap = 'round';
    for (k = 0; k < 2; k++) {
      var p = pts[k], kick = Math.sin(S.phase * TAU + k) * r * 0.4 * en;
      g.beginPath(); g.moveTo(p.x - r * 0.5, p.y + r * 0.5); g.lineTo(p.x - r * 0.75 - kick, p.y + r * 1.05); g.stroke();
      g.beginPath(); g.moveTo(p.x + r * 0.5, p.y + r * 0.5); g.lineTo(p.x + r * 0.75 + kick, p.y + r * 1.05); g.stroke();
    }
    for (k = 0; k < n; k++) {
      var q = pts[k];
      D.circle(g, q.x, q.y, q.r, D.hsl(hue + 120 + k * 28, 80, 50 + q.v * 18));
      D.circle(g, q.x - q.r * 0.3, q.y - q.r * 0.3, q.r * 0.25, 'rgba(255,255,255,.35)');
    }
    // head on top: antennae bounce with the highs
    var hd = pts[n - 1], hr = hd.r * 1.15, ant = S.high * r * 0.8 * (0.4 + en);
    D.circle(g, hd.x, hd.y - hr * 0.15, hr, D.hsl(hue + 60, 85, 58));
    g.strokeStyle = '#3E2723'; g.lineWidth = Math.max(2, r * 0.12);
    g.beginPath(); g.moveTo(hd.x - hr * 0.4, hd.y - hr * 0.9); g.lineTo(hd.x - hr * 0.8, hd.y - hr * 1.7 - ant); g.stroke();
    g.beginPath(); g.moveTo(hd.x + hr * 0.4, hd.y - hr * 0.9); g.lineTo(hd.x + hr * 0.8, hd.y - hr * 1.7 - ant); g.stroke();
    D.circle(g, hd.x - hr * 0.8, hd.y - hr * 1.7 - ant, r * 0.2, '#FF4081');
    D.circle(g, hd.x + hr * 0.8, hd.y - hr * 1.7 - ant, r * 0.2, '#FF4081');
    D.circle(g, hd.x - hr * 0.35, hd.y - hr * 0.25, hr * 0.22, '#fff'); D.circle(g, hd.x + hr * 0.35, hd.y - hr * 0.25, hr * 0.22, '#fff');
    D.circle(g, hd.x - hr * 0.32, hd.y - hr * 0.2, hr * 0.1, '#000'); D.circle(g, hd.x + hr * 0.38, hd.y - hr * 0.2, hr * 0.1, '#000');
    g.strokeStyle = '#3E2723'; g.beginPath(); g.arc(hd.x, hd.y + hr * 0.15, hr * (0.25 + en * 0.15), 0.2, Math.PI - 0.2); g.stroke();
  }

  D.add({
    id: 'dj', icon: '🎧', color: '#FF6D00', music: true,
    enter: function () {
      if (!padEls.length) build();
      shown = true;
      padsEl.classList.remove('hidden'); bankEl.classList.remove('hidden');
      apply(); renderPads(); rings = []; lastStep = -1; jump = 0; jumpV = 0;
      layout();
    },
    resize: function () { layout(); },
    leave: function () { shown = false; endDrag(); padsEl.classList.add('hidden'); bankEl.classList.add('hidden'); },
    frame: function (g, dt, t) {
      if (!centers.length || !areaA) layout();
      var nOn = 0; for (var i = 0; i < NS; i++) if (st.slots[i] && st.on[i]) nOn++;
      // more sounds + louder = more movement
      var en = Math.min(1, nOn / 6 * 0.55 + S.level * 0.6);
      hue += dt * (20 + en * 50);
      g.fillStyle = '#100828'; g.fillRect(0, 0, D.W, D.H);
      if (S.beat && nOn) rings.push({ x: mid.x, y: mid.y, r: padR, max: Math.max(D.W, D.H), c: D.hsl(hue, 100, 60), w: 10, v: 380 });
      // each sound sends a ring out of its own slot when it plays
      var stp = M.step();
      if (stp !== lastStep) {
        lastStep = stp;
        for (i = 0; i < NS; i++) {
          var id = st.slots[i], hit = !!id && !!st.on[i] && M.hits(id, stp);
          padEls[i].classList.toggle('hit', hit);
          if (hit) ring(i);
        }
      }
      for (i = rings.length - 1; i >= 0; i--) {
        var r = rings[i]; r.r += dt * r.v;
        if (r.r > r.max) { rings.splice(i, 1); continue; }
        g.strokeStyle = r.c; g.lineWidth = r.w; g.globalAlpha = Math.max(0, 1 - r.r / r.max) * 0.9;
        g.beginPath(); g.arc(r.x, r.y, r.r, 0, TAU); g.stroke();
      }
      g.globalAlpha = 1;
      // the robot jumps on the beat when the track is busy
      if (S.beat && en > 0.55 && jump <= 0) jumpV = 140 + 120 * en;
      jumpV -= 900 * dt; jump = Math.max(0, jump + jumpV * dt); if (jump <= 0) jumpV = Math.max(0, jumpV);
      if (areaA) { robot(g, areaA, t, en); caterpillar(g, areaB, t, en); }
    }
  });
})();
