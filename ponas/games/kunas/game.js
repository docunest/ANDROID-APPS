/* Kūnas — explore the body. Pictures are renders of a real MRI-based body (BodyParts3D), every organ in
 * its true place (geo.js, millimetres).
 *   Tyrinėk: five layers (skin, muscles, bones, blood, organs); tap a part: it is named, explained and
 *            can be turned round with a finger. "?" on heart/stomach shows why the heart isn't on the stomach.
 *   Mokykis: find it / drag it to its place / who does this job. New organs join as the old ones are known.
 *   Every spoken line is also on the screen (texts.js); 📖 opens a longer text for a parent to read (story.js);
 *   the speaker button in the menu turns the voice off, then lines wait as long as reading them takes.
 *   Gydyk:   a patient complains; look inside, tap the organ in trouble, pick what helps. */
(function () {
  'use strict';
  var P = window.Ponas, K = window.K, G = window.GEO, D = window.KUNAS;
  var $ = function (id) { return document.getElementById(id); };
  var world = $('world'), stage = $('stage'), started = false, busy = false, mode = 'menu';
  var redo = null;                 // replays the current step after a pause (the pause drops timers and voice)
  var onStage = null;              // what a tap on the body does in this step
  var FULL = [0, 0, 690, 1735], UPPER = [150, 0, 540, 905], TORSO = [165, 245, 525, 905];

  function el(cls, parent, text) { var e = document.createElement('div'); e.className = cls || ''; if (text) e.textContent = text; if (parent) parent.appendChild(e); return e; }
  function tap(e, fn) { e.addEventListener('pointerdown', function (ev) { ev.preventDefault(); ev.stopPropagation(); if (!P.paused && started) fn(ev); }); return e; }
  function hide(id, h) { $(id).classList.toggle('hidden', h !== false); }
  function shuffle(a) { a = a.slice(); for (var i = a.length - 1; i > 0; i--) { var j = Math.floor(Math.random() * (i + 1)), t = a[i]; a[i] = a[j]; a[j] = t; } return a; }
  function portrait() { return P.orientation() === 'portrait'; }

  // ---------------------------------------------------------------- text on the screen, voice on/off
  var TX = window.TEXTS, ST = window.STORY;
  K.onClip = function (n) { $('text').textContent = mode !== 'menu' && $('card').classList.contains('hidden') ? TX[n] || '' : ''; };
  function setVoice(on) {
    P.save('voice', on); K.quiet = on ? null : function (n) { return 900 + (TX[n] || '').length * 75; };
    $('voice').textContent = on ? '🔊' : '🔇'; $('voice').classList.toggle('off', !on);
  }
  setVoice(P.load('voice', true));
  tap($('voice'), function () { K.stop(); setVoice(!!K.quiet); if (!K.quiet) K.say('menu'); });
  function story(n) {
    var s = ST[n] || ST[layer], e = $('story'); if (!s) return;
    K.stop(); K.noHint(); e.innerHTML = '';
    var h = document.createElement('h1'); h.textContent = '📖 ' + (ST[n] ? D.names[n] : LAYERS[layer]); e.appendChild(h);
    s.forEach(function (t, i) { var p = document.createElement('p'); p.textContent = t; if (i) p.className = 'try'; e.appendChild(p); });
    hide('story', false);
  }
  tap($('story'), function () { hide('story'); });
  var LAYERS = { oda: 'Oda', raumenys: 'Raumenys', kaulai: 'Kaulai', kraujas: 'Kraujagyslės', organai: 'Organai' };

  // ---------------------------------------------------------------- the body
  var NS = 'http://www.w3.org/2000/svg';
  function svg(box, html) {
    var s = document.createElementNS(NS, 'svg');
    s.setAttribute('viewBox', '0 0 ' + box[2] + ' ' + box[3]); s.innerHTML = html;
    s.style.left = box[0] + 'px'; s.style.top = box[1] + 'px'; s.style.width = box[2] + 'px'; s.style.height = box[3] + 'px';
    return s;
  }
  function sprite(name) {
    var g = G[name], i = new Image();
    i.src = 'img/' + name + '.webp'; i.draggable = false;
    i.style.left = g.x + 'px'; i.style.top = g.y + 'px'; i.style.width = g.w + 'px'; i.style.height = g.h + 'px';
    return i;
  }
  var body = el('', world); body.id = 'body';
  body.appendChild(sprite('skin'));
  var face = null;
  function mood(m) {                 // the mouth (and a tear) on the real face
    if (face) face.remove();
    var d = m === 'sad' ? 'M22 28 Q45 8 68 28' : 'M18 10 Q45 40 72 10';
    face = svg([300, 172, 90, 40], '<path d="' + d + '" fill="' + (m === 'happy' ? '#fff' : 'none') + '" stroke="#A8443F" stroke-width="6" stroke-linecap="round" stroke-linejoin="round"/>');
    if (m === 'sad') { var t = svg([373, 128, 18, 30], '<path d="M9 1C13 12 17 16 17 21a8 8 0 0 1-16 0C1 16 5 12 9 1z" fill="#29B6F6"/>'); face.tear = t; }
    if (body.tear) body.tear.remove();
    body.tear = face.tear || null; body.appendChild(face); if (face.tear) body.appendChild(face.tear);
  }
  mood('ok');
  var shown = {}, extras = [];       // sprites on the body now: name → img
  function clear() { for (var k in shown) shown[k].remove(); shown = {}; extras.forEach(function (e) { e.remove(); }); extras = []; }
  function add(name) { var s = sprite(name); world.appendChild(s); shown[name] = s; return s; }
  function extra(e) { world.appendChild(e); extras.push(e); return e; }
  function order(list) { return D.organs.filter(function (o) { return list.indexOf(o) >= 0; }); }
  function setLayer(name, list) {
    clear();
    body.style.opacity = name === 'oda' ? 1 : name === 'organai' ? 0.42 : 0.22;
    if (D.layers[name].base && name !== 'oda') add(D.layers[name].base);
    if (name === 'organai') order(list || D.organs).forEach(add);
  }

  // ---------------------------------------------------------------- camera
  var cam = { s: 1, x: 0, y: 0 }, lastBox = UPPER;
  function layout() {
    var W = innerWidth, H = innerHeight, p = portrait(), r = { l: 0, t: 72, w: W, h: H - 72 };
    var L = $('layers').style, C = $('card').style, S = $('side').style;
    var lay = !$('layers').classList.contains('hidden'), card = !$('card').classList.contains('hidden'), side = !$('side').classList.contains('hidden');
    function put(st, l, t, w, h) { st.left = l + 'px'; st.top = t + 'px'; st.width = w + 'px'; st.height = h + 'px'; }
    if (p) {
      if (lay) { put(L, 6, H - 70, W - 12, 64); r.h -= 74; }
      if (card) { put(C, 6, H - 74 - 200, W - 12, 196); r.h -= 202; }
      if (side) { put(S, 0, H - 146, W, 140); r.h -= 146; }
    } else {
      if (lay) { put(L, 6, 72, 78, H - 78); r.l = 88; r.w -= 88; }
      if (card) { put(C, W - 226, 70, 220, H - 77); r.w -= 230; }
      if (side) { put(S, W - 156, 68, 150, H - 72); r.w -= 156; }
    }
    // the text: under the body in portrait, beside it in landscape
    var c = $('cap').style, wide = !$('who').classList.contains('hidden');
    c.top = 'auto';
    if (p || wide) { if (p && !card && !wide) r.h -= 58; c.left = '8px'; c.width = W - 16 + 'px'; c.bottom = (p && !wide ? H - r.t - r.h - 54 : 6) + 'px'; }
    else { c.left = r.l + 6 + 'px'; c.width = '168px'; c.bottom = '10px'; }
    put(stage.style, r.l, r.t, r.w, r.h);
    return r;
  }
  function view(box, still) {
    lastBox = box;
    var r = layout(), w = box[2] - box[0], h = box[3] - box[1];
    cam.s = Math.min(r.w / w, (r.h - 6) / h);
    cam.x = r.w / 2 - (box[0] + w / 2) * cam.s; cam.y = r.h / 2 - (box[1] + h / 2) * cam.s;
    cam.r = r;
    world.classList.toggle('move', !still);
    world.style.transform = 'translate(' + cam.x + 'px,' + cam.y + 'px) scale(' + cam.s + ')';
  }
  function boxOf(name, pad) { var g = G[name], p = pad || 0; return [g.x - p, g.y - p, g.x + g.w + p, g.y + g.h + p]; }
  function toBody(ev) { return { x: (ev.clientX - cam.r.l - cam.x) / cam.s, y: (ev.clientY - cam.r.t - cam.y) / cam.s }; }

  // ---------------------------------------------------------------- tap masks (6 mm grid)
  var CELL = 6, masks = {};
  function mask(name) {
    if (masks[name]) return masks[name];
    var g = G[name];
    return (masks[name] = g.m.split(',').map(function (hex) {
      var b = ''; for (var i = 0; i < hex.length; i++) b += ('000' + parseInt(hex[i], 16).toString(2)).slice(-4);
      while (b.length < g.mw) b = '0' + b;
      return b.slice(-g.mw);
    }));
  }
  function dist(name, p, max) {      // mm from the point to the part (0 = on it)
    var g = G[name], m = mask(name), cx = Math.floor((p.x - g.x) / CELL), cy = Math.floor((p.y - g.y) / CELL), R = Math.ceil(max / CELL), best = Infinity;
    for (var y = Math.max(0, cy - R); y <= Math.min(m.length - 1, cy + R); y++) {
      for (var x = Math.max(0, cx - R); x <= Math.min(g.mw - 1, cx + R); x++) {
        if (m[y][x] === '1') best = Math.min(best, Math.hypot(x - cx, y - cy) * CELL);
      }
    }
    return best <= max ? best : Infinity;
  }
  function pick(list, ev, target) {  // list is back → front; a small finger gets ~22 px of help
    var p = toBody(ev), max = 22 / cam.s, best = null, bd = Infinity;
    if (target && dist(target, p, (G[target].w * cam.s < 50 ? 18 : 8) / cam.s) < Infinity) return target;
    list.forEach(function (n) { var d = dist(n, p, max); if (d <= bd && d < Infinity) { bd = d; best = n; } });
    return best;
  }
  function overlap(a, b) {           // share of the smaller part hidden by the other
    var A = G[a], B = G[b], ma = mask(a), mb = mask(b), na = 0, nb = 0, c = 0;
    mb.forEach(function (r) { for (var i = 0; i < r.length; i++) if (r[i] === '1') nb++; });
    ma.forEach(function (r, y) {
      for (var x = 0; x < r.length; x++) if (r[x] === '1') {
        na++;
        var Y = Math.floor((A.y + y * CELL - B.y) / CELL), X = Math.floor((A.x + x * CELL - B.x) / CELL);
        if (mb[Y] && mb[Y][X] === '1') c++;
      }
    });
    return c / Math.min(na, nb);
  }
  function companions(target, pool, n) {   // others to show that don't cover the target or each other
    var out = [target];
    shuffle(pool).forEach(function (o) {
      if (out.length >= n || out.indexOf(o) >= 0) return;
      var ok = out.every(function (q) { return (o + q === 'sirdisplauciai' || o + q === 'plauciaisirdis') || overlap(o, q) < 0.3; });
      if (ok) out.push(o);
    });
    return out;
  }

  // ---------------------------------------------------------------- life: heartbeat, breathing
  var LIFE = { sirdis: 'beat', plauciai: 'breathe', skrandis: 'wob', plonoji: 'wob', storoji: 'wob' };
  function alive(name, fast) {
    var s = shown[name]; if (!s) return;
    if (LIFE[name]) s.classList.add(LIFE[name]);
    if (fast) s.classList.add('fast');
  }
  function lubdub(n, gap) { for (var i = 0; i < n; i++) { P.tone(62, { delay: i * gap, dur: 0.12, vol: 0.5 }); P.tone(78, { delay: i * gap + gap * 0.32, dur: 0.09, vol: 0.4 }); } }
  function show(name) { var s = shown[name]; if (!s) return; s.classList.remove('show'); void s.offsetWidth; s.classList.add('show'); }

  // ---------------------------------------------------------------- turning an organ round
  function cell(e, name, f) {
    var i = D.spin.indexOf(name);
    if (i >= 0) { e.style.backgroundImage = 'url(img/s-' + name + '.webp)'; e.style.backgroundSize = '400% 300%'; e.style.backgroundPosition = (f % 4) * 100 / 3 + '% ' + Math.floor(f / 4) * 50 + '%'; return; }
    i = D.mini.indexOf(name);
    if (i >= 0) { e.style.backgroundImage = 'url(img/mini.webp)'; e.style.backgroundSize = '500% 100%'; e.style.backgroundPosition = i * 25 + '% 0'; return; }
    e.style.backgroundImage = 'url(img/' + name + '.webp)'; e.style.backgroundSize = 'contain'; e.style.backgroundPosition = 'center';
  }
  var turn = null;
  function spinner(e, name) {
    var f = 0, held = null, my = turn = {};
    cell(e, name, 0);
    if (D.spin.indexOf(name) < 0) return;
    e.addEventListener('pointerdown', function (ev) { ev.preventDefault(); held = { x: ev.clientX, f: f }; try { e.setPointerCapture(ev.pointerId); } catch (x) { /* gone */ } });
    e.addEventListener('pointermove', function (ev) { if (held) { f = ((held.f + Math.round((ev.clientX - held.x) / 16)) % 12 + 12) % 12; cell(e, name, f); } });
    e.addEventListener('pointerup', function () { held = null; my.wait = 12; });
    e.addEventListener('pointercancel', function () { held = null; });
    my.step = function () {
      if (turn !== my) return;
      if (my.wait > 0) my.wait--; else if (!held) { f = (f + 1) % 12; cell(e, name, f); }
      K.later(my.step, 260);
    };
    K.later(my.step, 1500);
  }

  // ---------------------------------------------------------------- menu
  function reset() {
    K.clearTimers(); K.stop(); K.noHint(); turn = null; busy = false; onStage = null; redo = null; clear(); mood('ok');
    $('text').textContent = '';
    ['menu', 'layers', 'card', 'side', 'who', 'label', 'story', 'voice'].forEach(function (i) { hide(i); });
    $('side').innerHTML = ''; $('who').innerHTML = ''; $('card').innerHTML = '';
    var d = $('drag'); if (d) d.remove();
  }
  function menu() {
    reset(); mode = 'menu'; hide('home'); hide('stage'); hide('menu', false); hide('voice', false); layout();
    P.score.mode('menu');
    if (started) { K.say('menu'); K.hint(function () { K.say('menu'); }); }
    redo = menu;
  }
  (function () {
    [['Tyrinėk', '#29B6F6', explore], ['Mokykis', '#66BB6A', learn], ['Gydyk', '#EF5350', doctor]].forEach(function (m, i) {
      var t = el('btn tile', $('menu')), pic = el('pic', t);
      t.style.background = m[1]; t.dataset.m = i;
      if (i === 0) { pic.style.background = '#ffffffd9 url(icon.png) center/cover'; }
      if (i === 1) { var s = el('spin', pic); s.style.width = s.style.height = '112px'; cell(s, 'smegenys', 0); }
      if (i === 2) pic.textContent = '🩺';
      el('', t, m[0]); tap(t, m[2]);
    });
    tap($('home'), menu);
  })();
  function enter(m) { reset(); mode = m; P.score.mode(m); hide('home', false); hide('stage', false); }

  // ---------------------------------------------------------------- explore
  var layer = 'organai', sel = null, fact = 1;
  var ICONS = { oda: ['skin', 235, 20, 220], raumenys: ['muscles', 95, 290, 250], kaulai: ['bones', 235, 0, 220], kraujas: ['vessels', 235, 280, 220] };
  Object.keys(D.layers).forEach(function (n) {
    var b = tap(el('btn', $('layers')), function () { openLayer(n); }), i = document.createElement('i');
    b.dataset.l = n; b.appendChild(i);
    if (n === 'organai') { i.style.backgroundImage = 'url(img/s-sirdis.webp)'; i.style.backgroundSize = '400% 300%'; }
    b.icon = i;
  });
  function drawIcons() {             // crops of the big pictures, set only when explore opens
    $('layers').childNodes.forEach(function (b) {
      var c = ICONS[b.dataset.l]; if (!c) return;
      var g = G[c[0]], k = 48 / c[3];
      b.icon.style.backgroundImage = 'url(img/' + c[0] + '.webp)';
      b.icon.style.backgroundSize = g.w * k + 'px ' + g.h * k + 'px';
      b.icon.style.backgroundPosition = -(c[1] - g.x) * k + 'px ' + -(c[2] - g.y) * k + 'px';
    });
  }
  function home() { return layer === 'organai' ? UPPER : FULL; }
  function explore() {
    enter('tyrinek'); drawIcons(); hide('layers', false);
    layer = 'organai'; showLayer(); view(home(), true);
    K.say('m-tyrinek');
  }
  function showLayer() {
    sel = null; turn = null; hide('card');
    setLayer(layer);
    $('layers').childNodes.forEach(function (b) { b.classList.toggle('on', b.dataset.l === layer); });
    if (layer === 'organai' || layer === 'kraujas') { alive('sirdis'); alive('plauciai'); }
    if (layer === 'kraujas') { add('sirdis'); alive('sirdis'); }
    onStage = tapBody;
    redo = function () { showLayer(); view(home()); };
  }
  function openLayer(n) { layer = n; showLayer(); view(home()); K.say('l-' + n); }
  function parts() { return layer === 'organai' ? D.organs : D.layers[layer].parts; }
  function tapBody(ev) {
    if (sel) {
      var other = pick(parts(), ev);
      if (!other || other === sel) { showLayer(); view(home()); K.stop(); return; }
    }
    var n = pick(parts(), ev);
    if (n) select(n); else { P.tone(520, { dur: 0.08 }); K.say('l-' + layer); }
  }
  function select(n) {
    setLayer(layer);
    if (!shown[n]) add(n);
    for (var k in shown) if (k !== n) shown[k].style.opacity = layer === 'organai' ? 0.16 : 0.3;
    world.appendChild(shown[n]);     // in front, so hidden organs can be seen
    sel = n; fact = 1; alive(n);
    var c = $('card'); c.innerHTML = ''; hide('card', false);
    spinner(el('spin', c), n); $('text').textContent = '';
    var col = el('col', c), h = document.createElement('h1'); h.textContent = D.names[n]; col.appendChild(h);
    var ft = tap(el('', col), speak); ft.id = 'fact'; ft.textContent = TX[n + '-1'];
    var row = el('row', col);
    function b(html, fn, id) { var x = tap(el('btn', id ? c : row), fn); x.innerHTML = html; if (id) x.id = id; }
    b('<svg viewBox="0 0 24 24"><path d="M15 5l-7 7 7 7" fill="none" stroke="#0277BD" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"/></svg>', function () { step(-1); });
    b('📖', function () { story(n); }, 'read');
    if (n === 'sirdis' || n === 'skrandis') b('?', why, 'why');
    b('<svg viewBox="0 0 24 24"><path d="M4 9v6h4l5 4V5L8 9z" fill="#0277BD"/><path d="M16 8.5a5 5 0 0 1 0 7M18.5 6a8.5 8.5 0 0 1 0 12" fill="none" stroke="#0277BD" stroke-width="2" stroke-linecap="round"/></svg>', speak);
    b('<svg viewBox="0 0 24 24"><path d="M9 5l7 7-7 7" fill="none" stroke="#0277BD" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"/></svg>', function () { step(1); });
    var g = G[n]; view(boxOf(n, Math.max(40, 130 - Math.min(g.w, g.h) / 2)));
    if (n === 'sirdis') lubdub(3, 0.85);
    K.say(n + '-1');
    redo = function () { select(n); };
  }
  function speak() {               // the next fact, one at a time
    fact = fact % (D.facts[sel] || 1) + 1;
    $('fact').textContent = TX[sel + '-' + fact]; K.say(sel + '-' + fact);
  }
  function step(d) {
    var list = layer === 'organai' ? D.walk : parts(), i = list.indexOf(sel);
    select(list[(i + d + list.length) % list.length]);
  }
  // Why isn't the heart on the stomach? Chest and belly are two floors with the diaphragm between them.
  function why() {
    hide('card'); turn = null; onStage = function () { K.stop(); showLayer(); view(home()); }; redo = function () { layer = 'organai'; showLayer(); view(home()); };
    clear(); layer = 'organai'; body.style.opacity = 0.42;
    add('skrandis').style.opacity = 0.25; add('sirdis'); alive('sirdis');
    view([190, 250, 500, 680]);
    K.say('why-1', function () {
      var r = add('sonkauliai'); r.style.opacity = 0.6; K.say('why-2', function () {
        r.style.opacity = 0.18; add('diafragma'); show('diafragma'); K.say('why-3', function () {
          shown.diafragma.style.opacity = 0.6; shown.skrandis.style.opacity = 1; world.appendChild(shown.skrandis); alive('skrandis'); show('skrandis'); K.say('why-4', function () {
            lubdub(4, 0.85); K.say('why-5', function () { K.later(function () { select('sirdis'); K.stop(); }, 2500); });
          });
        });
      });
    });
  }

  // ---------------------------------------------------------------- learn
  var know = P.load('know', {}), open = P.load('open', 4), turnNo = P.load('turn', 0), lastT = null, target, misses;
  function label(n) { $('label').textContent = D.names[n]; hide('label', false); }
  function pool() { return D.learn.slice(0, open); }
  function learn() { enter('mokykis'); view(UPPER, true); K.say('m-mokykis', round); redo = round; }
  function round() {
    busy = false; misses = 0; onStage = null; clear(); hide('who'); hide('side'); hide('label'); hide('stage', false); $('who').innerHTML = ''; $('side').innerHTML = '';
    redo = round;
    if (open < D.learn.length && pool().every(function (o) { return (know[o] || 0) >= 2; })) { fresh(); return; }
    var c = shuffle(pool().filter(function (o) { return o !== lastT; })).sort(function (a, b) { return (know[a] || 0) - (know[b] || 0); });
    target = c[Math.floor(Math.random() * Math.min(3, c.length))]; lastT = target;
    var kind = turnNo % 3;
    if (kind === 2 && D.ask.indexOf(target) < 0) kind = 0;
    P.score.round({ item: target });
    [find, place, who][kind]();
  }
  function fresh() {                 // a new organ joins
    var n = D.learn[open]; open++; P.save('open', open);
    busy = true; setLayer('organai', [n]); alive(n); label(n); view(UPPER); show(n);
    K.say(['nauja', n + '-1', n + '-2'], round);
  }
  function won(kind, say) {
    busy = true; K.noHint(); onStage = null; K.ok();
    if (!misses) know[target] = (know[target] || 0) + 1; else know[target] = Math.max(0, (know[target] || 0) - 1);
    P.save('know', know); turnNo++; P.save('turn', turnNo);
    P.score.good({ item: target, mode: kind, options: say.options }); label(target);
    redo = round;
    var five = K.addStar();
    K.say(['taip'].concat(say.clips), function () {
      if (five) { K.say('bravo'); K.celebrate(function () { K.later(round, 700); }); } else K.later(round, 500);
    });
  }
  function camFor(list) { return list.indexOf('smegenys') >= 0 ? UPPER : TORSO; }

  function find() {
    var list = order(companions(target, pool(), Math.min(6, 3 + Math.floor(open / 4))));
    setLayer('organai', list); view(camFor(list));
    var ask = function () { K.say(target + '-k'); };
    ask(); K.hint(function () { ask(); if (misses) show(target); });
    onStage = function (ev) {
      if (busy) return;
      var n = pick(list, ev, target); if (!n) return;
      if (n === target) { show(n); won('find', { clips: [target + '-2'], options: list.length }); return; }
      misses++; P.score.bad({ item: target, mode: 'find', options: list.length, said: n }); K.oops(); K.shake(shown[n]);
      label(n); K.later(function () { if (!busy) hide('label'); }, 1800);
      if (misses >= 2) { K.say(target + '-2'); show(target); } else K.say(['nesitas', target + '-k']);
    };
  }

  function place() {
    var rivals = target === 'sirdis' ? ['skrandis'] : target === 'skrandis' ? ['sirdis'] : [];
    var list = companions(target, rivals.concat(shuffle(pool())), 3), hard = (know[target] || 0) >= 3;
    if (rivals.length && list.indexOf(rivals[0]) < 0) list[1] = rivals[0];
    body.style.opacity = 0.55;
    if (!hard) order(list).forEach(function (n) { add(n).className = 'slot'; });
    var side = $('side'); hide('side', false);
    var pc = el('', side); pc.id = 'piece'; var im = new Image(); im.src = 'img/' + target + '.webp'; im.draggable = false; pc.appendChild(im);
    view(camFor(list));
    var ask = function () { K.say([target + '-1', 'nutempk']); };
    ask(); K.hint(function () { K.say(target + '-2'); K.pulse(pc); });
    var g = G[target], drag = null;
    function at(ev) { drag.style.transform = 'translate(' + (ev.clientX - g.w * cam.s / 2) + 'px,' + (ev.clientY - g.h * cam.s / 2 - 14) + 'px)'; }
    function drop(ev, off) {
      if (!drag) return;
      var d = drag; drag = null; d.remove(); im.style.opacity = 1;
      if (off || busy) return;
      var p = toBody({ clientX: ev.clientX, clientY: ev.clientY - 14 }), cx = g.x + g.w / 2, cy = g.y + g.h / 2;
      if (Math.hypot(p.x - cx, p.y - cy) < Math.max(48, 30 / cam.s)) {
        hide('side'); clear(); setLayer('organai', [target]); alive(target); view(lastBox); won('place', { clips: [target + '-2'], options: list.length }); return;
      }
      if (p.x < 100 || p.x > 590 || ev.clientX > cam.r.l + cam.r.w || ev.clientY > cam.r.t + cam.r.h) return;   // let go beside the body: not an answer
      misses++; P.score.bad({ item: target, mode: 'place', options: list.length }); K.oops(); K.shake(pc);
      var onStomach = target === 'sirdis' && dist('skrandis', p, 20) < Infinity;
      K.say(onStomach ? ['ne-cia', 'why-2'] : ['ne-cia', target + '-2']);
      if (misses >= 2) { if (!shown[target]) add(target).className = 'slot'; shown[target].style.opacity = 0.5; show(target); }
    }
    tap(pc, function (ev) {
      if (busy || drag) return;
      drag = new Image(); drag.id = 'drag'; drag.src = im.src; drag.style.width = g.w * cam.s + 'px'; drag.style.height = g.h * cam.s + 'px';
      document.body.appendChild(drag); im.style.opacity = 0.25; at(ev);
      try { pc.setPointerCapture(ev.pointerId); } catch (x) { /* synthetic */ }
    });
    pc.addEventListener('pointermove', function (ev) { if (drag) at(ev); });
    pc.addEventListener('pointerup', function (ev) { drop(ev); });
    pc.addEventListener('pointercancel', function (ev) { drop(ev, true); });
  }

  function who() {
    var opts = [target].concat(shuffle(D.ask.filter(function (o) { return o !== target; })).slice(0, 2)), box = $('who');
    hide('stage'); hide('who', false); layout();
    var ask = function () { K.say(target + '-q'); };
    shuffle(opts).forEach(function (o) {
      var b = el('btn', box); b.dataset.o = o; cell(el('spin', b), o, 0);
      tap(b, function () {
        if (busy) return;
        if (o === target) { K.pulse(b); won('who', { clips: [target + '-1'], options: 3 }); return; }
        misses++; P.score.bad({ item: target, mode: 'who', options: 3, said: o }); K.oops(); K.shake(b); K.say(['nesitas', target + '-q']);
        if (misses >= 2) K.pulse(box.querySelector('[data-o="' + target + '"]'));
      });
    });
    ask(); K.hint(ask);
  }

  // ---------------------------------------------------------------- doctor
  var CAST = '<svg viewBox="0 0 60 60" width="66" height="66"><path d="M46 8l8 8-6 7-9-9z" fill="#F6C9A4"/><path d="M8 40L36 12l13 12-28 28q-7 5-13-1-5-6 0-11z" fill="#fff" stroke="#90A4AE" stroke-width="2.5"/><path d="M16 33l12 12M24 25l12 12M32 17l12 12" stroke="#B0BEC5" stroke-width="2.5"/></svg>';
  var KNEE = { x: 262, y: 1252 }, ARM = { x: 0, y: 0 }, cs;
  (function () {                     // the middle of the arm bone on the left of the picture, from its mask
    var g = G.zastikaulis, m = mask('zastikaulis'), y = Math.floor(m.length * 0.52), a = 0, n = 0;
    for (var x = 0; x < g.mw / 2; x++) if (m[y][x] === '1') { a += x; n++; }
    ARM.x = g.x + (a / n + 0.5) * CELL; ARM.y = g.y + y * CELL;
  })();
  function doctor() { enter('gydyk'); setLayer('oda'); view(UPPER, true); K.say('m-gydyk', patient); redo = patient; }
  function patient() {
    var recent = P.load('ill', []), left = D.cases.filter(function (c) { return recent.indexOf(c.id) < 0; });
    cs = left[Math.floor(Math.random() * left.length)];
    recent.push(cs.id); if (recent.length > 7) recent.shift(); P.save('ill', recent);
    complain();
  }
  function wound() {
    if (cs.id === 'kelis') extra(svg([KNEE.x - 32, KNEE.y - 24, 64, 48], '<ellipse cx="32" cy="24" rx="26" ry="17" fill="#E57373"/><path d="M14 20l12 6M24 14l16 10M22 32l18-6M40 16l8 8" stroke="#B71C1C" stroke-width="4" stroke-linecap="round"/>'));
    if (cs.id === 'ranka') extra(svg([ARM.x - 32, ARM.y - 26, 64, 52], '<path d="M4 34L20 18 30 34 42 14 60 26" fill="none" stroke="#D50000" stroke-width="7" stroke-linejoin="round" stroke-linecap="round"/>'));
    if (cs.id === 'dantis') extra(svg([G.dantys.x + 40, G.dantys.y + 30, 12, 12], '<circle cx="6" cy="6" r="4.5" fill="#4E342E"/>'));
  }
  function complain() {
    busy = false; misses = 0; onStage = null; hide('label'); $('side').innerHTML = ''; hide('side', !cs.tool);
    setLayer('oda'); mood('sad'); if (cs.id === 'kelis') wound();
    view(cs.id === 'kelis' ? FULL : UPPER); redo = complain;
    if (cs.id === 'sirdis') lubdub(6, 0.42);
    var ask = function () { K.say('d-' + cs.id); };
    if (!cs.tool) { K.say(['d-kelis', 'd-kur']); K.hint(ask); where(['kelis']); return; }
    var t = tap(el('btn tool', $('side'), cs.tool), function () { if (!busy) look(); });
    t.dataset.t = 1;
    onStage = function () { K.pulse(t); ask(); };
    ask(); K.hint(ask);
  }
  function look() {                  // X-ray or stethoscope: the skin turns to glass
    busy = true; hide('side'); redo = look; K.noHint();
    var list;
    if (cs.layer === 'organai') { list = order(companions(cs.part, D.learn.slice(0, 9), 5)); setLayer('organai', list); alive('sirdis', cs.id === 'sirdis'); alive('plauciai'); }
    else { setLayer('kaulai'); list = cs.part === 'dantys' ? ['sonkauliai', 'dubuo', 'dantys'] : ['kaukole', 'stuburas', 'sonkauliai', 'dubuo', 'zastikaulis']; wound(); }
    view(cs.part === 'dantys' ? [225, 0, 465, 330] : UPPER);
    var s = el('', stage); s.id = 'scan'; K.later(function () { s.remove(); }, 1000);
    [500, 700, 900].forEach(function (f, i) { P.tone(f, { delay: i * 0.25, dur: 0.1, vol: 0.15 }); });
    K.say(['d-ziurek', 'd-kur'], null);
    busy = false; where(list);
  }
  function where(list) {
    P.score.round({ item: cs.id });
    K.hint(function () { K.say(['d-' + cs.id, 'd-kur']); if (cs.part !== 'kelis') show(cs.part); });
    onStage = function (ev) {
      if (busy) return;
      var hit;
      if (cs.part === 'kelis') { var p = toBody(ev); hit = Math.hypot(p.x - KNEE.x, p.y - KNEE.y) < Math.max(70, 40 / cam.s) ? 'kelis' : p.x > 60 && p.x < 630 ? 'oda' : null; }
      else hit = pick(list, ev, cs.part);
      if (!hit) return;
      if (hit !== cs.part) {
        misses++; P.score.bad({ item: cs.id, mode: 'where', options: Math.max(3, list.length), said: hit }); K.oops(); K.say(['nesitas', 'd-' + cs.id]);
        if (shown[hit]) K.shake(shown[hit]);
        if (misses >= 2 && cs.part !== 'kelis') { if (!shown[cs.part]) { add(cs.part); extras.forEach(function (e) { world.appendChild(e); }); } show(cs.part); }
        return;
      }
      P.score.good({ item: cs.id, mode: 'where', options: Math.max(3, list.length) }); K.ok(); cure();
    };
  }
  function focus() {
    if (cs.id === 'ranka') return [ARM.x - 110, ARM.y - 170, ARM.x + 170, ARM.y + 170];
    if (cs.id === 'kelis') return [KNEE.x - 120, KNEE.y - 150, KNEE.x + 200, KNEE.y + 150];
    if (cs.id === 'dantis') return [225, 0, 465, 270];
    return boxOf(cs.part, 60);
  }
  function cure() {
    busy = false; misses = 0; onStage = null; redo = cure; hide('label');
    for (var k in shown) if (D.organs.indexOf(k) >= 0) shown[k].style.opacity = k === cs.part ? 1 : 0.2;
    var side = $('side'); side.innerHTML = ''; hide('side', false); view(focus());
    P.score.round({ item: cs.id });
    K.say('d-kuo'); K.hint(function () { K.say(['d-' + cs.id, 'd-kuo']); });
    shuffle(cs.cures).forEach(function (c) {
      var good = c === cs.cures[0], b = el('btn', side, c === 'CAST' ? '' : c);
      if (c === 'CAST') b.innerHTML = CAST;
      if (good) b.dataset.good = 1;
      tap(b, function () {
        if (busy) return;
        if (!good) {
          misses++; P.score.bad({ item: cs.id, mode: 'cure', options: 3, said: c }); K.oops(); K.shake(b); K.say('d-ne');
          if (misses >= 2) K.pulse(side.querySelector('[data-good]'));
          return;
        }
        P.score.good({ item: cs.id, mode: 'cure', options: 3 }); K.ok(); healed(c);
      });
    });
  }
  function healed(c) {
    busy = true; K.noHint(); hide('side'); redo = patient;
    extras.forEach(function (e) { e.remove(); }); extras = [];
    if (cs.id === 'ranka') extra(svg([ARM.x - 58, ARM.y - 85, 110, 170], '<g transform="translate(10 10) rotate(9 45 75)"><rect x="0" y="0" width="90" height="150" rx="14" fill="#fff" stroke="#90A4AE" stroke-width="4"/><path d="M2 26l86 18M2 60l86 18M2 94l86 18" stroke="#CFD8DC" stroke-width="5"/></g>'));
    else if (cs.id === 'kelis') extra(svg([KNEE.x - 42, KNEE.y - 20, 84, 40], '<g transform="rotate(-14 42 20)"><rect x="4" y="7" width="76" height="26" rx="13" fill="#FFCC80" stroke="#E0A356" stroke-width="2"/><rect x="29" y="7" width="26" height="26" fill="#FFE0B2"/></g>'));
    else {
      var f = focus(), e = extra(el('', null, c)); e.style.cssText = 'font-size:' + (f[3] - f[1]) * 0.3 + 'px;line-height:1;left:' + (f[0] + 6) + 'px;top:' + (f[1] + 6) + 'px';
      if (shown[cs.part]) { shown[cs.part].classList.remove('fast'); alive(cs.part); }
    }
    view(lastBox);
    var clips = ['d-' + cs.id + '-g']; if (cs.id === 'kosulys' || cs.id === 'pilvas' || cs.id === 'galva') clips.push('d-vaistai');
    K.say(clips, function () {
      var keep = cs.id === 'ranka' || cs.id === 'kelis' ? extras.slice() : [];
      setLayer('oda'); keep.forEach(extra); mood('happy'); view(cs.id === 'kelis' ? FULL : UPPER);
      var five = K.addStar();
      K.say('d-aciu', function () {
        if (five) { K.say('bravo'); K.celebrate(function () { K.later(patient, 700); }); } else K.later(patient, 900);
      });
    });
  }

  // ---------------------------------------------------------------- wiring
  tap(stage, function (ev) { if (onStage) onStage(ev); });
  K.stars($('stars'));
  P.onResize(function () { if (mode !== 'menu') view(lastBox, true); });
  P.onStart(function () { started = true; K.say('menu'); K.hint(function () { K.say('menu'); }); });
  P.onResume(function () { if (redo) redo(); });
  menu();
})();
