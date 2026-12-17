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
  // k: CSS family suffix, s: size factor (handwriting fonts draw small), lv: from which level it appears
  var FONTS = [
    { k: 'nunito', s: 1, lv: 0 }, { k: 'lora', s: 1.05, lv: 0 }, { k: 'slab', s: 1, lv: 0 },
    { k: 'patrick', s: 1.12, lv: 0 }, { k: 'andika', s: 1, lv: 0 }, { k: 'mali', s: 1, lv: 1 },
    { k: 'courier', s: 1, lv: 1 }, { k: 'playfair', s: 1.05, lv: 1 }, { k: 'kalam', s: 1.08, lv: 1 },
    { k: 'caveat', s: 1.3, lv: 2 }, { k: 'dancing', s: 1.2, lv: 2 }
  ];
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
  function bravo() { return 'bravo' + (1 + rnd(3)); }

  // ------------------------------------------------------------------ progress
  var MODES = ['find', 'pairs', 'case', 'odd', 'read', 'words'];
  var prog = P.load('prog', {});           // { mode: correct rounds }
  function level(m) { return Math.min(2, Math.floor((prog[m] || 0) / 6)); }
  function fontsFor(m) { var l = level(m); return FONTS.filter(function (f) { return f.lv <= l; }); }
  // n different fonts (repeats only if the pool is smaller than n)
  function someFonts(m, n) {
    var pool = shuffle(fontsFor(m)), out = [];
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
    s.style.fontFamily = 'f-' + font.k;
    t.style.setProperty('--s', font.s);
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
  tap(menuBtn, function () { showMenu(true); });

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
  function showMenu(talk) {
    K.stop(); K.noHint(); K.clearTimers(); busy = false; mode = null;
    buildMenu();
    menuEl.classList.remove('hide');
    if (talk) say('pick');
  }
  function startMode(m) {
    mode = m; P.save('mode', m);
    menuEl.classList.add('hide');
    introClip = 'intro-' + m;
    startRound(true);
  }
  function startRound(first) {
    mainEl.innerHTML = ''; busy = false;
    ROUNDS[mode](first);
  }
  // say the intro (first round) then the round's own clips; idle hint repeats the prompt
  function prompt(clips, first) {
    promptClips = [introClip].concat(clips || []);
    if (first) say(promptClips); else if (clips && clips.length) say(clips);
    K.hint(function () { say(promptClips); });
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
          t.classList.add('ok', 'pop'); K.ok(); left--;
          if (left === 0) { say(bravo()); roundWon(); } else say(letterClip(c));
        } else { K.oops(); K.shake(t); say(letterClip(c)); }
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
        line(center(x), center(y)); K.ok(); left--;
        if (left === 0) { say(bravo()); roundWon(); } else say(clipOf(x._i));
      } else { K.oops(); K.shake(x); K.shake(y); }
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
          t.classList.add('ok', 'pop'); K.ok(); say([letterClip(odd), bravo()]);
          Array.prototype.forEach.call(grid.children, function (x) { if (x !== t) x.classList.add('gone'); });
          roundWon();
        } else {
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
    tile(word, font, box, true);
    var pics = el('div', 'pics', box), tries = 0;
    choices.forEach(function (w) {
      var p = el('div', 'pic', pics);
      p.style.backgroundImage = 'url(img/' + fileKey(w) + '.jpg)';
      tap(p, function () {
        if (busy || p.classList.contains('gone')) return;
        if (w === word) {
          p.classList.add('ok'); K.ok(); say([wordClip(word), bravo()]);
          Array.prototype.forEach.call(pics.children, function (x) { if (x !== p) x.classList.add('gone'); });
          roundWon();
        } else {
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
  buildMenu();
  P.onStart(function () {
    K.preload(['pick', 'bravo1', 'bravo2', 'bravo3']);
    say('pick');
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
