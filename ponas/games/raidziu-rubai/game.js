// Raidžių rūbai — the same letter "wears different clothes" (fonts). Six modes, picked from a menu:
//   Letters: find  — tap every copy of the shown letter among mixed letters in mixed fonts
//            pairs — link the same letter written in two different fonts
//            case  — link a capital to its small letter (different fonts)
//            odd   — three-plus copies of one letter and one look-alike: tap the odd one
//   Words:   read  — read a word written in a changing font, tap its picture
//            words — link the same word written in two different fonts
// Fonts go from plain to handwriting as the mode's level grows (saved per mode).
(function () {
  'use strict';
  var P = window.Ponas, K = window.K;

  // ------------------------------------------------------------------ data
  // 50 fonts that look really different to a child: plain, hairline thin, black, condensed, extra wide,
  // slanted, script, handwriting, pixel, stencil, typewriter, blackletter, uncial, wet paint…
  // k: CSS family suffix, s: size factor (from x-height/cap-height, Nunito = 1), w: word width factor,
  // m: letter width cap (wide fonts), lv: from which level it appears, d: on by default (20).
  // The parent picks which ones are used: hold the "Aa" button on the menu (saved as `fonts`).
  var FONTS = [
    { k: 'nunito', s: 1.00, w: 1.00, m: 1.17, lv: 0, d: 1 },
    { k: 'andika', s: 1.01, w: 1.05, m: 1.20, lv: 0 },
    { k: 'slab', s: 0.97, w: 1.05, m: 1.20, lv: 0 },
    { k: 'lora', s: 1.01, w: 1.00, m: 1.20, lv: 0 },
    { k: 'playfair', s: 0.98, w: 0.98, m: 1.20, lv: 0 },
    { k: 'courier', s: 1.15, w: 0.99, m: 1.20, lv: 0 },
    { k: 'patrick', s: 1.07, w: 0.76, m: 1.20, lv: 0 },
    { k: 'mali', s: 0.96, w: 1.02, m: 1.20, lv: 0 },
    { k: 'kalam', s: 1.02, w: 0.89, m: 1.20, lv: 0 },
    { k: 'caveat', s: 1.19, w: 0.75, m: 1.20, lv: 1 },
    { k: 'dancing', s: 1.15, w: 0.77, m: 1.20, lv: 1 },
    { k: 'raleway', s: 0.98, w: 0.98, m: 1.20, lv: 0, d: 1 },
    { k: 'josefin', s: 1.23, w: 0.88, m: 1.20, lv: 1 },
    { k: 'poiret', s: 1.07, w: 0.90, m: 1.20, lv: 1 },
    { k: 'zetta', s: 0.98, w: 1.66, m: 0.94, lv: 1, d: 1 },
    { k: 'montthin', s: 0.99, w: 1.16, m: 1.20, lv: 1, d: 1 },
    { k: 'archivo', s: 0.98, w: 1.19, m: 1.20, lv: 0, d: 1 },
    { k: 'alfaslab', s: 0.91, w: 1.14, m: 1.08, lv: 1, d: 1 },
    { k: 'titan', s: 0.91, w: 1.18, m: 1.20, lv: 0 },
    { k: 'rammetto', s: 0.86, w: 1.40, m: 1.00, lv: 0 },
    { k: 'rubikit', s: 0.98, w: 1.16, m: 1.20, lv: 1, d: 1 },
    { k: 'shrikhand', s: 0.98, w: 1.20, m: 1.14, lv: 1 },
    { k: 'giga', s: 0.97, w: 1.50, m: 1.03, lv: 0 },
    { k: 'krona', s: 0.89, w: 1.50, m: 0.98, lv: 0, d: 1 },
    { k: 'michroma', s: 0.91, w: 1.41, m: 0.80, lv: 1 },
    { k: 'league', s: 0.94, w: 0.56, m: 1.20, lv: 0, d: 1 },
    { k: 'oswald', s: 0.87, w: 0.86, m: 1.20, lv: 0 },
    { k: 'playfairit', s: 0.95, w: 0.98, m: 1.20, lv: 1, d: 1 },
    { k: 'baskit', s: 0.92, w: 0.99, m: 1.20, lv: 1 },
    { k: 'greatvibes', s: 1.09, w: 0.60, m: 0.96, lv: 2, d: 1 },
    { k: 'pacifico', s: 0.98, w: 0.86, m: 1.06, lv: 1, d: 1 },
    { k: 'sacramento', s: 1.31, w: 0.67, m: 0.93, lv: 2, d: 1 },
    { k: 'lobster', s: 0.91, w: 0.88, m: 1.20, lv: 1 },
    { k: 'parisienne', s: 1.17, w: 0.76, m: 0.96, lv: 2 },
    { k: 'kaushan', s: 0.94, w: 0.85, m: 1.20, lv: 1, d: 1 },
    { k: 'alexbrush', s: 0.95, w: 0.73, m: 1.14, lv: 2 },
    { k: 'yellowtail', s: 1.05, w: 0.72, m: 1.20, lv: 1 },
    { k: 'petit', s: 0.86, w: 1.22, m: 1.14, lv: 2 },
    { k: 'indie', s: 1.12, w: 0.90, m: 1.20, lv: 0, d: 1 },
    { k: 'gloria', s: 0.96, w: 1.02, m: 1.20, lv: 0 },
    { k: 'sriracha', s: 1.00, w: 0.91, m: 1.20, lv: 1 },
    { k: 'fascinate', s: 1.01, w: 1.07, m: 1.20, lv: 1 },
    { k: 'pirata', s: 0.88, w: 0.75, m: 1.20, lv: 1 },
    { k: 'fruktur', s: 0.87, w: 1.00, m: 1.20, lv: 2 },
    { k: 'uncial', s: 0.89, w: 1.21, m: 1.02, lv: 2, d: 1 },
    { k: 'pixel', s: 1.10, w: 1.08, m: 1.20, lv: 0, d: 1 },
    { k: 'stencil', s: 1.00, w: 1.00, m: 1.20, lv: 1, d: 1 },
    { k: 'elite', s: 0.98, w: 0.97, m: 1.20, lv: 0, d: 1 },
    { k: 'wetpaint', s: 0.82, w: 1.13, m: 1.20, lv: 2, d: 1 },
    { k: 'puddles', s: 0.80, w: 1.13, m: 1.20, lv: 2 }
  ];
  var DEFAULT_FONTS = FONTS.filter(function (f) { return f.d; }).map(function (f) { return f.k; });
  var chosen = P.load('fonts', null);
  if (!chosen || !chosen.length) chosen = DEFAULT_FONTS.slice();
  function chosenFonts() {
    var c = FONTS.filter(function (f) { return chosen.indexOf(f.k) >= 0; });
    return c.length >= 2 ? c : FONTS.filter(function (f) { return f.d; });
  }
  var LETTERS = 'a ą b c č d e ę ė f g h i į y j k l m n o p r s š t u ų ū v z ž q w x'.split(' ');
  var EN = { q: 1, w: 1, x: 1 };
  // letters that look alike (lower case / capitals) — used for distractors and the odd-one-out
  var LOOK = {
    a: 'ąoeqd', ą: 'aęų', b: 'dph', c: 'čeo', č: 'cšž', d: 'bqa', e: 'ėęc', ę: 'eėą', ė: 'eęi',
    f: 'tl', g: 'qyp', h: 'nkb', i: 'įjl', į: 'iją', y: 'vjg', j: 'iįy', k: 'hx', l: 'it', m: 'nw',
    n: 'umh', o: 'acą', p: 'qbd', r: 'nv', s: 'šz', š: 'sž', t: 'fl', u: 'nųū', ų: 'uūą', ū: 'uų',
    v: 'yuw', z: 'žs', ž: 'zš', q: 'pgd', w: 'mv', x: 'kz'
  };
  var LOOK_UP = {
    A: 'ĄHR', Ą: 'AĘ', B: 'PRD', C: 'ČGO', Č: 'CŠ', D: 'OBP', E: 'ĖĘF', Ę: 'EĖ', Ė: 'EĘ', F: 'EPT',
    G: 'CO', H: 'NK', I: 'ĮLJ', Į: 'IJ', Y: 'VX', J: 'IĮ', K: 'XH', L: 'IT', M: 'NW', N: 'MH',
    O: 'QDC', P: 'RBF', R: 'PB', S: 'ŠZ', Š: 'SŽ', T: 'FI', U: 'ŲŪV', Ų: 'UŪ', Ū: 'UŲ', V: 'YUW',
    Z: 'ŽS', Ž: 'ZŠ', Q: 'OG', W: 'MV', X: 'KY'
  };
  var WORDS = 'namas medis lapas batas saulė žuvis katė pelė antis avis varlė knyga lova ledai morka pilis upė šuo ranka karvė rožė ežys laivas gaidys'.split(' ');

  function fileKey(s) {
    var out = '';
    for (var i = 0; i < s.length; i++) { var c = s.charCodeAt(i); out += c < 128 ? s[i] : 'u' + ('000' + c.toString(16)).slice(-4); }
    return out;
  }
  function rnd(n) { return Math.floor(Math.random() * n); }
  function pick(a) { return a[rnd(a.length)]; }
  function shuffle(a) { a = a.slice(); for (var i = a.length - 1; i > 0; i--) { var j = rnd(i + 1), t = a[i]; a[i] = a[j]; a[j] = t; } return a; }
  function up(c) { return c.toUpperCase(); }
  function letterClip(c) { return 'l-' + fileKey(c.toLowerCase()); }
  function wordClip(w) { return 'w-' + fileKey(w); }
  // praise only now and then: a voice after every round is too much talk
  function bravo() { return Math.random() < 0.3 ? ['bravo' + (1 + rnd(3))] : []; }

  // ------------------------------------------------------------------ progress
  var MODES = ['find', 'pairs', 'case', 'odd', 'read', 'words'];
  var prog = P.load('prog', {});           // { mode: correct rounds }
  // Level = rounds played (6 per level) plus a bump from how he really does: 12 answers ≥ 90 % right
  // first time → harder (bump +1), ≤ 50 % → easier. Logged, so too-easy modes show in the learning log.
  var bump = P.load('bump', {}), win = P.load('win', {});
  function level(m) { return Math.max(0, Math.min(2, Math.floor((prog[m] || 0) / 6) + (bump[m] || 0))); }
  function judge(m, first) {
    var w = win[m] || (win[m] = []); w.push(first ? 1 : 0);
    if (w.length >= 12) {
      var r = w.reduce(function (a, b) { return a + b; }, 0) / w.length, before = level(m);
      if (r >= 0.9) bump[m] = Math.min(2, (bump[m] || 0) + 1);
      else if (r <= 0.5) bump[m] = Math.max(-1, (bump[m] || 0) - 1);
      win[m] = [];
      if (level(m) !== before || r >= 0.9) P.score.log('level', { mode: m, rate: +r.toFixed(2), from: before, to: level(m), bump: bump[m] || 0, atMax: before === 2 && r >= 0.9 });
      P.save('bump', bump);
    }
    P.save('win', win);
  }
  // Per font: how often he gets it right first time. Fonts he always reads go to the back of the line.
  var fstat = P.load('fstat', {});
  function fontSeen(k, ok) { var f = fstat[k] || (fstat[k] = [0, 0]); f[0]++; if (ok) f[1]++; if (f[0] > 40) { f[0] = Math.round(f[0] / 2); f[1] = Math.round(f[1] / 2); } P.save('fstat', fstat); }
  function easiness(f) { var s = fstat[f.k]; return s && s[0] >= 5 ? s[1] / s[0] : 0.6; }
  // one answer: score, log the font, adapt
  var qMiss = false;
  function answer(ok, t, info) {
    var f = t && t._font;
    info.font = f; info.level = level(mode); info.mode = mode;
    if (ok) { P.score.good(info); judge(mode, !qMiss); if (f) fontSeen(f, !qMiss); qMiss = false; }
    else { P.score.bad(info); if (f) fontSeen(f, false); qMiss = true; }
  }
  function fontsFor(m) {
    var l = level(m), all = chosenFonts(), pool = all.filter(function (f) { return f.lv <= l; });
    return pool.length >= 4 ? pool : all;
  }
  // n different fonts (repeats only if the pool is smaller than n)
  function someFonts(m, n) {
    // shuffled, then the fonts he gets wrong more often (or hasn't seen) move to the front
    var pool = shuffle(fontsFor(m)).map(function (f) { return [f, (1 - easiness(f)) + Math.random() * 0.5]; })
      .sort(function (a, b) { return b[1] - a[1]; }).map(function (x) { return x[0]; }), out = [];
    // from level 1 on, make sure at least one of the newest fonts shows up
    var l = level(m);
    if (l > 0) { var fresh = pool.filter(function (f) { return f.lv === l; }); if (fresh.length) { pool.splice(pool.indexOf(fresh[0]), 1); pool.unshift(fresh[0]); } }
    for (var i = 0; i < n; i++) out.push(pool[i % pool.length]);
    return shuffle(out);
  }
  function letterPool(m) {
    // English letters only from level 1, and rarer
    return LETTERS.filter(function (c) { return !EN[c] || level(m) > 0; });
  }

  // ------------------------------------------------------------------ dom helpers
  var menuEl = document.getElementById('menu'), mainEl = document.getElementById('main');
  var promptEl = document.getElementById('prompt'), menuBtn = document.getElementById('menuBtn');
  var mode = null, busy = false, introClip = null, promptClips = [];

  function el(tag, cls, parent) { var e = document.createElement(tag); if (cls) e.className = cls; if (parent) parent.appendChild(e); return e; }
  function tile(text, font, parent, isWord) {
    var t = el('div', 'tile' + (isWord ? ' word' : ''), parent);
    var s = el('span', '', t);
    s.textContent = text;
    s.style.fontFamily = 'f-' + font.k; t._font = font.k;
    t.style.setProperty('--s', font.s); t.style.setProperty('--m', font.m); t.style.setProperty('--w', font.w);
    if (isWord) t.style.setProperty('--n', Math.max(4, text.length));
    return t;
  }
  function tap(node, fn) {
    node.addEventListener('pointerdown', function (e) { e.preventDefault(); if (P.paused) return; fn(e); });
  }
  function say(clips) { K.say(clips); }
  function setPrompt(letter, font) {
    promptEl.className = letter ? '' : 'speaker';
    promptEl.textContent = letter || '';
    promptEl.style.fontFamily = font ? 'f-' + font.k : '';
  }
  tap(promptEl, function () { if (promptClips.length) say(promptClips); });
  tap(menuBtn, function () { showMenu(); });

  function roundWon() {
    busy = true; K.noHint();
    prog[mode] = (prog[mode] || 0) + 1; P.save('prog', prog);
    K.later(function () {
      if (K.addStar()) K.celebrate(next); else K.later(next, 500);
    }, 900);
    function next() { busy = false; startRound(); }
  }

  // ------------------------------------------------------------------ menu
  var CARDS = {
    find: { cls: 'L', lbl: 'Rask visas', face: function (f) { return gl('a', 'nunito') + gl('a', 'lora') + gl('a', 'caveat'); } },
    pairs: { cls: 'L', lbl: 'Sujunk', face: function () { return gl('g', 'andika') + '<i class="dash"></i>' + gl('g', 'playfair'); } },
    case: { cls: 'L', lbl: 'Didelė – maža', face: function () { return gl('R', 'slab') + '<i class="dash"></i>' + gl('r', 'kalam'); } },
    odd: { cls: 'L', lbl: 'Kuri kitokia?', face: function () { return gl('b', 'nunito') + gl('b', 'dancing') + '<span class="odd" style="font-family:f-mali">d</span>'; } },
    read: { cls: 'W', lbl: 'Skaityk', face: function () { return gl('katė', 'patrick') + '<img src="img/katu0117.jpg" alt="">'; } },
    words: { cls: 'W', lbl: 'Žodžiai', face: function () { return '<div class="face w">' + gl('namas', 'nunito') + gl('namas', 'dancing') + '</div>'; }, raw: true }
  };
  function gl(t, k) { return '<span style="font-family:f-' + k + '">' + t + '</span>'; }

  function buildMenu() {
    menuEl.innerHTML = '';
    MODES.forEach(function (m) {
      var c = CARDS[m], card = el('div', 'card ' + c.cls, menuEl);
      if (c.raw) card.innerHTML = c.face(); else { var f = el('div', 'face', card); f.innerHTML = c.face(); }
      el('div', 'lbl', card).textContent = c.lbl;
      var lv = el('div', 'lvl', card);
      for (var i = 0; i < 3; i++) el('i', i <= level(m) ? 'on' : '', lv);
      tap(card, function () { startMode(m); });
    });
  }
  // ------------------------------------------------------------------ parent: font picker
  var fontBtn = document.getElementById('fontBtn'), fontsEl = document.getElementById('fonts');
  var flist = document.getElementById('flist'), fcount = document.getElementById('fcount'), holdT = 0;
  fontBtn.addEventListener('pointerdown', function (e) {
    e.preventDefault(); e.stopPropagation();
    if (P.paused) return;
    fontBtn.classList.add('hold');
    clearTimeout(holdT); holdT = setTimeout(function () { fontBtn.classList.remove('hold'); openFonts(); }, 1500);
  });
  ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (ev) {
    fontBtn.addEventListener(ev, function () { clearTimeout(holdT); fontBtn.classList.remove('hold'); });
  });
  function openFonts() {
    K.stop(); K.noHint();
    flist.innerHTML = '';
    FONTS.forEach(function (f) {
      var o = el('div', 'fopt', flist);
      o.textContent = 'Aa gą'; o.style.fontFamily = 'f-' + f.k; o.style.fontSize = Math.round(34 * Math.min(f.s, 1.25 * f.m)) + 'px';
      o.dataset.k = f.k;
      o.addEventListener('click', function () {          // click, not pointerdown: the list scrolls
        var i = chosen.indexOf(f.k);
        if (i >= 0) { if (chosen.length <= 4) { K.shake(o); P.tone(220, { dur: 0.12, vol: 0.1 }); return; } chosen.splice(i, 1); }
        else chosen.push(f.k);
        P.save('fonts', chosen); syncFonts();
      });
    });
    syncFonts();
    fontsEl.classList.remove('hide');
  }
  function syncFonts() {
    for (var i = 0; i < flist.children.length; i++) flist.children[i].classList.toggle('on', chosen.indexOf(flist.children[i].dataset.k) >= 0);
    fcount.textContent = chosen.length + ' / ' + FONTS.length;
  }
  fontsEl.querySelector('.bar').addEventListener('click', function (e) {
    var a = e.target.closest('[data-a]'); if (!a) return;
    if (a.dataset.a === 'def') chosen = DEFAULT_FONTS.slice();
    else if (a.dataset.a === 'all') chosen = FONTS.map(function (f) { return f.k; });
    else if (a.dataset.a === 'ok') { fontsEl.classList.add('hide'); buildMenu(); return; }
    P.save('fonts', chosen); syncFonts();
  });

  function showMenu() {
    K.stop(); K.noHint(); K.clearTimers(); busy = false; mode = null;
    buildMenu();
    menuEl.classList.remove('hide'); fontBtn.classList.remove('hide');
  }
  function startMode(m) {
    mode = m; P.save('mode', m); P.score.mode(m); qMiss = false;
    menuEl.classList.add('hide'); fontBtn.classList.add('hide');
    introClip = 'intro-' + m;
    startRound(true);
  }
  function startRound(first) {
    mainEl.innerHTML = ''; busy = false;
    ROUNDS[mode](first);
  }
  // the spoken instruction plays only the first time a mode is ever opened; after that just the
  // round's own clip (the letter to find). The speaker button replays it; an idle child hears it once.
  var heard = P.load('heard', {});
  function prompt(clips, first) {
    promptClips = [introClip].concat(clips || []);
    if (first && !heard[mode]) { heard[mode] = 1; P.save('heard', heard); say(promptClips); }
    else if (clips && clips.length) say(clips);
    K.hint(function () { K.noHint(); say(promptClips); });
  }

  // ------------------------------------------------------------------ mode: find all copies
  function roundFind(first) {
    var l = level('find');
    var n = [8, 10, 12][l], want = [3, 4, 4][l];
    var target = pick(letterPool('find'));
    var capital = l > 0 && Math.random() < 0.35;
    var show = capital ? up(target) : target;
    var look = (capital ? LOOK_UP[show] : LOOK[target]) || '';
    var others = [];
    while (others.length < n - want) {
      var c = Math.random() < 0.55 && look ? pick(look.split('')) : pick(letterPool('find'));
      if (capital && c === c.toLowerCase()) c = up(c);
      if (c !== show && (!EN[c.toLowerCase()] || l > 0)) others.push(c);
    }
    var fonts = someFonts('find', n);
    var items = shuffle(Array.apply(null, Array(want)).map(function () { return show; }).concat(others));
    setPrompt(show, FONTS[0]);
    var cols = P.orientation() === 'portrait' ? 3 : (n === 8 ? 4 : n === 10 ? 5 : 4);
    var grid = el('div', 'grid', mainEl);
    grid.style.gridTemplateColumns = 'repeat(' + cols + ', 1fr)';
    grid.style.gridTemplateRows = 'repeat(' + Math.ceil(n / cols) + ', 1fr)';
    var left = want;
    items.forEach(function (c, i) {
      var t = tile(c, fonts[i], grid);
      tap(t, function () {
        if (busy || t.classList.contains('ok')) return;
        if (c === show) {
          answer(true, t, { item: show, options: n - (want - left) });
          t.classList.add('ok', 'pop'); K.ok(); left--;
          say([letterClip(c)].concat(left === 0 ? bravo() : [])); if (left === 0) roundWon();
        } else { answer(false, t, { item: show, picked: c, options: n - (want - left) }); K.oops(); K.shake(t); say(letterClip(c)); }
      });
    });
    prompt([letterClip(show)], first);
  }

  // ------------------------------------------------------------------ link modes (pairs, case, words)
  // a: items on side A, b: matching items on side B (same order); fa/fb: fonts per item
  function linkBoard(a, b, fa, fb, isWord, clipOf) {
    var wrap = el('div', 'link', mainEl);
    var sa = el('div', 'side', wrap), svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), sb;
    wrap.appendChild(svg); sb = el('div', 'side', wrap);
    var order = shuffle(a.map(function (_, i) { return i; }));
    var tilesA = a.map(function (x, i) { var t = tile(x, fa[i], sa, isWord); t._i = i; t._side = 0; return t; });
    var tilesB = order.map(function (i) { var t = tile(b[i], fb[i], sb, isWord); t._i = i; t._side = 1; return t; });
    var sel = null, draft = null, left = a.length;
    function center(t) {
      var r = t.getBoundingClientRect(), w = wrap.getBoundingClientRect(), port = P.orientation() === 'portrait';
      // anchor at the edge facing the other side
      if (port) return { x: (t._side ? r.left : r.right) - w.left, y: r.top + r.height / 2 - w.top };
      return { x: r.left + r.width / 2 - w.left, y: (t._side ? r.top : r.bottom) - w.top };
    }
    function line(p, q, cls) {
      var ln = document.createElementNS('http://www.w3.org/2000/svg', 'line');
      ln.setAttribute('x1', p.x); ln.setAttribute('y1', p.y); ln.setAttribute('x2', q.x); ln.setAttribute('y2', q.y);
      if (cls) ln.setAttribute('class', cls);
      svg.appendChild(ln); return ln;
    }
    function clearSel() { if (sel) sel.classList.remove('sel'); sel = null; if (draft) { draft.remove(); draft = null; } }
    function attempt(t) {
      if (!sel || t._side === sel._side) return false;
      var x = sel, y = t; clearSel();
      if (x._i === y._i) {
        x.classList.add('ok', 'pop'); y.classList.add('ok', 'pop');
        answer(true, y, { item: String(a[x._i]), font2: x._font, options: left });
        line(center(x), center(y)); K.ok(); left--;
        say([clipOf(x._i)].concat(left === 0 ? bravo() : [])); if (left === 0) roundWon();
      } else { answer(false, y, { item: String(a[x._i]), picked: String(b[y._i]), font2: x._font, options: left }); K.oops(); K.shake(x); K.shake(y); }
      return true;
    }
    tilesA.concat(tilesB).forEach(function (t) {
      tap(t, function (e) {
        if (busy || t.classList.contains('ok')) return;
        if (attempt(t)) return;
        clearSel(); sel = t; t.classList.add('sel'); P.tone(520, { dur: 0.08, vol: 0.15 });
        try { wrap.setPointerCapture(e.pointerId); } catch (err) { /* ignore */ }
      });
    });
    // drag from a tile to its partner also works
    wrap.addEventListener('pointermove', function (e) {
      if (!sel || !e.buttons) return;
      var w = wrap.getBoundingClientRect(), p = { x: e.clientX - w.left, y: e.clientY - w.top };
      if (!draft) draft = line(center(sel), p, 'draft');
      draft.setAttribute('x2', p.x); draft.setAttribute('y2', p.y);
    });
    wrap.addEventListener('pointerup', function (e) {
      if (draft) { draft.remove(); draft = null; } else return;
      var hit = document.elementFromPoint(e.clientX, e.clientY);
      while (hit && hit !== wrap && !hit.classList.contains('tile')) hit = hit.parentNode;
      if (hit && hit !== wrap && hit !== sel && !hit.classList.contains('ok')) attempt(hit);
    });
  }
  function nItems(m) { return level(m) === 0 ? 3 : 4; }
  function distinct(pool, n) { return shuffle(pool).slice(0, n); }

  function roundPairs(first) {
    var n = nItems('pairs'), l = level('pairs');
    // pick letters that look alike, so the fonts really have to be read
    var base = pick(letterPool('pairs')), set = [base];
    (LOOK[base] || '').split('').forEach(function (c) { if (set.length < n && set.indexOf(c) < 0 && (!EN[c] || l > 0)) set.push(c); });
    while (set.length < n) { var c = pick(letterPool('pairs')); if (set.indexOf(c) < 0) set.push(c); }
    set = shuffle(set);
    var capital = l > 1 && Math.random() < 0.4;
    if (capital) set = set.map(up);
    var fa = someFonts('pairs', n), fb = someFonts('pairs', n);
    for (var i = 0; i < n; i++) if (fb[i] === fa[i]) fb[i] = pick(fontsFor('pairs').filter(function (f) { return f !== fa[i]; }));
    setPrompt(null);
    linkBoard(set, set, fa, fb, false, function (i) { return letterClip(set[i]); });
    prompt([], first);
  }

  function roundCase(first) {
    var n = nItems('case');
    var set = distinct(letterPool('case'), n);
    var fa = someFonts('case', n), fb = someFonts('case', n);
    setPrompt(null);
    linkBoard(set.map(up), set, fa, fb, false, function (i) { return letterClip(set[i]); });
    prompt([], first);
  }

  function roundWords(first) {
    var n = Math.min(3, nItems('words'));     // words are long: at most 3 pairs fit nicely
    if (level('words') > 0 && P.orientation() === 'portrait') n = 4;
    var set = distinct(WORDS, n);
    var fa = someFonts('words', n), fb = someFonts('words', n);
    for (var i = 0; i < n; i++) if (fb[i] === fa[i]) fb[i] = pick(fontsFor('words').filter(function (f) { return f !== fa[i]; }));
    setPrompt(null);
    linkBoard(set, set, fa, fb, true, function (i) { return wordClip(set[i]); });
    prompt([], first);
  }

  // ------------------------------------------------------------------ mode: odd one out
  function roundOdd(first) {
    var l = level('odd'), n = l === 2 ? 6 : 4;
    var capital = Math.random() < (l === 0 ? 0.25 : 0.4);
    var keys = Object.keys(capital ? LOOK_UP : LOOK).filter(function (c) { return !EN[c.toLowerCase()] || l > 0; });
    var same = pick(keys), odd = pick((capital ? LOOK_UP : LOOK)[same].split('').filter(function (c) { return !EN[c.toLowerCase()] || l > 0; }));
    var fonts = someFonts('odd', n);
    var items = shuffle(Array.apply(null, Array(n - 1)).map(function () { return same; }).concat([odd]));
    setPrompt(null);
    var grid = el('div', 'grid', mainEl), port = P.orientation() === 'portrait';
    var cols = n === 4 ? (port ? 2 : 4) : (port ? 2 : 3);
    grid.style.gridTemplateColumns = 'repeat(' + cols + ', 1fr)';
    grid.style.gridTemplateRows = 'repeat(' + Math.ceil(n / cols) + ', 1fr)';
    var tries = 0;
    items.forEach(function (c, i) {
      var t = tile(c, fonts[i], grid);
      tap(t, function () {
        if (busy) return;
        if (c === odd) {
          answer(true, t, { item: odd, same: same, options: n });
          t.classList.add('ok', 'pop'); K.ok(); say([letterClip(odd)].concat(bravo()));
          Array.prototype.forEach.call(grid.children, function (x) { if (x !== t) x.classList.add('gone'); });
          roundWon();
        } else {
          answer(false, t, { item: odd, same: same, options: n });
          K.oops(); K.shake(t); tries++;
          say(letterClip(same));                    // "this one is <same>" — helps notice the other
          if (tries >= 2) Array.prototype.forEach.call(grid.children, function (x) { if (x.textContent === odd) K.pulse(x); });
        }
      });
    });
    prompt([], first);
  }

  // ------------------------------------------------------------------ mode: read the word, tap the picture
  function roundRead(first) {
    var word = pick(WORDS), font = someFonts('read', 1)[0];
    var choices = shuffle([word].concat(distinct(WORDS.filter(function (w) { return w !== word; }), 2)));
    setPrompt(null);
    var box = el('div', 'read', mainEl);
    var readTile = tile(word, font, box, true);
    var pics = el('div', 'pics', box), tries = 0;
    choices.forEach(function (w) {
      var p = el('div', 'pic', pics);
      p.style.backgroundImage = 'url(img/' + fileKey(w) + '.jpg)';
      tap(p, function () {
        if (busy || p.classList.contains('gone')) return;
        if (w === word) {
          answer(true, readTile, { item: word, options: 3 });
          p.classList.add('ok'); K.ok(); say([wordClip(word)].concat(bravo()));
          Array.prototype.forEach.call(pics.children, function (x) { if (x !== p) x.classList.add('gone'); });
          roundWon();
        } else {
          answer(false, readTile, { item: word, picked: w, options: 3 });
          K.oops(); K.shake(p); p.classList.add('gone'); tries++;
          if (tries >= 2) say(wordClip(word));     // after two misses, read it aloud as help
        }
      });
    });
    prompt([], first);
  }

  var ROUNDS = { find: roundFind, pairs: roundPairs, 'case': roundCase, odd: roundOdd, read: roundRead, words: roundWords };

  // ------------------------------------------------------------------ start
  K.stars(document.getElementById('stars'));
  buildMenu(); fontBtn.classList.remove('hide');
  P.onStart(function () {
    K.preload(['bravo1', 'bravo2', 'bravo3']);
  });
  // re-lay out a round when the tablet is turned (link lines and grids depend on orientation)
  var lastOr = P.orientation();
  P.onResize(function () {
    var o = P.orientation();
    if (o === lastOr) return;
    lastOr = o;
    if (mode && !busy) startRound();
  });
  // a pause clears the timers, so a won round waiting for its next one would stall: move on
  P.onResume(function () { if (mode && busy) startRound(); });
})();
