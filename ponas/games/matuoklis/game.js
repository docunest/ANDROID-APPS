/*
 * Matuoklis — measuring tools (adult tool, Lithuanian labels; the kid may play with "Ore" too).
 *  📏 Liniuotė: on-screen ruler with two draggable marks; calibrated once with a bank card
 *     (85.60 mm), stored as CSS px per mm.
 *  ◎ Gulsčiukas: bubble level. Screen up = round bubble (two axes); standing on an edge = line
 *     level that shows the deviation from the nearest horizontal/vertical. "Nulis" measures relative
 *     to the current position, "Kalibruoti" removes the device's own offset (two readings, turned 180°).
 *  ✋ Ore: draw in the air by moving the device (track.js). Tiesė = distance start→end; Plokščia =
 *     outline on a horizontal plane (table, couch from above); Vertikali = outline on a wall plane;
 *     3D = path in space. Stop ~½ s at the start and at every corner.
 * Sensors: devicemotion (acceleration, accelerationIncludingGravity, rotationRate) and
 * deviceorientation (alpha/beta/gamma). iOS asks for permission on a real tap.
 */
(function () {
  'use strict';
  var P = window.Ponas, M = window.MTrack;
  var $ = function (id) { return document.getElementById(id); };
  var R2D = 180 / Math.PI;
  var timers = [];
  function later(fn, ms) { var t = setTimeout(fn, ms); timers.push(t); return t; }

  // ---------- tabs ----------
  var mode = P.load('mode', 'ruler');
  if (['ruler', 'level', 'air'].indexOf(mode) < 0) mode = 'ruler';
  var tabBtns = document.querySelectorAll('#tabs button');
  function setMode(m) {
    mode = m; P.save('mode', m);
    for (var i = 0; i < tabBtns.length; i++) tabBtns[i].classList.toggle('on', tabBtns[i].dataset.m === m);
    ['ruler', 'level', 'air'].forEach(function (id) { $(id).classList.toggle('on', id === m); });
    if (m === 'ruler') hidePerm(); else if (!gotMotion) later(checkSensor, 1200);
    resizeAll();
  }
  for (var ti = 0; ti < tabBtns.length; ti++) {
    tabBtns[ti].addEventListener('pointerdown', function (e) {
      e.preventDefault(); if (P.paused) return;
      setMode(this.dataset.m); P.tone(660, { dur: 0.05, vol: 0.2 });
    });
  }
  function tap(el, fn) {
    el.addEventListener('pointerdown', function (e) { e.preventDefault(); if (!P.paused) fn.call(this, e); });
  }

  // ---------- canvas helper ----------
  function fit(cv) {
    var r = cv.getBoundingClientRect(), d = Math.min(window.devicePixelRatio || 1, 2);
    var w = Math.max(1, Math.round(r.width)), h = Math.max(1, Math.round(r.height));
    if (cv.width !== Math.round(w * d) || cv.height !== Math.round(h * d)) {
      cv.width = Math.round(w * d); cv.height = Math.round(h * d);
    }
    var c = cv.getContext('2d'); c.setTransform(d, 0, 0, d, 0, 0);
    return { c: c, w: w, h: h };
  }
  function resizeAll() { drawRuler(); drawCal(); drawLevel(); drawAir(); }
  P.onResize(function () { later(resizeAll, 50); });
  window.addEventListener('resize', function () { later(resizeAll, 50); });

  // =====================================================================
  // 📏 Ruler
  // =====================================================================
  var CARD = 85.60;   // mm, ID-1 card long side
  function defaultPpm() {
    if (P.inApp) return 4.18;                          // 7" tablet, ~640 CSS px wide
    if (/iPhone|iPod/.test(navigator.userAgent)) return 6.42;
    if (/Android/.test(navigator.userAgent)) return 6.0;
    return 3.78;                                       // CSS reference pixel on desktop
  }
  var ppm = P.load('ppm', null);
  var calibrated = ppm != null;
  if (!calibrated) ppm = defaultPpm();
  var marks = [0, 50];       // mm from the ruler zero
  var rDrag = -1;
  function rulerGeom(w, h) {  // landscape: along the bottom edge; portrait: along the left edge
    var horiz = w >= h;
    return { horiz: horiz, len: horiz ? w : h, x0: horiz ? 6 : 0, y0: horiz ? h : 6 };
  }
  function drawRuler() {
    if (mode !== 'ruler') return;
    var f = fit($('rc')), c = f.c, w = f.w, h = f.h, g = rulerGeom(w, h);
    c.clearRect(0, 0, w, h);
    var maxMm = Math.floor((g.len - 12) / ppm);
    // ruler body
    c.fillStyle = '#FFF8E1';
    if (g.horiz) c.fillRect(0, h - 64, w, 64); else c.fillRect(0, 0, 64, h);
    c.strokeStyle = '#37474F'; c.fillStyle = '#37474F'; c.lineWidth = 1;
    c.font = 'bold 13px sans-serif'; c.textAlign = 'center'; c.textBaseline = 'middle';
    c.beginPath();
    for (var mm = 0; mm <= maxMm; mm++) {
      var L = mm % 10 === 0 ? 26 : mm % 5 === 0 ? 17 : 10, p = 6 + mm * ppm;
      if (g.horiz) { c.moveTo(p + 0.5, h); c.lineTo(p + 0.5, h - L); }
      else { c.moveTo(0, p + 0.5); c.lineTo(L, p + 0.5); }
    }
    c.stroke();
    for (var cm = 0; cm * 10 <= maxMm; cm++) {
      var q = 6 + cm * 10 * ppm;
      if (g.horiz) c.fillText(String(cm), q, h - 38); else c.fillText(String(cm), 40, q);
    }
    // marks
    marks.forEach(function (m, i) {
      var p = 6 + m * ppm;
      c.strokeStyle = i ? '#E53935' : '#1E88E5'; c.lineWidth = 2;
      c.beginPath();
      if (g.horiz) { c.moveTo(p, 0); c.lineTo(p, h); } else { c.moveTo(0, p); c.lineTo(w, p); }
      c.stroke();
      c.fillStyle = c.strokeStyle;
      c.beginPath();
      if (g.horiz) c.arc(p, 30, 14, 0, 7); else c.arc(w - 30, p, 14, 0, 7);
      c.fill();
    });
    var d = Math.abs(marks[1] - marks[0]);
    $('rMm').textContent = (Math.round(d * 2) / 2).toString().replace('.', ',') + ' mm';
    $('rCm').textContent = (d / 10).toFixed(1).replace('.', ',') + ' cm';
    $('rBadge').textContent = calibrated ? '' : 'Nekalibruota: spauskite „Kalibruoti“';
  }
  function rulerMm(e) {
    var r = $('rc').getBoundingClientRect(), g = rulerGeom(r.width, r.height);
    var p = g.horiz ? e.clientX - r.left : e.clientY - r.top;
    var maxMm = Math.floor((g.len - 12) / ppm);
    return Math.max(0, Math.min(maxMm, Math.round((p - 6) / ppm * 2) / 2));
  }
  $('rc').addEventListener('pointerdown', function (e) {
    e.preventDefault(); if (P.paused) return;
    var mm = rulerMm(e);
    rDrag = Math.abs(mm - marks[0]) <= Math.abs(mm - marks[1]) ? 0 : 1;
    marks[rDrag] = mm; drawRuler();
    try { this.setPointerCapture(e.pointerId); } catch (x) { /* old WebView */ }
  });
  $('rc').addEventListener('pointermove', function (e) {
    if (rDrag < 0) return; marks[rDrag] = rulerMm(e); drawRuler();
  });
  ['pointerup', 'pointercancel'].forEach(function (ev) { $('rc').addEventListener(ev, function () { rDrag = -1; }); });

  // calibration with a bank card
  var calPpm = ppm, calDrag = false;
  function drawCal() {
    if (mode !== 'ruler' || $('rCal').classList.contains('hide')) return;
    var f = fit($('rcc')), c = f.c, w = f.w, h = f.h, horiz = w >= h;
    c.clearRect(0, 0, w, h);
    var L = CARD * calPpm, S = 53.98 * calPpm;
    c.fillStyle = '#BBDEFB'; c.strokeStyle = '#1565C0'; c.lineWidth = 3;
    if (horiz) { c.fillRect(6, h - S, L, S); c.beginPath(); c.moveTo(6 + L, h); c.lineTo(6 + L, h - S); c.stroke(); }
    else { c.fillRect(0, 6, S, L); c.beginPath(); c.moveTo(0, 6 + L); c.lineTo(S, 6 + L); c.stroke(); }
    c.fillStyle = '#1565C0'; c.font = 'bold 14px sans-serif'; c.textAlign = 'center';
    if (horiz) c.fillText('85,6 mm', 6 + L / 2, h - S / 2); else c.fillText('85,6 mm', S / 2, 6 + L / 2);
  }
  function calFromPointer(e) {
    var r = $('rcc').getBoundingClientRect(), horiz = r.width >= r.height;
    var p = horiz ? e.clientX - r.left : e.clientY - r.top;
    calPpm = Math.max(2, Math.min(12, (p - 6) / CARD)); drawCal();
  }
  tap($('rCalBtn'), function () { calPpm = ppm; $('rCal').classList.remove('hide'); drawCal(); });
  tap($('rMinus'), function () { calPpm *= 0.997; drawCal(); });
  tap($('rPlus'), function () { calPpm *= 1.003; drawCal(); });
  tap($('rOk'), function () {
    ppm = calPpm; calibrated = true; P.save('ppm', ppm);
    $('rCal').classList.add('hide'); drawRuler(); P.tone(880, { dur: 0.1 });
  });
  $('rcc').addEventListener('pointerdown', function (e) {
    e.preventDefault(); if (P.paused) return; calDrag = true; calFromPointer(e);
    try { this.setPointerCapture(e.pointerId); } catch (x) { /* old WebView */ }
  });
  $('rcc').addEventListener('pointermove', function (e) { if (calDrag) calFromPointer(e); });
  ['pointerup', 'pointercancel'].forEach(function (ev) { $('rcc').addEventListener(ev, function () { calDrag = false; }); });

  // =====================================================================
  // Sensors
  // =====================================================================
  var ori = null, oriT = 0;            // {a, b, g}
  var up = null;                       // smoothed up vector, device frame
  var sgn = 1, sgnVotes = 0;           // iOS used to report accelerationIncludingGravity inverted
  var gotMotion = false, hasGyro = false, lastAig = null, lastT = 0, sensT = 0;

  function onOrient(e) {
    if (e.beta == null) return;
    ori = { a: e.alpha == null ? 0 : e.alpha, b: e.beta, g: e.gamma }; oriT = e._t != null ? e._t : performance.now();
    hidePerm();
  }
  function vec(o) { return o && o.x != null ? [o.x, o.y, o.z] : null; }
  function onMotion(e) {
    var aig = vec(e.accelerationIncludingGravity);
    if (!aig) return;
    gotMotion = true; hidePerm();
    // Time step from the sensor's own interval: Safari delivers events in bursts, so arrival times
    // jitter. Re-sync with the clock if events were dropped. (_t: synthetic samples in tests)
    var wall = e._t != null ? e._t : performance.now(), now = wall;
    var iv = typeof e.interval === 'number' && e.interval > 0 ? (e.interval < 1 ? e.interval * 1000 : e.interval) : 0;
    if (iv && iv < 200 && sensT && Math.abs(sensT + iv - wall) < 250) now = sensT + iv;
    sensT = now;
    var dt = lastT ? Math.min(0.1, (now - lastT) / 1000) : 0.016; lastT = now;
    var rr = e.rotationRate && e.rotationRate.alpha != null
      ? Math.hypot(e.rotationRate.alpha, e.rotationRate.beta, e.rotationRate.gamma) : null;
    if (rr != null) hasGyro = true;
    var freshOri = ori && now - oriT < 300;
    // sign check against the orientation's own up vector, while roughly still
    var n = Math.hypot(aig[0], aig[1], aig[2]);
    if (freshOri && Math.abs(n - M.G) < 0.6 && sgnVotes < 20) {
      var u0 = M.upFromOri(ori.b, ori.g);
      var dot = (aig[0] * u0[0] + aig[1] * u0[1] + aig[2] * u0[2]) / n;
      if (Math.abs(dot) > 0.8) { sgn = dot > 0 ? 1 : -1; sgnVotes++; }
    }
    aig = [aig[0] * sgn, aig[1] * sgn, aig[2] * sgn];
    var acc = vec(e.acceleration);
    if (acc) acc = [acc[0] * sgn, acc[1] * sgn, acc[2] * sgn];
    lastAig = aig;
    // level: up vector from the orientation when we have it (smooth, gyro-fused), else from gravity
    var u = freshOri ? M.upFromOri(ori.b, ori.g) : [aig[0] / n, aig[1] / n, aig[2] / n];
    var k = 1 - Math.exp(-dt / 0.25);
    up = up ? [up[0] + k * (u[0] - up[0]), up[1] + k * (u[1] - up[1]), up[2] + k * (u[2] - up[2])] : u;
    if (rec) {
      tracker.feed({ t: now / 1000, acc: acc, aig: aig, rr: rr, ori: freshOri ? ori : null });
      if (tracker.version !== airVer) dirtyAir = true;
    }
    if (mode === 'level') dirtyLevel = true;
  }
  function listen() {
    window.addEventListener('devicemotion', onMotion);
    window.addEventListener('deviceorientation', onOrient);
  }
  var needsPerm = (typeof DeviceMotionEvent !== 'undefined' && typeof DeviceMotionEvent.requestPermission === 'function') ||
    (typeof DeviceOrientationEvent !== 'undefined' && typeof DeviceOrientationEvent.requestPermission === 'function');
  var permState = needsPerm ? 'ask' : 'none';
  function showPerm(txt, btn) {
    $('permTxt').textContent = txt; $('permBtn').style.display = btn ? '' : 'none';
    $('perm').classList.add('show');
  }
  function hidePerm() { $('perm').classList.remove('show'); }
  function requestPerm() {
    if (!needsPerm || permState === 'pending' || permState === 'granted') return;
    permState = 'pending';
    var asks = [];
    if (typeof DeviceMotionEvent !== 'undefined' && DeviceMotionEvent.requestPermission) asks.push(DeviceMotionEvent.requestPermission());
    if (typeof DeviceOrientationEvent !== 'undefined' && DeviceOrientationEvent.requestPermission) {
      asks.push(DeviceOrientationEvent.requestPermission().catch(function () { return 'granted'; }));
    }
    Promise.all(asks).then(function (r) {
      permState = r[0] === 'granted' ? 'granted' : 'denied';
      later(checkSensor, 1500);
    }).catch(function () { permState = 'ask'; });
  }
  // iOS: the prompt opens only from a real gesture (click/touchend), e.g. the ▶ start tap
  function onGesture() { if (permState === 'ask') requestPerm(); }
  document.addEventListener('touchend', onGesture, true);
  document.addEventListener('click', onGesture, true);
  $('permBtn').addEventListener('click', function () { if (permState !== 'pending') permState = 'ask'; requestPerm(); });
  // shown only in the sensor tabs, and only when no data arrives (the ruler needs no sensors)
  function checkSensor() {
    if (gotMotion || mode === 'ruler' || !P.started) { hidePerm(); return; }
    if (permState === 'denied') showPerm('Leidimas nesuteiktas. Nustatymai → Safari → „Motion & Orientation Access“, tada atidarykite iš naujo.', false);
    else if (needsPerm && permState !== 'granted') showPerm('Reikia leidimo naudoti judesio jutiklius', true);
    else showPerm('Šis įrenginys nesiunčia judesio jutiklių duomenų (kompiuteris?). Liniuotė veikia ir be jų.', false);
  }
  listen();   // harmless without permission (no events until it is granted)

  // =====================================================================
  // ◎ Level
  // =====================================================================
  var lOff = P.load('lOff', { x: 0, y: 0, e: 0 });   // device offset from calibration, degrees
  var lRel = null;                                    // relative zero {x, y} or {e}
  var lCalStep = 0, lCalFirst = null;
  var sound = P.load('snd', true), wasLevel = false, lastBeep = 0;
  var dirtyLevel = true;
  function screenAngle() {
    var a = screen.orientation && typeof screen.orientation.angle === 'number' ? screen.orientation.angle
      : (typeof window.orientation === 'number' ? window.orientation : 0);
    return ((a % 360) + 360) % 360;
  }
  function toScreen(v) {   // device frame → screen frame (x right, y up on the screen as it is now)
    var t = screenAngle() / R2D, c = Math.cos(t), s = Math.sin(t);
    return [v[0] * c - v[1] * s, v[0] * s + v[1] * c, v[2]];
  }
  function levelState() {
    if (!up) return null;
    var n = Math.hypot(up[0], up[1], up[2]) || 1, u = [up[0] / n, up[1] / n, up[2] / n];
    if (Math.abs(u[2]) > 0.75) {                     // lying flat (screen up or down)
      var zf = Math.abs(u[2]);
      var x = Math.atan2(u[0], zf) * R2D - lOff.x, y = Math.atan2(u[1], zf) * R2D - lOff.y;
      var raw = { x: x + lOff.x, y: y + lOff.y };
      if (lRel && lRel.x != null) { x -= lRel.x; y -= lRel.y; }
      return { flat: true, x: x, y: y, raw: raw };
    }
    var su = toScreen(u);
    var phi = Math.atan2(su[0], su[1]) * R2D;        // 0 = screen-up is world-up
    var dev = phi - 90 * Math.round(phi / 90);
    var rawE = dev;
    dev -= lOff.e;
    if (lRel && lRel.e != null) dev -= lRel.e;
    dev = dev - 90 * Math.round(dev / 90);
    return { flat: false, phi: phi, dev: dev, raw: { e: rawE } };
  }
  function fmt(d) { return (Math.abs(d) < 0.05 ? 0 : d).toFixed(1).replace('.', ',') + '°'; }
  function mmPerM(d) { return Math.round(Math.tan(Math.abs(d) / R2D) * 1000) + ' mm/m'; }
  function drawLevel() {
    if (mode !== 'level') return;
    var f = fit($('lc')), c = f.c, w = f.w, h = f.h;
    c.clearRect(0, 0, w, h);
    var st = levelState();
    var portrait = h > w, cx = w / 2, cy = portrait ? h / 2 - 20 : h / 2, R = Math.min(w, h) * (portrait ? 0.36 : 0.40);
    if (!st) {
      c.fillStyle = '#90A4AE'; c.font = '16px sans-serif'; c.textAlign = 'center';
      c.fillText(gotMotion ? '…' : 'Laukiama jutiklių…', cx, cy);
      $('lRead').innerHTML = ''; return;
    }
    var lvl;
    if (st.flat) {
      lvl = Math.abs(st.x) < 0.2 && Math.abs(st.y) < 0.2;
      c.fillStyle = lvl ? '#C8E6C9' : '#E8F5E9'; c.strokeStyle = '#2E7D32'; c.lineWidth = 3;
      c.beginPath(); c.arc(cx, cy, R, 0, 7); c.fill(); c.stroke();
      c.lineWidth = 1.5; c.beginPath(); c.arc(cx, cy, R * 0.2, 0, 7); c.stroke();
      c.beginPath(); c.moveTo(cx - R, cy); c.lineTo(cx + R, cy); c.moveTo(cx, cy - R); c.lineTo(cx, cy + R); c.stroke();
      // bubble goes to the high side; full scale 10°
      var s = toScreen([Math.sin(st.x / R2D), Math.sin(st.y / R2D), 0]);
      var bx = s[0] / Math.sin(10 / R2D), by = s[1] / Math.sin(10 / R2D), bl = Math.hypot(bx, by);
      if (bl > 1) { bx /= bl; by /= bl; }
      var br = R * 0.18;
      c.fillStyle = lvl ? '#43A047' : '#FFEB3B'; c.strokeStyle = '#33691E'; c.lineWidth = 2;
      c.beginPath(); c.arc(cx + bx * (R - br), cy - by * (R - br), br, 0, 7); c.fill(); c.stroke();
      var sx = toScreen([st.x, st.y, 0]);
      $('lRead').innerHTML = '<b>' + fmt(Math.hypot(st.x, st.y)) + '</b>↔ ' + fmt(sx[0]) + '<br>↕ ' + fmt(sx[1]) +
        '<br>' + mmPerM(Math.hypot(st.x, st.y)) + (lRel ? '<br><small>santykinis</small>' : '');
    } else {
      lvl = Math.abs(st.dev) < 0.2;
      // the true horizon, drawn across the screen
      c.save(); c.translate(cx, cy); c.rotate(st.phi / R2D);
      c.fillStyle = lvl ? '#C8E6C9' : '#E3F2FD';
      c.fillRect(-w, 0, 2 * w, 2 * h);
      c.strokeStyle = lvl ? '#2E7D32' : '#1565C0'; c.lineWidth = 4;
      c.beginPath(); c.moveTo(-w, 0); c.lineTo(w, 0); c.stroke();
      c.restore();
      c.strokeStyle = '#37474F'; c.lineWidth = 1; c.setLineDash([6, 6]);
      c.beginPath(); c.moveTo(0, cy); c.lineTo(w, cy); c.moveTo(cx, 0); c.lineTo(cx, h); c.stroke();
      c.setLineDash([]);
      c.fillStyle = lvl ? '#2E7D32' : '#263238'; c.font = 'bold ' + Math.round(R * 0.45) + 'px sans-serif';
      c.textAlign = 'center'; c.textBaseline = 'middle';
      c.fillText(fmt(st.dev), cx, cy - R * 0.45);
      $('lRead').innerHTML = 'Ant krašto<br>' + mmPerM(st.dev) + (lRel ? '<br><small>santykinis</small>' : '');
    }
    if (lvl && !wasLevel && sound && Date.now() - lastBeep > 800) { P.tone(1320, { dur: 0.08, vol: 0.3 }); lastBeep = Date.now(); }
    wasLevel = lvl;
    $('lMsg').textContent = lCalStep === 1 ? 'Padėkite ant lygaus paviršiaus ir spauskite „1 matavimas“.'
      : lCalStep === 2 ? 'Apsukite 180° toje pačioje vietoje ir spauskite „2 matavimas“.' : '';
  }
  tap($('lZero'), function () {
    var st = levelState(); if (!st) return;
    if (lRel) lRel = null;
    else lRel = st.flat ? { x: st.x, y: st.y } : { e: st.dev };
    this.classList.toggle('on', !!lRel); dirtyLevel = true;
  });
  tap($('lCal'), function () {
    var st = levelState();
    if (lCalStep === 0) { lCalStep = 1; this.textContent = '1 matavimas'; }
    else if (!st) { return; }
    else if (lCalStep === 1) { lCalFirst = st; lCalStep = 2; this.textContent = '2 matavimas'; P.tone(660, { dur: 0.08 }); }
    else {
      if (lCalFirst.flat !== st.flat) { lCalStep = 1; this.textContent = '1 matavimas'; P.tone(220, { dur: 0.2 }); return; }
      if (st.flat) { lOff.x = (lCalFirst.raw.x + st.raw.x) / 2; lOff.y = (lCalFirst.raw.y + st.raw.y) / 2; }
      else { lOff.e = (lCalFirst.raw.e + st.raw.e) / 2; }
      P.save('lOff', lOff); lCalStep = 0; this.textContent = 'Kalibruoti';
      P.tone(880, { dur: 0.1 }); P.tone(1175, { delay: 0.1, dur: 0.15 });
    }
    dirtyLevel = true;
  });
  function sndLabel() { $('lSnd').textContent = sound ? '🔊' : '🔇'; }
  tap($('lSnd'), function () { sound = !sound; P.save('snd', sound); sndLabel(); });
  sndLabel();

  // =====================================================================
  // ✋ Air: draw by moving the device
  // =====================================================================
  var tracker = new M.Tracker();
  var plane = P.load('plane', 'flat');
  if (['line', 'flat', 'wall', '3d'].indexOf(plane) < 0) plane = 'flat';
  var rec = false, airVer = -1, dirtyAir = true, result = null;
  var view = P.load('view3', 'free'), yaw = -35, pitch = 30, vDrag = null;
  var planeBtns = document.querySelectorAll('#aPlanes .btn'), viewBtns = document.querySelectorAll('#aViews .btn');
  var TIP = {
    line: 'Prie pradžios: ▶, palaukite. <b>Laikykite pirštą ant ekrano</b>, nešdami prie galo; ten atleiskite.',
    flat: 'Telefonas gulsčias. <b>Laikykite pirštą ant ekrano, kol judate</b>; kiekviename kampe atleiskite ir stabtelėkite.',
    wall: 'Sienos plokštumoje. <b>Laikykite pirštą ant ekrano, kol judate</b>; kampe atleiskite ir stabtelėkite.',
    '3d': 'Bet kuria kryptimi. <b>Laikykite pirštą ant ekrano, kol judate</b>; kampe atleiskite ir stabtelėkite.'
  };
  function setPlane(p) {
    plane = p; P.save('plane', p);
    for (var i = 0; i < planeBtns.length; i++) planeBtns[i].classList.toggle('on', planeBtns[i].dataset.p === p);
    $('aViews').classList.toggle('hide', p !== '3d');
    $('aNote').classList.toggle('hide', p === '3d');
    if (!rec) status();
    analyzeNow(); dirtyAir = true;
  }
  for (var pi = 0; pi < planeBtns.length; pi++) tap(planeBtns[pi], function () { setPlane(this.dataset.p); });
  function setView(v) {
    view = v; P.save('view3', v);
    if (v === 'top') { yaw = 0; pitch = 90; } else if (v === 'front') { yaw = 0; pitch = 0; }
    else if (v === 'side') { yaw = -90; pitch = 0; } else { yaw = -35; pitch = 30; }
    for (var i = 0; i < viewBtns.length; i++) viewBtns[i].classList.toggle('on', viewBtns[i].dataset.v === v);
    dirtyAir = true;
  }
  for (var vi = 0; vi < viewBtns.length; vi++) tap(viewBtns[vi], function () { setView(this.dataset.v); });

  function status(txt) {
    if (txt == null) {
      if (rec) {
        var s = tracker.state;
        txt = s === 'settle' ? '<b>Laikykite ramiai…</b>' :
          s === 'move' ? (tracker.touching ? '<b>Juda…</b> kampe atleiskite pirštą' : '<b>Juda…</b> sustokite kampe') :
          '<b>Galima judinti:</b> pirštas ant ekrano ir pirmyn. Kampų: ' + tracker.segs;
        if (tracker.longSegs) txt += '<br>⚠ Ilgas judesys be sustojimo – tikslumas mažesnis';
      } else txt = TIP[plane];
    }
    $('aStatus').innerHTML = txt;
  }
  function cm(m) { return Math.round(m * 100) + ' cm'; }
  // two versions of the drawing: raw (as integrated) and smoothed (corners kept sharp).
  // Numbers come from the smoothed one; both share one turn so they overlay exactly.
  var rawRes = null, smCorners = [0];
  function analyzeNow() {
    var pts = tracker.points();
    var pl = rec && plane === 'line' ? '3d' : plane;
    if (pts.length > 1) {
      var sm = M.smoothPath(pts, tracker.stops);
      smCorners = sm.corners;
      result = M.analyze(sm.pts, pl, sm.corners);
      rawRes = M.analyze(pts, pl, tracker.stops, result.angle);
    } else { result = null; rawRes = null; smCorners = [0]; }
    var h = '';
    if (result && !result.empty) {
      if (plane === 'line') {
        h = '<b>' + cm(result.straight) + '</b><br>horizontaliai ' + cm(result.horiz) + ', aukštis ' +
          (result.vert >= 0 ? '+' : '−') + cm(Math.abs(result.vert));
        if (tracker.segs > 1) h += '<br>kelias ' + cm(result.length);
      } else if (plane === '3d') {
        h = '<b>' + cm(result.w) + ' × ' + cm(result.d) + ' × ' + cm(result.h) + '</b><br>kelias ' + cm(result.length);
      } else {
        h = '<b>' + cm(result.w) + ' × ' + cm(result.h) + '</b><br>kontūras ' + cm(result.length);
        if (result.closed) h += '<br>plotas ' + (result.area).toFixed(2).replace('.', ',') + ' m²';
        if (!rec && result.closed) h += '<br><small>nesutapimas ' + cm(result.gap) + '</small>';
      }
      if (!rec && result.sides.length > 1 && result.sides.length <= 12) {
        h += '<br><small>kraštinės: ' + result.sides.map(function (s) { return Math.round(s.len * 100); }).join(', ') + ' cm</small>';
      }
    }
    $('aRes').innerHTML = h;
  }
  tap($('aGo'), function () {
    if (!rec) {
      if (!gotMotion) { checkSensor(); return; }
      tracker.start(); rec = true; result = null;
      $('aView').classList.add('rec');
      this.textContent = '■ Baigti'; this.classList.remove('go'); this.classList.add('stop');
      $('aNote').textContent = hasGyro ? '' : 'Be giroskopo: nesukinėkite telefono judant.';
      P.tone(523, { dur: 0.08 });
    } else {
      holdN = 0; $('aView').classList.remove('hold', 'rec');
      tracker.finish(); rec = false;
      this.textContent = '▶ Pradėti'; this.classList.remove('stop'); this.classList.add('go');
      $('aNote').textContent = 'Apytikslis matavimas (±10–20 %), tiksliau su trumpais judesiais.';
      P.tone(784, { dur: 0.1 }); P.tone(1046, { delay: 0.1, dur: 0.12 });
    }
    status(); analyzeNow(); dirtyAir = true;
  });

  // drag rotates the 3D view
  var holdN = 0;
  function holdChange(d) {
    holdN = Math.max(0, holdN + d);
    if (rec) {
      tracker.touch(holdN > 0); $('aView').classList.toggle('hold', holdN > 0);
      $('aHold').textContent = holdN > 0 ? 'Judinkite… kampe atleiskite' : '✋ Laikykite pirštą čia, kol judate';
    }
  }
  $('ac').addEventListener('pointerdown', function (e) {
    e.preventDefault();
    if (rec) { holdChange(1); return; }
    if (P.paused || plane !== '3d') return;
    vDrag = { x: e.clientX, y: e.clientY, yaw: yaw, pitch: pitch };
    try { this.setPointerCapture(e.pointerId); } catch (x) { /* old WebView */ }
  });
  $('ac').addEventListener('pointermove', function (e) {
    if (!vDrag) return;
    yaw = vDrag.yaw + (e.clientX - vDrag.x) * 0.5;
    pitch = Math.max(-89, Math.min(90, vDrag.pitch + (e.clientY - vDrag.y) * 0.5));
    view = 'free';
    for (var i = 0; i < viewBtns.length; i++) viewBtns[i].classList.toggle('on', viewBtns[i].dataset.v === 'free');
    dirtyAir = true;
  });
  ['pointerup', 'pointercancel'].forEach(function (ev) {
    $('ac').addEventListener(ev, function () { vDrag = null; if (holdN) holdChange(-1); });
  });

  function niceStep(span) {    // grid step in metres for ~6 lines
    var steps = [0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1, 2, 5];
    for (var i = 0; i < steps.length; i++) if (span / steps[i] <= 8) return steps[i];
    return 10;
  }
  function drawAir() {
    if (mode !== 'air') return;
    airVer = tracker.version;
    var f = fit($('ac')), c = f.c, w = f.w, h = f.h;
    c.clearRect(0, 0, w, h);
    if (rec) analyzeNow();
    var live = result, R2 = null;
    var P2, stops = smCorners;
    if (plane === 'flat' || plane === 'wall') { P2 = live && live.pts2; R2 = rawRes && rawRes.pts2; }
    else {
      // 3D (and line): orthographic projection, yaw around z, then pitch
      var src = live && live.pts3 ? live.pts3 : [];
      var cy = Math.cos(yaw / R2D), sy = Math.sin(yaw / R2D), cp = Math.cos(pitch / R2D), sp = Math.sin(pitch / R2D);
      var proj = function (p) {
        var x = p[0] * cy - p[1] * sy, y = p[0] * sy + p[1] * cy;
        return [x, p[2] * cp + y * sp];      // screen x, screen up
      };
      P2 = src.map(proj);
      R2 = rawRes && rawRes.pts3 ? rawRes.pts3.map(proj) : null;
      if (src.length > 1 && plane === '3d') {   // bounding box edges for depth cues
        var b = live.box, corners = [];
        for (var i = 0; i < 8; i++) corners.push(proj([i & 1 ? b.x1 : b.x0, i & 2 ? b.y1 : b.y0, i & 4 ? b.z1 : b.z0]));
        var edges = [[0, 1], [2, 3], [4, 5], [6, 7], [0, 2], [1, 3], [4, 6], [5, 7], [0, 4], [1, 5], [2, 6], [3, 7]];
      }
    }
    if (!P2 || P2.length < 2) {
      c.fillStyle = '#B0BEC5'; c.font = '15px sans-serif'; c.textAlign = 'center';
      c.fillText(rec ? '' : 'Spauskite ▶ ir judinkite telefoną', w / 2, h / 2);
      return;
    }
    var x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
    var all = P2.concat(corners || [], R2 || []);
    all.forEach(function (p) { x0 = Math.min(x0, p[0]); x1 = Math.max(x1, p[0]); y0 = Math.min(y0, p[1]); y1 = Math.max(y1, p[1]); });
    var span = Math.max(x1 - x0, y1 - y0, 0.2), pad = 34;
    var top = Math.max(pad, ($('aRes').offsetHeight || 0) + 22), bot = plane === '3d' ? 64 : 48;
    var sc = Math.min((w - 2 * pad) / Math.max(x1 - x0, 0.2), (h - top - bot) / Math.max(y1 - y0, 0.2));
    var mx = (x0 + x1) / 2, my = (y0 + y1) / 2, cy0 = top + (h - top - bot) / 2;
    var X = function (p) { return w / 2 + (p[0] - mx) * sc; }, Y = function (p) { return cy0 - (p[1] - my) * sc; };
    // grid (2D only: a 3D projection has no flat grid)
    var step = niceStep(span);
    if (plane === 'flat' || plane === 'wall') {
      c.strokeStyle = '#E0E6EC'; c.lineWidth = 1; c.beginPath();
      for (var gx = Math.floor((mx - w / 2 / sc) / step) * step; gx <= mx + w / 2 / sc; gx += step) {
        c.moveTo(X([gx, 0]), 0); c.lineTo(X([gx, 0]), h);
      }
      for (var gy = Math.floor((my - h / 2 / sc) / step) * step; gy <= my + h / 2 / sc; gy += step) {
        c.moveTo(0, Y([0, gy])); c.lineTo(w, Y([0, gy]));
      }
      c.stroke();
      // scale bar
      c.strokeStyle = '#546E7A'; c.lineWidth = 3; c.beginPath();
      c.moveTo(w - 16 - step * sc, h - 60); c.lineTo(w - 16, h - 60); c.stroke();
      c.fillStyle = '#546E7A'; c.font = '12px sans-serif'; c.textAlign = 'right';
      c.fillText(step >= 1 ? step + ' m' : Math.round(step * 100) + ' cm', w - 16, h - 66);
    }
    if (corners) {
      c.strokeStyle = '#B0BEC5'; c.lineWidth = 1; c.setLineDash([4, 4]); c.beginPath();
      edges.forEach(function (e) { c.moveTo(X(corners[e[0]]), Y(corners[e[0]])); c.lineTo(X(corners[e[1]]), Y(corners[e[1]])); });
      c.stroke(); c.setLineDash([]);
    }
    // raw line (thin, light) under the smoothed one (thick)
    c.lineJoin = 'round'; c.lineCap = 'round';
    var line = function (Q, col, wd) {
      c.strokeStyle = col; c.lineWidth = wd; c.beginPath(); c.moveTo(X(Q[0]), Y(Q[0]));
      for (var k = 1; k < Q.length; k++) c.lineTo(X(Q[k]), Y(Q[k]));
      c.stroke();
    };
    if (R2 && R2.length > 1) line(R2, '#EF9A9A', 2);
    c.lineJoin = 'miter';
    line(P2, '#1565C0', 3.5);
    c.lineJoin = 'round';
    // legend
    c.font = '11px sans-serif'; c.textAlign = 'left'; c.textBaseline = 'middle';
    var lx0 = w - 92;
    c.fillStyle = '#EF9A9A'; c.fillRect(lx0, 14, 18, 3); c.fillStyle = '#78909C'; c.fillText('neapdorota', lx0 + 22, 15);
    c.fillStyle = '#1565C0'; c.fillRect(lx0, 28, 18, 4); c.fillStyle = '#78909C'; c.fillText('išlyginta', lx0 + 22, 30);
    // side labels and corners
    c.font = 'bold 12px sans-serif'; c.textAlign = 'center'; c.textBaseline = 'middle';
    if (live && live.sides && !rec && live.sides.length <= 12) {
      live.sides.forEach(function (s) {
        var a = P2[s.i], b2 = P2[Math.min(s.j, P2.length - 1)], lx = (X(a) + X(b2)) / 2, ly = (Y(a) + Y(b2)) / 2;
        var t = Math.round(s.len * 100) + '';
        c.fillStyle = '#ffffffcc'; c.fillRect(lx - 16, ly - 9, 32, 18);
        c.fillStyle = '#0D47A1'; c.fillText(t, lx, ly);
      });
    }
    c.fillStyle = '#FB8C00';
    stops.forEach(function (i) { if (i < P2.length) { c.beginPath(); c.arc(X(P2[i]), Y(P2[i]), 4, 0, 7); c.fill(); } });
    c.fillStyle = '#43A047'; c.beginPath(); c.arc(X(P2[0]), Y(P2[0]), 7, 0, 7); c.fill();
    var e2 = P2[P2.length - 1];
    c.fillStyle = rec ? '#E53935' : '#263238'; c.beginPath(); c.arc(X(e2), Y(e2), 7, 0, 7); c.fill();
  }

  // ---------- loop: redraw only what changed, ≤ 15 fps ----------
  var loopT = null, lastState = '';
  function loop() {
    loopT = later(loop, 66);
    if (P.paused) return;
    if (mode === 'level' && dirtyLevel) { dirtyLevel = false; drawLevel(); }
    if (mode === 'air') {
      if (rec && tracker.state + tracker.segs !== lastState) { lastState = tracker.state + tracker.segs; status(); }
      if (dirtyAir || tracker.version !== airVer) { dirtyAir = false; drawAir(); }
    }
  }
  function stopAll() { timers.forEach(clearTimeout); timers = []; loopT = null; }

  P.onStart(function () { later(checkSensor, 2000); loop(); });
  P.onPause(function () {
    stopAll();
    if (rec) { tracker.finish(); rec = false; holdN = 0; $('aView').classList.remove('hold', 'rec'); $('aGo').textContent = '▶ Pradėti'; $('aGo').className = 'btn go'; analyzeNow(); status(); }
  });
  P.onResume(function () { loop(); resizeAll(); });

  // testing hook (Playwright drives the tracker with synthetic samples)
  window.__matuoklis = { tracker: tracker, feed: onMotion, orient: onOrient };

  setPlane(plane); setView(view); setMode(mode); status();
})();
