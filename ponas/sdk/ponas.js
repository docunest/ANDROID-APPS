/*
 * ponas.js — shared kit for every Ponas game. Do not copy it into a game folder:
 * tools/build-site.mjs puts it next to each game's index.html. Include it with
 *
 *   <script src="ponas.js"></script>
 *
 * It adds, on every game:
 *   - an orange PAUSE button (top-left) and a CLOSE button (top-right), always visible;
 *   - a start overlay with a big ▶ (this first tap also unlocks sound);
 *   - a pause overlay with a big ▶ to resume (also shown when the app goes to background).
 *
 * API (all optional):
 *   Ponas.id                      game id, from the URL /games/<id>/
 *   Ponas.inApp                   true inside the tablet app, false in a normal browser
 *   Ponas.onStart(fn)             called once, after the first ▶ tap
 *   Ponas.onPause(fn) / Ponas.onResume(fn)
 *   Ponas.paused                  true while paused
 *   Ponas.save(key, value) / Ponas.load(key, fallback) / Ponas.clear()   localStorage, prefixed "<id>:"
 *   Ponas.audio()                 shared AudioContext (null before the first tap)
 *   Ponas.tone(freq, {delay, dur, type, vol})   quick beep
 *   Ponas.onResize(fn)            fn(width, height, orientation) now and on every resize/rotation
 *   Ponas.orientation()           'landscape' | 'portrait'
 *   Ponas.close()                 back to the home screen (app) or the game list (browser)
 *   Ponas.net.channel(room?)      multiplayer via ntfy.sh (needs "network": ["ntfy.sh"] in meta.json)
 *        -> { send(data), on(fn(data, msg)), onStatus(fn(ok)), close(), topic, me }
 *
 * Suns (owner 2026-12-19): learning games earn suns, fun games spend them (1 sun = 2 min of play).
 *   Ponas.score.good(info) / Ponas.score.bad(info)   every answer in a learning game (see SCORING below)
 *   Ponas.score.round(info)       optional: a new question starts (resets the bad-apple loader)
 *   Ponas.score.mode(name)        optional: which mode/lesson is on (logged, and the learning plan can boost it)
 *   Ponas.score.config({ perSun })   optional per game: net pluses for one sun (default 6)
 *   Ponas.score.stats()           { n, firstTry } recent first-try accuracy of this game (for adapting difficulty)
 *   Ponas.score.log(type, data)   any extra event for calibration (font used, level change…)
 *   Ponas.wallet.suns()           suns in the wallet
 *   info: { item, options (how many choices), level, ...anything useful for calibration }
 */
(function () {
  'use strict';
  if (window.Ponas) return;

  var m = location.pathname.match(/\/games\/([a-z0-9-]+)\//);
  var id = m ? m[1] : 'game';
  var inApp = typeof window.PonasApp !== 'undefined';
  var NTFY = 'https://ntfy.sh/';
  var TOPIC_PREFIX = 'bimmer-car-93204-lit-';

  var P = {
    id: id,
    inApp: inApp,
    paused: false,
    started: false,
    version: '1'
  };
  var startFns = [], pauseFns = [], resumeFns = [], resizeFns = [];
  function call(list, args) {
    for (var i = 0; i < list.length; i++) {
      try { list[i].apply(null, args || []); } catch (e) { console.error(e); }
    }
  }

  // ---------- storage ----------
  P.save = function (key, value) {
    try { localStorage.setItem(id + ':' + key, JSON.stringify(value)); } catch (e) { /* full or blocked */ }
  };
  P.load = function (key, fallback) {
    try {
      var v = localStorage.getItem(id + ':' + key);
      return v === null ? fallback : JSON.parse(v);
    } catch (e) { return fallback; }
  };
  P.clear = function () {
    try {
      for (var i = localStorage.length - 1; i >= 0; i--) {
        var k = localStorage.key(i);
        if (k && k.indexOf(id + ':') === 0) localStorage.removeItem(k);
      }
    } catch (e) { /* ignore */ }
  };

  // ---------- audio ----------
  var ac = null;
  function unlockAudio() {
    if (!ac) {
      var C = window.AudioContext || window.webkitAudioContext;
      if (C) ac = new C();
    }
    if (ac && ac.state === 'suspended' && !P.paused) ac.resume();
  }
  P.audio = function () { return ac; };
  P.tone = function (freq, o) {
    o = o || {};
    if (!ac || P.paused) return;
    var t = ac.currentTime + (o.delay || 0), dur = o.dur || 0.2;
    var osc = ac.createOscillator(), g = ac.createGain();
    osc.type = o.type || 'sine';
    osc.frequency.setValueAtTime(freq, t);
    g.gain.setValueAtTime(0.0001, t);
    g.gain.exponentialRampToValueAtTime(o.vol || 0.25, t + 0.02);
    g.gain.exponentialRampToValueAtTime(0.0001, t + dur);
    osc.connect(g); g.connect(ac.destination);
    osc.start(t); osc.stop(t + dur + 0.05);
  };

  // ---------- layout ----------
  P.orientation = function () { return window.innerWidth >= window.innerHeight ? 'landscape' : 'portrait'; };
  P.onResize = function (fn) {
    resizeFns.push(fn);
    fn(window.innerWidth, window.innerHeight, P.orientation());
  };
  var resizeTimer = 0;
  window.addEventListener('resize', function () {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () {
      call(resizeFns, [window.innerWidth, window.innerHeight, P.orientation()]);
    }, 60);
  });

  // ---------- lifecycle ----------
  P.onStart = function (fn) { if (P.started) fn(); else startFns.push(fn); };
  P.onPause = function (fn) { pauseFns.push(fn); };
  P.onResume = function (fn) { resumeFns.push(fn); };

  P.pause = function () {
    if (!P.started || P.paused) return;
    P.paused = true;
    document.documentElement.classList.add('ponas-paused');
    if (ac && ac.state === 'running') ac.suspend();
    show(pauseOverlay);
    call(pauseFns);
  };
  P.resume = function () {
    if (!P.paused) return;
    P.paused = false;
    document.documentElement.classList.remove('ponas-paused');
    hide(pauseOverlay);
    unlockAudio();
    call(resumeFns);
  };
  P.close = function () {
    if (inApp) {
      try { window.PonasApp.close(); return; } catch (e) { /* fall through */ }
    }
    location.href = '../../index.html';
  };

  function start() {
    if (P.started) return;
    P.started = true;
    unlockAudio();
    hide(startOverlay);
    var fns = startFns; startFns = [];
    call(fns);
  }

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) P.pause();
  });
  document.addEventListener('contextmenu', function (e) { e.preventDefault(); });
  // Any tap unlocks audio (some games play sounds before ▶ in the browser).
  document.addEventListener('pointerdown', unlockAudio, true);

  // ---------- UI: buttons + overlays (icons only) ----------
  var css =
    'html,body{margin:0;height:100%;overflow:hidden;touch-action:none;-webkit-user-select:none;user-select:none;' +
    '-webkit-tap-highlight-color:transparent;-webkit-touch-callout:none;overscroll-behavior:none}' +
    'html.ponas-paused *{animation-play-state:paused!important}' +
    '.ponas-btn{position:fixed;top:8px;z-index:2147483600;width:56px;height:56px;border-radius:50%;border:0;padding:0;' +
    'display:flex;align-items:center;justify-content:center;box-shadow:0 3px 0 rgba(0,0,0,.25);touch-action:none}' +
    '.ponas-btn svg{width:30px;height:30px;display:block;pointer-events:none}' +
    '#ponas-pause{left:8px;background:#FB8C00}' +
    '#ponas-close{right:8px;background:#ECEFF1}' +
    '.ponas-ov{position:fixed;inset:0;z-index:2147483640;background:rgba(0,0,0,.45);display:flex;' +
    'align-items:center;justify-content:center;touch-action:none}' +
    '.ponas-ov.ponas-hidden{display:none}' +
    '.ponas-play{width:min(44vmin,180px);height:min(44vmin,180px);border-radius:50%;background:#43A047;' +
    'box-shadow:0 8px 0 #2E7D32;display:flex;align-items:center;justify-content:center;' +
    'animation:ponas-pulse 1.6s ease-in-out infinite}' +
    '.ponas-play svg{width:52%;height:52%;margin-left:8%}' +
    '#ponas-start .ponas-play{background:#43A047}' +
    '.ponas-ov .ponas-mini{position:fixed;top:8px;right:8px}' +
    '@keyframes ponas-pulse{0%,100%{transform:scale(1)}50%{transform:scale(1.07)}}' +
    'html.ponas-paused .ponas-play{animation-play-state:running!important}';

  var ICON_PAUSE = '<svg viewBox="0 0 24 24"><rect x="5" y="4" width="5" height="16" rx="1.5" fill="#fff"/><rect x="14" y="4" width="5" height="16" rx="1.5" fill="#fff"/></svg>';
  var ICON_CLOSE = '<svg viewBox="0 0 24 24"><path d="M6 6L18 18M18 6L6 18" stroke="#455A64" stroke-width="3.4" stroke-linecap="round"/></svg>';
  var ICON_PLAY = '<svg viewBox="0 0 24 24"><path d="M6 3.5v17a1 1 0 0 0 1.5.86l14-8.5a1 1 0 0 0 0-1.72l-14-8.5A1 1 0 0 0 6 3.5z" fill="#fff"/></svg>';

  var startOverlay, pauseOverlay;
  function el(tag, attrs, html) {
    var e = document.createElement(tag);
    for (var k in attrs) e.setAttribute(k, attrs[k]);
    if (html) e.innerHTML = html;
    return e;
  }
  function show(e) { if (e) e.classList.remove('ponas-hidden'); }
  function hide(e) { if (e) e.classList.add('ponas-hidden'); }
  function tap(e, fn) {
    e.addEventListener('pointerdown', function (ev) { ev.preventDefault(); ev.stopPropagation(); fn(); });
  }

  function buildUi() {
    var style = el('style', {});
    style.textContent = css;
    document.head.appendChild(style);

    var pauseBtn = el('button', { id: 'ponas-pause', 'class': 'ponas-btn', 'aria-label': 'pause' }, ICON_PAUSE);
    var closeBtn = el('button', { id: 'ponas-close', 'class': 'ponas-btn', 'aria-label': 'close' }, ICON_CLOSE);
    tap(pauseBtn, function () { if (P.started) P.pause(); });
    tap(closeBtn, function () { P.close(); });

    startOverlay = el('div', { id: 'ponas-start', 'class': 'ponas-ov' }, '<div class="ponas-play">' + ICON_PLAY + '</div>');
    pauseOverlay = el('div', { id: 'ponas-paused', 'class': 'ponas-ov ponas-hidden' }, '<div class="ponas-play">' + ICON_PLAY + '</div>');
    tap(startOverlay, start);
    tap(pauseOverlay, P.resume);

    document.body.appendChild(startOverlay);
    document.body.appendChild(pauseOverlay);
    // Buttons last so they stay on top of the game; close stays usable on overlays.
    document.body.appendChild(pauseBtn);
    document.body.appendChild(closeBtn);
    closeBtn.style.zIndex = '2147483647';
    buildSunUi(); chip(); sunsStart();
  }


  // =====================================================================================
  // SUNS: wallet, learning score (pluses and bad apples), play timer, learning plan, log
  // =====================================================================================
  // The wallet is shared by all games. On the tablet each game has its own origin, so it lives in
  // the app (window.PonasApp.kvGet/kvSet, Ponas app with the wallet bridge). In a browser all games
  // share one origin, so localStorage is shared too.
  var API = 'https://map-pal-mike-base.vercel.app';
  var bridge = inApp && typeof window.PonasApp.kvGet === 'function';
  function sget(k, fb) {
    try {
      var v = bridge ? window.PonasApp.kvGet(k) : localStorage.getItem('ponas:' + k);
      return v === null || v === undefined || v === '' ? fb : JSON.parse(v);
    } catch (e) { return fb; }
  }
  function sset(k, v) {
    try { var j = JSON.stringify(v); if (bridge) window.PonasApp.kvSet(k, j); else localStorage.setItem('ponas:' + k, j); } catch (e) { /* ignore */ }
  }
  // Parent settings (Ponas app → parent menu, or the learning plan from MapPal).
  var CFG = {
    playSec: 120,        // play time one sun buys
    learnSec: 120,       // cap: at least this much active learning per sun earned
    perSun: 6,           // net pluses for one sun
    dayMax: 20,          // most suns earned per day
    start: 3,            // suns in a brand-new wallet
    enforce: true,       // fun games cost suns (tablet with the wallet bridge)
    restBad: 3,          // rest when this many of the last 5 questions ended in a bad apple
    restMin: 10,         // that game then rests this many minutes
    learnMin: 10,        // learning time in one go before the moon is full and everything rests…
    bonusSec: 15,        // …plus this many seconds for every question right on the first try…
    learnMaxMin: 30,     // …up to this many minutes in all
    restAllMin: 15       // a second rest within 30 min: every learning game rests this long (0 = off)
  };
  var cfg = (function () { var c = sget('cfg', {}), o = {}; for (var k in CFG) o[k] = c && c[k] !== undefined ? c[k] : CFG[k]; return o; })();
  var enforce = cfg.enforce && (bridge || (!inApp && localStorage.getItem('ponas:testWallet') === '1'));
  function today() { var d = new Date(); return d.getFullYear() + '-' + (d.getMonth() + 1) + '-' + d.getDate(); }
  function wallet() {
    var w = sget('wallet', null);
    if (!w) w = { suns: cfg.start, day: today(), earned: 0, created: Date.now() };
    if (w.day !== today()) { w.day = today(); w.earned = 0; }
    return w;
  }
  P.wallet = {
    suns: function () { return wallet().suns; },
    shared: bridge || !inApp,
    add: function (n, why) { var w = wallet(); w.suns = Math.max(0, w.suns + n); sset('wallet', w); logEv('wallet', { n: n, why: why || '', suns: w.suns }); return w.suns; }
  };

  // ---------- time per day (home screen: "played today" and the stats page) ----------
  // days: { 'Y-M-D': { learn, play, other (seconds), earned, spent, games: { id: seconds } } }, 14 days kept.
  function dayRec(fn) {
    var d = sget('days', {}) || {}, k = today();
    var r = d[k] || (d[k] = { learn: 0, play: 0, other: 0, earned: 0, spent: 0, games: {} });
    fn(r);
    var keys = Object.keys(d).sort();
    while (keys.length > 14) delete d[keys.shift()];
    sset('days', d);
  }
  var pendSec = 0;
  function flushTime() {
    if (!pendSec || !meta) return;
    var n = pendSec, g = meta.group === 'learning' ? 'learn' : meta.group === 'fun' ? 'play' : 'other'; pendSec = 0;
    dayRec(function (r) { r[g] = (r[g] || 0) + n; r.games[id] = (r.games[id] || 0) + n; });
  }

  // ---------- event log → MapPal (/api/ponas/events), queued while offline ----------
  var sid = Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
  var device = sget('device', null);
  if (!device) { device = (inApp ? 'tab-' : 'web-') + Math.random().toString(36).slice(2, 10); sset('device', device); }
  var meta = null, canNet = false, seq = 0;
  // Events are kept in memory and written to the shared queue every few seconds (and on close), so an
  // answer never waits for a big write on the weak tablet.
  var mem = [];
  function logEv(t, d) {
    mem.push({ id: sid + '-' + (seq++), sid: sid, game: id, t: t, at: new Date().toISOString(), d: d || {} });
  }
  function persistLog() {
    if (!mem.length) return;
    var q = sget('logq', []).concat(mem); mem = [];
    if (q.length > 2000) q = q.slice(-2000);
    sset('logq', q);
  }
  var sending = false;
  function flush() {
    persistLog();
    if (!canNet || sending || !navigator.onLine) return;
    var q = sget('logq', []);
    if (!q.length) return;
    var batch = q.slice(0, 100), ids = {};
    batch.forEach(function (e) { ids[e.id] = 1; });
    sending = true;
    fetch(API + '/api/ponas/events', { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ device: device, app: inApp ? 'tablet' : 'web', events: batch }) })
      .then(function (r) {
        sending = false;
        if (r.ok || r.status === 400) {      // 400: the server can't take them; drop so one bad row can't block
          sset('logq', sget('logq', []).filter(function (e) { return !ids[e.id]; }));
          if (r.ok && q.length > 100) setTimeout(flush, 500);
        }
      }).catch(function () { sending = false; });
  }
  function fetchPlan() {
    if (!canNet || !navigator.onLine) return;
    fetch(API + '/api/ponas/plan').then(function (r) { return r.ok ? r.json() : null; }).then(function (p) {
      if (p && p.plan) { sset('plan', p.plan); plan = p.plan; if (p.cfg) { var c = sget('cfg', {}) || {}; for (var k in p.cfg) c[k] = p.cfg[k]; sset('cfg', c); } }
    }).catch(function () { /* offline: keep the cached plan */ });
  }
  // Learning plan: { focus: [{ game, mode?, mult (1–3) }], note } — focus lessons fill the sun faster.
  var plan = sget('plan', { focus: [] });
  var curMode = '';
  function boost() {
    var f = (plan && plan.focus) || [], m = 1;
    for (var i = 0; i < f.length; i++) {
      if (f[i].game === id && (!f[i].mode || f[i].mode === curMode)) m = Math.max(m, Math.min(3, +f[i].mult || 1));
    }
    return m;
  }

  // ---------- UI pieces (tray, timer, summary, wallet chip) ----------
  var SUN = function (c, r) { return '<svg viewBox="0 0 40 40"><g stroke="' + c + '" stroke-width="3.2" stroke-linecap="round">' +
    '<path d="M20 2v5M20 33v5M2 20h5M33 20h5M7.3 7.3l3.5 3.5M29.2 29.2l3.5 3.5M7.3 32.7l3.5-3.5M29.2 10.8l3.5-3.5"/></g>' +
    '<circle cx="20" cy="20" r="' + (r || 9.5) + '" fill="' + c + '"/></svg>'; };
  var APPLE = '<svg viewBox="0 0 32 32"><path d="M16 9c-3-3-11-2-11 7 0 7 5 13 8 13 1.5 0 2-.8 3-.8s1.5.8 3 .8c3 0 8-6 8-13 0-9-8-10-11-7z" fill="currentColor"/>' +
    '<path d="M16 9c0-3 1-5 3-6" stroke="#5D4037" stroke-width="2" fill="none" stroke-linecap="round"/><circle cx="12" cy="17" r="1.6" fill="#3E2723" class="spot"/><circle cx="19" cy="22" r="2" fill="#3E2723" class="spot"/></svg>';
  css +=
    '#ponas-tray{position:fixed;top:10px;left:50%;transform:translateX(-50%);z-index:2147483500;display:flex;align-items:center;gap:8px;' +
    'pointer-events:none;height:52px}' +
    '#ponas-tray.ponas-hidden{display:none}' +
    '.pt-toks{display:flex;gap:3px;align-items:center}' +
    '.pt-tok{width:22px;height:22px;border-radius:50%;display:flex;align-items:center;justify-content:center;animation:pt-pop .35s ease-out}' +
    '.pt-plus{background:#43A047;color:#fff;font:900 18px/1 sans-serif}' +
    '.pt-bad{color:#6D4C41}.pt-bad svg{width:24px;height:24px}' +
    '.pt-load{position:relative;width:38px;height:38px;border-radius:50%;display:flex;align-items:center;justify-content:center;' +
    'background:conic-gradient(#8D6E63 calc(var(--f)*1turn),#0000001a 0);transition:opacity .2s}' +
    '.pt-load::before{content:"";position:absolute;inset:4px;border-radius:50%;background:#fffffff0}' +
    '.pt-load svg{position:relative;width:24px;height:24px;color:#BCAAA4}.pt-load svg .spot{opacity:0}' +
    '.pt-load.ponas-hidden{display:block;opacity:0}' +
    '.pt-sun{position:relative;width:48px;height:48px}' +
    '.pt-sun svg{position:absolute;inset:0;width:100%;height:100%}' +
    '.pt-sun .pt-fill{position:absolute;inset:0;clip-path:inset(calc((1 - var(--f))*100%) 0 0 0);transition:clip-path .4s}' +
    '.pt-sun.wait .pt-fill{animation:pt-glow 1.4s ease-in-out infinite}' +
    '.pt-sun.pop{animation:pt-pop .5s ease-out}' +
    '.pt-x{position:absolute;right:-8px;bottom:-4px;background:#E91E63;color:#fff;font:800 11px/1 sans-serif;padding:3px 4px;border-radius:8px}' +
    '.pt-x.ponas-hidden{display:none}' +
    '.pt-won{display:flex;gap:1px}.pt-won svg{width:22px;height:22px;animation:pt-pop .5s ease-out}' +
    '@keyframes pt-pop{0%{transform:scale(.2)}60%{transform:scale(1.25)}100%{transform:scale(1)}}' +
    '@keyframes pt-glow{0%,100%{opacity:.55}50%{opacity:1}}' +
    // play timer: a sun that slowly sets behind a hill (no numbers)
    '#ponas-timer{position:fixed;top:12px;left:50%;transform:translateX(-50%);width:76px;height:46px;z-index:2147483500;pointer-events:none;overflow:hidden}' +
    '#ponas-timer.ponas-hidden{display:none}' +
    '#ponas-timer .ps{position:absolute;left:18px;top:0;width:40px;height:40px;transition:transform 1s linear,filter 1s}' +
    '#ponas-timer .ph{position:absolute;left:0;right:0;bottom:-30px;height:46px;border-radius:50%;background:#7CB342;box-shadow:0 -2px 0 #558B2F inset}' +
    '#ponas-timer .pn{position:absolute;right:0;top:2px;font:800 13px/1 sans-serif;color:#F57F17;text-shadow:0 1px 0 #fff}' +
    // overlays: time is up / no suns / earned summary
    '.ponas-card{background:#FFF8E1;border-radius:28px;padding:20px 26px;display:flex;flex-direction:column;align-items:center;gap:16px;' +
    'box-shadow:0 8px 0 rgba(0,0,0,.25);max-width:92vw}' +
    '.ponas-wallet{display:flex;align-items:center;gap:6px;font:800 34px/1 sans-serif;color:#F57F17}.ponas-wallet svg{width:46px;height:46px}' +
    '.ponas-row{display:flex;gap:18px;align-items:center}' +
    '.ponas-big{width:min(30vmin,120px);height:min(30vmin,120px);border-radius:50%;display:flex;align-items:center;justify-content:center;' +
    'box-shadow:0 6px 0 rgba(0,0,0,.25);position:relative}' +
    '.ponas-big svg{width:62%;height:62%}' +
    '.ponas-big.more{background:#FFCA28}.ponas-big.home{background:#ECEFF1}' +
    '.ponas-big.more b{position:absolute;right:-6px;top:-6px;background:#43A047;color:#fff;font:800 16px/1 sans-serif;padding:6px 8px;border-radius:14px}' +
    '.ponas-earn{display:flex;gap:6px;min-height:56px;align-items:center}.ponas-earn svg{width:52px;height:52px;animation:pt-pop .5s ease-out both}' +
    '.ponas-rest{position:relative;width:min(44vmin,190px);height:min(44vmin,190px)}' +
    '.ponas-rest .pr-ring{--f:1;position:absolute;inset:0;border-radius:50%;background:conic-gradient(#7986CB calc(var(--f)*360deg),#E8EAF6 0);transition:background 1s}' +
    '.ponas-rest .pr-moon{position:absolute;inset:12%;border-radius:50%;overflow:hidden}.ponas-rest .pr-moon svg{width:100%;height:100%;display:block}' +
    '.ponas-learn{display:flex;gap:6px;font-size:40px}' +
    '.pt-moon{position:relative;width:36px;height:36px;margin-left:2px}.pt-moon>div{position:absolute;inset:0}.pt-moon svg{width:100%;height:100%;display:block}' +
    '.pt-moon .pm-bg{opacity:.22;filter:grayscale(1)}.pt-moon .pm-fill{clip-path:inset(calc((1 - var(--f))*100%) 0 0 0);transition:clip-path 1s}' +
    '.pt-moon.back{animation:pt-pop .5s ease-out}.pt-moon.near .pm-fill{animation:pt-glow 1.6s ease-in-out infinite}' +
    '#ponas-chip{position:fixed;top:14px;left:50%;transform:translateX(-50%);display:flex;align-items:center;gap:4px;' +
    'background:#FFF8E1;border-radius:22px;padding:4px 12px 4px 6px;font:800 24px/1 sans-serif;color:#F57F17;z-index:2147483645}' +
    '#ponas-chip svg{width:34px;height:34px}';

  var tray = null, tToks, tLoad, tSun, tWon, tX, tMoon, timerEl, timerSun, timerN;
  function buildSunUi() {
    tray = el('div', { id: 'ponas-tray', 'class': 'ponas-hidden' },
      '<div class="pt-toks"></div><div class="pt-load ponas-hidden" style="--f:0">' + APPLE + '</div>' +
      '<div class="pt-sun" style="--f:0">' + SUN('#0000001f') + '<div class="pt-fill">' + SUN('#FFB300') + '</div><span class="pt-x ponas-hidden"></span></div>' +
      '<div class="pt-won"></div>');
    tToks = tray.children[0]; tLoad = tray.children[1]; tSun = tray.children[2]; tWon = tray.children[3]; tX = tSun.querySelector('.pt-x');
    tMoon = el('div', { 'class': 'pt-moon', style: '--f:0' }, '<div class="pm-bg">' + MOON + '</div><div class="pm-fill">' + MOON + '</div>');
    tray.appendChild(tMoon);
    document.body.appendChild(tray);
    timerEl = el('div', { id: 'ponas-timer', 'class': 'ponas-hidden' }, '<div class="ps">' + SUN('#FFB300') + '</div><div class="ph"></div><div class="pn"></div>');
    timerSun = timerEl.querySelector('.ps'); timerN = timerEl.querySelector('.pn');
    document.body.appendChild(timerEl);
  }
  function overlay(html) {
    var o = el('div', { 'class': 'ponas-ov' }, '<div class="ponas-card">' + html + '</div>');
    o.style.zIndex = '2147483646';
    document.body.appendChild(o);
    return o;
  }
  function walletHtml(n) { return '<div class="ponas-wallet">' + SUN('#FFB300') + '<span>' + n + '</span></div>'; }

  // ---------- SCORING (learning games) ----------
  // A right answer → a green plus. A wrong one starts filling the bad-apple ring; when it is full
  // (2 wrong tries on one question, 1 if there are only 2 choices) a bad apple drops and takes a plus
  // back. A right answer before the ring is full still gives a plus, so trying is fine, guessing isn't.
  // Pluses fill the sun; a full sun is a sun earned (paid into the wallet when the game closes). A bad
  // apple on an empty sun breaks an earned one back. Caps: one sun per cfg.learnSec of active learning
  // (÷ plan boost) and cfg.dayMax a day. Nothing ever takes suns out of the wallet.
  var S = { used: false, points: 0, plus: 0, bad: 0, won: 0, m: 0, qBad: false, qAt: 0, active: 0, lastIn: Date.now(), capped: 0, recent: [], res: [], fastBad: [], resting: false };
  var perSun = cfg.perSun;
  function threshold(info) { var o = info && +info.options; return info && info.tries ? +info.tries : (o && o <= 2 ? 1 : 2); }
  function allowedSuns() {
    var b = boost(), byTime = Math.floor(S.active * b / cfg.learnSec), w = wallet();
    return Math.max(0, Math.min(byTime, cfg.dayMax - w.earned));
  }
  function showTray() {
    if (!tray) return;
    if (!S.used) { S.used = true; if (!ST) ST = stretch(); drawMoon(); tray.classList.remove('ponas-hidden'); var st = document.getElementById('stars'); if (st && getComputedStyle(st).position === 'fixed') st.style.visibility = 'hidden'; }
    var b = boost();
    tX.textContent = '×' + b; tX.classList.toggle('ponas-hidden', b <= 1);
  }
  function tok(cls, html) {
    var t = el('div', { 'class': 'pt-tok ' + cls }, html);
    tToks.appendChild(t);
    var max = P.orientation() === 'portrait' ? 2 : 5;
    while (tToks.children.length > max) tToks.removeChild(tToks.firstChild);
  }
  function drawSun() {
    var need = perSun / boost();
    var allowed = allowedSuns();
    // whole suns move to the "won" pile only as far as the caps allow; the rest waits in a full, glowing sun
    while (S.points >= need && S.won < allowed) { S.points -= need; S.won++; tSun.classList.remove('pop'); void tSun.offsetWidth; tSun.classList.add('pop'); P.tone(880, { dur: 0.12, vol: 0.15 }); P.tone(1320, { delay: 0.1, dur: 0.25, vol: 0.13 }); logEv('sun', { won: S.won, active: Math.round(S.active) }); }
    var f = Math.min(1, S.points / need);
    tSun.style.setProperty('--f', f.toFixed(3));
    tSun.classList.toggle('wait', S.points >= need);
    if (S.points >= need && !S.capWarned) { S.capWarned = true; S.capped++; logEv('capped', { won: S.won, active: Math.round(S.active), allowed: allowed }); }
    if (S.points < need) S.capWarned = false;
    var h = ''; for (var i = 0; i < Math.min(S.won, 6); i++) h += SUN('#FFB300');
    if (S.won > 6) h += '<span style="font:800 16px sans-serif;color:#F57F17">+' + (S.won - 6) + '</span>';
    if (tWon.innerHTML !== h) tWon.innerHTML = h;
    sset('open', { sid: sid, game: id, won: S.won, at: Date.now() });
  }
  function setLoad(f) {
    tLoad.style.setProperty('--f', Math.min(1, f).toFixed(3));
    tLoad.classList.toggle('ponas-hidden', f <= 0);
  }
  // ---------- REST: a cooldown when mistakes pile up, taps turn into guessing, or a session runs long ----------
  // Learning stays on demand (he opens it when he likes); this only stops a slide into frustrated
  // tapping. Earned suns are paid first, the game shows a calm moon with a ring that empties, and
  // it opens again by itself when the time is over. Stored in the shared wallet store, so closing and
  // reopening the game doesn't skip it. A parent clears it by holding the moon for 4 seconds.
  function restUntil() {
    var r = sget('rest', {}) || {};
    return Math.max(+r[id] || 0, +r.all || 0);
  }
  // The moon: one learning stretch across all learning games. It rises with every active second and
  // sinks back a little for every question right on the first try. Full moon = rest. A natural break
  // (no learning for restMin minutes) or a rest starts a new stretch.
  function stretch() {
    var t = sget('stretch', null), now = Date.now();
    if (!t || now - (+t.last || 0) > cfg.restMin * 60000) t = { used: 0, bonus: 0, last: now };
    return t;
  }
  var ST = null;
  function budgetSec(t) { return Math.min(cfg.learnMaxMin * 60, cfg.learnMin * 60 + t.bonus); }
  function drawMoon() {
    if (!tMoon || !ST) return;
    var f = Math.min(1, ST.used / budgetSec(ST));
    tMoon.style.setProperty('--f', f.toFixed(3));
    tMoon.classList.toggle('near', f >= 0.85);
  }
  function moonTick() {
    if (!ST) ST = stretch();
    ST.used += 1; ST.last = Date.now();
    if (ST.used % 5 === 0) sset('stretch', ST);
    drawMoon();
    if (S.used && ST.used >= budgetSec(ST)) rest('time');
  }
  function moonBack() {
    if (!ST) ST = stretch();
    if (budgetSec(ST) >= cfg.learnMaxMin * 60) return;
    ST.bonus += cfg.bonusSec; ST.last = Date.now(); sset('stretch', ST);
    if (tMoon) { tMoon.classList.remove('back'); void tMoon.offsetWidth; tMoon.classList.add('back'); }
    drawMoon();
  }
  function result(apple) {
    S.res.push(apple ? 1 : 0); if (S.res.length > 5) S.res.shift();
    var n = 0; for (var i = 0; i < S.res.length; i++) n += S.res[i];
    if (S.res.length >= Math.min(5, cfg.restBad + 1) && n >= cfg.restBad) rest('mistakes');
  }
  function rest(reason) {
    if (S.resting || !meta || meta.group !== 'learning') return;
    S.resting = true;
    var now = Date.now(), r = sget('rest', {}) || {};
    r.hist = (r.hist || []).filter(function (t) { return t > now - 30 * 60000; }).concat(now);
    r[id] = now + cfg.restMin * 60000;
    if (cfg.restAllMin > 0 && r.hist.length >= 2) r.all = now + cfg.restAllMin * 60000;
    sset('rest', r);
    ST = { used: 0, bonus: 0, last: now + cfg.restMin * 60000 - 1 }; sset('stretch', ST);   // fresh moon after the rest
    var won = bank('rest');
    logEv('rest', { reason: reason, min: cfg.restMin, all: !!(r.all && r.all > now), won: won, active: Math.round(S.active) });
    restScreen(Math.max(r[id], r.all || 0), won);
  }
  var MOON = '<svg viewBox="0 0 100 100"><circle cx="50" cy="50" r="46" fill="#1A237E"/><path d="M60 24a28 28 0 1 0 16 46A24 24 0 0 1 60 24z" fill="#FFE082"/>' +
    '<circle cx="28" cy="30" r="2" fill="#FFF"/><circle cx="76" cy="26" r="1.6" fill="#FFF"/><circle cx="72" cy="78" r="1.8" fill="#FFF"/></svg>';
  function restScreen(until, won) {
    P.pause(); hide(pauseOverlay);
    var total = Math.max(1, until - Date.now());
    var o = overlay('<div class="ponas-rest"><div class="pr-ring"></div><div class="pr-moon">' + MOON + '</div></div>' +
      (won ? '<div class="ponas-earn">' + new Array(Math.min(won, 8) + 1).join(SUN('#FFB300')) + '</div>' : '') +
      '<div class="ponas-row"><div class="ponas-big home"><svg viewBox="0 0 24 24"><path d="M3 11.5L12 4l9 7.5M5.5 10v9.5h13V10" stroke="#455A64" stroke-width="2.4" fill="none" stroke-linejoin="round" stroke-linecap="round"/></svg></div></div>');
    var ring = o.querySelector('.pr-ring'), moon = o.querySelector('.pr-moon');
    [392, 330, 262].forEach(function (f, k) { P.tone(f, { delay: k * 0.22, dur: 0.35, type: 'sine', vol: 0.12 }); });
    tap(o.querySelector('.home'), function () { clearInterval(t); realClose(); });
    function done() { clearInterval(t); o.remove(); S.resting = false; S.res = []; S.fastBad = []; S.active = 0; ST = { used: 0, bonus: 0, last: Date.now() }; sset('stretch', ST); drawMoon(); P.resume(); }
    function draw() {
      var left = until - Date.now();
      if (left <= 0) return done();
      ring.style.setProperty('--f', (left / total).toFixed(3));
    }
    var t = setInterval(draw, 2000); draw();
    var hold = null;   // parent: hold the moon 4 s to end the rest everywhere
    moon.addEventListener('pointerdown', function (e) { e.preventDefault(); hold = setTimeout(function () { sset('rest', {}); logEv('rest_cleared', {}); done(); }, 4000); });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (ev) { moon.addEventListener(ev, function () { clearTimeout(hold); }); });
  }

  function remember(first) {
    S.recent.push(first ? 1 : 0); if (S.recent.length > 30) S.recent.shift();
    var r = P.load('_acc', []); r.push(first ? 1 : 0); if (r.length > 60) r = r.slice(-60); P.save('_acc', r);
  }
  P.score = {
    mode: function (m) { curMode = String(m || ''); logEv('mode', { mode: curMode, boost: boost() }); if (S.used) showTray(); },
    config: function (o) { if (o && o.perSun) perSun = +o.perSun; },
    round: function (info) { if (S.m && !S.qGood) logEv('skip', { m: S.m, info: info || {} }); S.m = 0; S.qBad = false; S.qGood = false; S.qAt = Date.now(); setLoad(0); },
    good: function (info) {
      showTray();
      var first = S.m === 0;
      if (!S.qBad) { S.points += 1; S.plus++; tok('pt-plus', '+'); }      // after a bad apple: no plus
      remember(first);
      if (!S.qBad) result(false);                                     // an apple was already counted
      if (first) moonBack();
      logEv('good', { m: S.m, first: first, rt: S.qAt ? Date.now() - S.qAt : 0, mode: curMode, info: info || {} });
      S.m = 0; S.qBad = false; S.qAt = Date.now(); setLoad(0);
      drawSun();
    },
    bad: function (info) {
      showTray();
      S.m++;
      var T = threshold(info);
      setLoad(S.m / T);
      if (S.m >= T && !S.qBad) {
        S.qBad = true; S.bad++;
        tok('pt-bad', APPLE); P.tone(196, { dur: 0.22, type: 'triangle', vol: 0.12 });
        if (S.points >= 1) S.points -= 1;
        else if (S.won > 0) { S.won--; S.points = Math.max(0, perSun / boost() - 1); }
        else S.points = 0;
        setTimeout(function () { setLoad(0); }, 350);
        drawSun();
        result(true);
      }
      // guessing: 5 wrong taps, each within 1 s of the last tap, inside 12 s
      var now = Date.now();
      if (now - S.lastTapAt < 1000) { S.fastBad.push(now); S.fastBad = S.fastBad.filter(function (t) { return t > now - 12000; }); if (S.fastBad.length >= 5) rest('guessing'); }
      logEv('bad', { m: S.m, apple: S.qBad, rt: S.qAt ? Date.now() - S.qAt : 0, mode: curMode, info: info || {} });
    },
    stats: function () {
      var r = P.load('_acc', []), n = r.length, s = 0; for (var i = 0; i < n; i++) s += r[i];
      return { n: n, firstTry: n ? s / n : 0, session: S.recent.length };
    },
    log: function (t, d) { logEv('x:' + t, d || {}); }
  };
  // active learning time: running, not paused, and touched in the last 30 s
  document.addEventListener('pointerdown', function () { S.lastTapAt = S.lastIn; S.lastIn = Date.now(); }, true);
  setInterval(function () {
    if (!P.started || P.paused || document.hidden) return;
    if (meta && meta.group === 'learning' && Date.now() - S.lastIn < 30000) { S.active += 1; if (S.used && S.points >= perSun / boost()) drawSun(); if (S.used && !S.resting) moonTick(); }
    if (playing) playTick();
    pendSec++;
    flushN++;
    if (flushN % 5 === 0) flushTime();
    if (flushN % 30 === 0) flush(); else if (flushN % 5 === 0) persistLog();
  }, 1000);
  var flushN = 0;

  function bank(reason) {
    if (!S.used && !S.won) return 0;
    var n = S.won, w = wallet();
    if (n > 0) { w.suns += n; w.earned += n; sset('wallet', w); dayRec(function (r) { r.earned += n; }); }
    logEv('end', { reason: reason, won: n, plus: S.plus, bad: S.bad, points: +S.points.toFixed(2), active: Math.round(S.active), capped: S.capped, mode: curMode, boost: boost(), suns: w.suns });
    S.won = 0; S.used = false; sset('open', null); persistLog();
    return n;
  }
  // A game that crashed or was killed before paying out: pay its suns now.
  function recover() {
    var o = sget('open', null);
    if (o && o.sid !== sid && o.won > 0) { var w = wallet(); w.suns += o.won; w.earned += o.won; sset('wallet', w); logEv('recover', { game: o.game, won: o.won }); }
    sset('open', null);
  }

  // ---------- fun games: time costs suns ----------
  var playing = false;
  function playLeft() { return +sget('playLeft', 0) || 0; }
  function setLeft(v) { sset('playLeft', Math.max(0, v)); }
  function drawTimer() {
    var left = playLeft(), f = Math.max(0, Math.min(1, left / cfg.playSec));
    // the sun sinks behind the hill as the time runs out; a little "+N" when more suns are banked
    timerSun.style.transform = 'translateY(' + ((1 - f) * 30).toFixed(1) + 'px)';
    timerSun.style.filter = left < 20 ? 'hue-rotate(-25deg) saturate(1.4)' : '';
    var extra = Math.floor(left / cfg.playSec - 0.0001);
    timerN.textContent = extra > 0 ? '+' + extra : '';
  }
  function playTick() {
    var left = playLeft() - 1; setLeft(left); drawTimer();
    if (left <= 0) timeUp();
  }
  function startPlay() {
    if (playLeft() <= 0) {
      var w = wallet();
      if (w.suns <= 0) return noSuns();
      w.suns--; sset('wallet', w); setLeft(cfg.playSec); logEv('spend', { suns: w.suns, why: 'start' }); dayRec(function (r) { r.spent++; });
    }
    playing = true; timerEl.classList.remove('ponas-hidden'); drawTimer();
  }
  var upOv = null;
  function timeUp() {
    playing = false;
    if (upOv) return;
    P.pause(); hide(pauseOverlay);
    var n = wallet().suns;
    logEv('timeup', { suns: n });
    upOv = overlay(walletHtml(n) + '<div class="ponas-row">' +
      (n > 0 ? '<div class="ponas-big more">' + SUN('#fff') + '<b>+2</b></div>' : '') +
      '<div class="ponas-big home"><svg viewBox="0 0 24 24"><path d="M3 11.5L12 4l9 7.5M5.5 10v9.5h13V10" stroke="#455A64" stroke-width="2.4" fill="none" stroke-linejoin="round" stroke-linecap="round"/></svg></div></div>');
    var more = upOv.querySelector('.more'), home = upOv.querySelector('.home');
    if (more) tap(more, function () {
      var w = wallet(); if (w.suns <= 0) return;
      w.suns--; sset('wallet', w); setLeft(playLeft() + cfg.playSec); logEv('spend', { suns: w.suns, why: 'more' }); dayRec(function (r) { r.spent++; });
      document.body.removeChild(upOv); upOv = null; playing = true; drawTimer(); P.resume();
    });
    tap(home, P.close);
  }
  function noSuns() {
    logEv('nosuns', {});
    P.pause(); hide(pauseOverlay);
    var o = overlay(walletHtml(0) + '<div class="ponas-learn">📚 ✏️ 🔤 ➜ ' + '<span style="width:46px;height:46px;display:inline-block">' + SUN('#FFB300') + '</span></div>' +
      '<div class="ponas-row"><div class="ponas-big home"><svg viewBox="0 0 24 24"><path d="M3 11.5L12 4l9 7.5M5.5 10v9.5h13V10" stroke="#455A64" stroke-width="2.4" fill="none" stroke-linejoin="round" stroke-linecap="round"/></svg></div></div>');
    tap(o.querySelector('.home'), P.close);
  }

  // ---------- closing a learning game: show what was earned, pay it into the wallet ----------
  var realClose = P.close, closing = false;
  P.close = function () {
    if (closing) return realClose();
    closing = true;
    if (meta && meta.group === 'learning' && S.used) try {
      var n = bank('close'), w = wallet();
      var h = ''; for (var i = 0; i < Math.min(n, 8); i++) h += SUN('#FFB300').replace('<svg ', '<svg style="animation-delay:' + (i * 0.18) + 's" ');
      var o = overlay('<div class="ponas-earn">' + (h || '<span style="font-size:46px">🙂</span>') + '</div>' + walletHtml(w.suns));
      if (n) [0, 1, 2].forEach(function (k) { P.tone(660 + k * 220, { delay: k * 0.15, dur: 0.18, vol: 0.18 }); });
      flushTime(); tap(o, realClose);
      setTimeout(realClose, 1600 + Math.min(n, 8) * 180);
      return;
    } catch (e) { console.error(e); }
    if (playing) logEv('playend', { left: playLeft() });
    flushTime(); persistLog(); realClose();
  };
  window.addEventListener('pagehide', function () { if (S.used) bank('hide'); flushTime(); persistLog(); });

  function sunsStart() {
    recover();
    fetch('game.json').then(function (r) { return r.json(); }).then(function (g) {
      meta = g; canNet = (g.network || []).indexOf(API.replace('https://', '')) >= 0;
      logEv('start', { group: g.group, v: g.version, wallet: wallet().suns, enforce: enforce, plan: boost() });
      if (g.group === 'learning' && boost() > 1 && tray) showTray();
      if (g.group === 'learning' && restUntil() > Date.now()) { S.resting = true; logEv('rest_blocked', { left: Math.round((restUntil() - Date.now()) / 1000) }); P.onStart(function () { restScreen(restUntil(), 0); }); }
      if (g.group === 'fun' && enforce) P.onStart(startPlay);
      fetchPlan(); flush();
    }).catch(function () { meta = { group: 'other' }; });
  }
  function chip() {
    if (!(enforce || bridge)) return;
    var c = el('div', { id: 'ponas-chip' }, SUN('#FFB300') + '<span>' + wallet().suns + '</span>');
    startOverlay.appendChild(c);
  }

  if (document.body) buildUi();
  else document.addEventListener('DOMContentLoaded', buildUi);

  // ---------- multiplayer (ntfy.sh) ----------
  // Topics are public: anyone who knows the name can read and write. Never send personal data.
  // Free server limits: ~60 messages burst, then ~1 per 5 s per device, max 4 KB per message.
  P.net = {
    topic: function (room) {
      var t = TOPIC_PREFIX + id + (room && room !== 'main' ? '-' + room : '');
      return t.replace(/[^-_A-Za-z0-9]/g, '').slice(0, 64);
    },
    channel: function (room) {
      var topic = P.net.topic(room);
      var me = Math.random().toString(36).slice(2, 10);
      var listeners = [], statusFns = [], es = null, closed = false, ok = false;
      function setOk(v) { if (v !== ok) { ok = v; call(statusFns, [ok]); } }
      function connect() {
        if (closed || !window.EventSource) return;
        es = new EventSource(NTFY + topic + '/sse');
        es.onopen = function () { setOk(true); };
        es.onerror = function () { setOk(false); }; // EventSource retries by itself
        es.onmessage = function (ev) {
          try {
            var msg = JSON.parse(ev.data);
            if (msg.event !== 'message') return;
            var body = JSON.parse(msg.message);
            if (!body || body.app !== 'ponas' || body.from === me) return;
            call(listeners, [body.data, body]);
          } catch (e) { /* not ours */ }
        };
      }
      connect();
      return {
        topic: topic,
        me: me,
        send: function (data) {
          var body = JSON.stringify({ app: 'ponas', game: id, from: me, t: Date.now(), data: data });
          if (body.length > 3800) { console.warn('Ponas.net: message too big'); return Promise.resolve(false); }
          return fetch(NTFY + topic, { method: 'POST', body: body })
            .then(function (r) { return r.ok; })
            .catch(function () { return false; });
        },
        on: function (fn) { listeners.push(fn); },
        onStatus: function (fn) { statusFns.push(fn); fn(ok); },
        close: function () { closed = true; if (es) es.close(); setOk(false); }
      };
    }
  };

  window.Ponas = P;
})();
