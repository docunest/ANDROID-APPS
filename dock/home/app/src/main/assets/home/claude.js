/* Claude on the unit (owner, 2026-12-26): a 🎤 button — say what you want — the car's context goes along — places appear one by one
   as Claude saves them to Explore (owner, 2026-12-27), and lie on a map with Drive once it's done. Plus ready-made buttons (Index now / Index this area). The work is done by the background part
   (core/ClaudeCar.kt): Claude Code stays open from 1 min after power-on, so an answer takes seconds. */
'use strict';
var ClaudeUI = (function () {
  var st = {}, timer = 0, page = 'Home';
  var QUICK = [
    ['Index now', 'Index now: refresh Explore for 20 km around the car (MapPal explore_brief mode "now").'],
    ['Index this area', 'Index this area: refresh Explore for 100 km around the destination (MapPal explore_brief mode "area").'],
    ['What\'s worth seeing near here?', 'What is worth seeing within 30 km of here today? Hidden gems over top-10 lists; places a big camper can reach and park at.'],
    ['Where can we sleep tonight?', 'Where can we sleep tonight near our route or destination with this camper? Campsites or legal overnight spots, with what you know about them.']
  ];
  function poll() { if (!window.Host || !Host.claudeState) return; try { st = JSON.parse(Host.claudeState()); } catch (e) { st = { state: 'off' }; } draw(); }
  function loop(on) { clearInterval(timer); timer = on ? setInterval(poll, 700) : 0; }
  function listen() { if (!Host || !Host.claudeListen) return; if (st.state === 'listening') Host.claudeStop(); else { cat = ''; sel = null; V = null; Host.claudeListen(page); } setTimeout(poll, 250); }
  var WORD = { idle: 'Tap and speak', listening: 'Listening… tap to send', hearing: 'Writing out what you said…', thinking: 'Claude is thinking…', done: 'Tap to ask again', error: 'Tap to try again', off: 'Claude isn\'t reachable' };
  var TAB = { pit: ['⛽', 'Pit stops'], explore: ['✨', 'Sights'], snack: ['🧁', 'Snacks'], shopping: ['🛒', 'Shops'], other: ['📍', 'Other'] };
  var L = [], cat = '', sel = null, V = null, marks = [], shown = '';

  function busy() { return st.state === 'hearing' || st.state === 'thinking'; }
  function time(s) { return Math.floor(s / 60) + ':' + ('0' + Math.floor(s) % 60).slice(-2); }
  function wide() { return $('panelBody').clientWidth >= 720; }
  function far(p) { if (!H.pos) return null; var k = Math.cos(p.lat * Math.PI / 180), a = (p.lat - H.pos[0]) * 111.2, b = (p.lng - H.pos[1]) * 111.3 * k; return Math.sqrt(a * a + b * b); }
  function find(id) { return L.filter(function (p) { return p.id === id; })[0]; }
  function inCat() { return L.filter(function (p) { return !cat || p.tab === cat; }); }
  /** Everything Claude found: saved to Explore while it works, plus places that are only in its answer. */
  function places() {
    var a = (st.found || []).slice(), has = {}; a.forEach(function (p) { has[p.title.toLowerCase()] = 1; });
    if (st.state === 'done') (st.places || []).forEach(function (p, i) { if (!has[p.name.toLowerCase()]) a.push({ id: 'a' + i, title: p.name, lat: p.lat, lng: p.lng, summary: p.note, tab: 'other', kind: '' }); });
    if (busy()) return a.reverse(); // the newest on top
    var o = { open: 0, unknown: 1, closed: 2 };
    return a.map(function (p) { return { p: p, o: p.state in o ? o[p.state] : 1, k: far(p) || 0 }; }).sort(function (x, y) { return x.o - y.o || x.k - y.k; }).map(function (x) { return x.p; });
  }
  function sub(p) { return (p.hours ? '<b style="color:' + Explore.stateColor(p) + '">' + esc(p.open) + '</b>' : p.tab === 'other' || p.tab === 'explore' ? '' : 'Hours unknown') + (p.summary ? (p.hours || p.tab !== 'other' && p.tab !== 'explore' ? ' · ' : '') + esc(p.summary) : ''); }
  function km(p) { var k = far(p); return k == null ? '' : '<span class="km">' + Explore.kmText(k) + '</span>'; }
  function row(p, i) {
    return '<button class="bm ex' + (sel === p.id ? ' sel' : '') + (busy() && !i ? ' clnew' : '') + '" data-pl="' + esc(p.id) + '">' + Explore.badge(p) + '<span class="tx"><span class="t ell">' + esc(p.title) + '</span><span class="c ell">' + sub(p) + '</span></span>' + km(p) + '</button>';
  }
  function chips() {
    var n = {}; L.forEach(function (p) { n[p.tab] = (n[p.tab] || 0) + 1; }); var k = Object.keys(TAB).filter(function (t) { return n[t]; });
    return k.length < 2 ? '' : '<div class="exchips clcats">' + [''].concat(k).map(function (t) { return '<button class="chip' + (cat === t ? ' sel' : '') + '" data-cat="' + t + '" aria-label="' + (t ? TAB[t][1] : 'All') + '">' + (t ? TAB[t][0] : 'All') + ' ' + (t ? n[t] : L.length) + '</button>'; }).join('') + '</div>';
  }
  function ask() { return '<div class="clquick">' + QUICK.map(function (q, i) { return '<button class="chip" data-q="' + i + '">' + esc(q[0]) + '</button>'; }).join('') + '</div>'; }
  function saidShort() { var q = QUICK.filter(function (x) { return x[1] === st.heard; })[0]; return q ? q[0] : st.heard ? '“' + st.heard + '”' : ''; }

  function draw() {
    if (!$('clBody')) return;
    var s = st.state || 'idle', b = busy(); L = places(); if (sel && !find(sel)) sel = null; if (cat && !inCat().length) cat = '';
    var res = L.length > 0, saved = (st.found || []).length, hours = L.filter(function (p) { return p.hours; }).length, map = res && !b;
    $('clBody').className = 'clbody' + (res ? ' res' : '') + (map ? ' map' : '') + (wide() ? ' two' : '');
    setA('clMic', 'class', 'clmic ' + s); $('clMic').disabled = b;
    setT('clWord', s === 'thinking' ? (res ? L.length + (L.length === 1 ? ' place' : ' places') + ' found so far' : st.index ? 'Looking for places…' : WORD.thinking)
      : map ? L.length + (L.length === 1 ? ' place' : ' places') + (s === 'error' ? ' found, then it stopped' : '') : WORD[s] || s);
    setT('clSecs', s === 'thinking' ? (st.activity || '') + ' · ' + time(st.secs || 0) : s === 'listening' || b ? (st.secs || 0) + ' s'
      : map ? [hours + ' with opening hours', saved ? (saved === L.length ? 'all' : saved) + ' saved in Explore' : '', s === 'done' && st.tookMs ? 'took ' + time(st.tookMs / 1000) : ''].filter(Boolean).join(' · ')
      : st.tookMs && s === 'done' ? 'answered in ' + Math.round(st.tookMs / 1000) + ' s' : '');
    setT('clHeard', saidShort()); setS('clRun', 'display', s === 'thinking' ? 'block' : 'none');
    var note = st.warming && s === 'idle' ? 'Getting Claude ready… You can ask already.' : '';
    // The list is built again only when something in it changed: it keeps its place and doesn't blink.
    var said = s === 'error' ? st.error : s === 'done' ? st.say : '', key = [s, cat, sel, said, note, L.map(function (p) { return p.id + p.open; }).join()].join('|');
    if (key !== shown) {
      shown = key; var el = $('clList'), y = el.scrollTop;
      el.innerHTML = (said && !sel ? '<div class="clsay' + (s === 'error' ? ' err' : '') + '">' + esc(said) + '</div>' : '') + (map ? chips() : '') + inCat().map(row).join('') + (b || s === 'listening' ? '' : ask()) + (note ? '<span class="cknote">' + note + '</span>' : '');
      el.scrollTop = b ? (y < 60 ? 0 : y) : y;
      var p = sel && find(sel); setS('clSel', 'display', p ? 'flex' : 'none');
      if (p) $('clSel').innerHTML = '<span class="clinfo"><b class="ell">' + esc(p.title) + '</b><span>' + sub(p) + '</span>' + (p.access_note ? '<span>🚐 ' + esc(p.access_note) + '</span>' : '') + '</span><button class="chip go" data-go="1">Drive</button><button class="chip exsq" data-un="1" aria-label="Close">✕</button>';
      fixGaps($('clBody'));
    }
    if (map) drawMap(); else V = null;
  }
  function drawMap() {
    var el = $('clMap'), l = inCat(); if (!el || !el.clientWidth || !l.length) return;
    if (!V) V = Panels.fitView(l.map(function (p) { return [p.lat, p.lng]; }).concat(H.pos ? [[H.pos[0], H.pos[1]]] : []), el.clientWidth, el.clientHeight, 40, 34, sel && wide() ? 150 : 30, 15);
    var m = drawTiles(el, V.z, V.cx, V.cy), w = el.clientWidth, h = el.clientHeight, dots = '', top = '', taken = []; marks = [];
    // The chosen one first, then chains by their logo; where it's crowded only dots, until zoomed in.
    var o = l.map(function (p) { return { p: p, l: Explore.logo(p) }; }); o = o.filter(function (x) { return x.p.id === sel; }).concat(o.filter(function (x) { return x.p.id !== sel && x.l; }), o.filter(function (x) { return x.p.id !== sel && !x.l; }));
    o.forEach(function (x) {
      var p = x.p, q = m.p(p.lat, p.lng), on = p.id === sel, R = on ? 34 : x.l ? 25 : 20; if (q[0] < -40 || q[1] < -40 || q[0] > w + 40 || q[1] > h + 40) return;
      var small = !on && taken.some(function (t) { return Math.abs(t[0] - q[0]) < R + t[2] - 6 && Math.abs(t[1] - q[1]) < R + t[2] - 6; }), col = p.hours ? Explore.stateColor(p) : '#F2C46B', at = 'transform="translate(' + q[0].toFixed(1) + ' ' + q[1].toFixed(1) + ')"';
      marks.push({ id: p.id, x: q[0], y: q[1], small: small });
      if (small) dots += '<circle ' + at + ' r="7" fill="' + col + '" stroke="#04060A" stroke-width="2"></circle>'; else { taken.push([q[0], q[1], R]); top = Explore.pin(p, x.l, R, on, col, at) + top; }
    });
    var c = H.pos && m.p(H.pos[0], H.pos[1]); m.svg.innerHTML = dots + top + (c ? carMark(c[0], c[1], H.pos[2]) : '');
  }
  function choose(id) {
    sel = sel === id ? null : id; var p = sel && find(sel), el = $('clMap');
    if (p && V && el.clientWidth) { var x = lon2x(p.lng, V.z), y = lat2y(p.lat, V.z), dx = x - V.cx + el.clientWidth / 2, dy = y - V.cy + el.clientHeight / 2; if (dx < 50 || dx > el.clientWidth - 50 || dy < 50 || dy > el.clientHeight - (wide() ? 150 : 40)) V = { z: V.z, cx: x, cy: y + (wide() ? 50 : 0) }; }
    draw();
  }
  function render(body) {
    if (!$('clBody')) {
      shown = '';
      body.innerHTML = '<div id="clBody" class="clbody"><div class="cltop"><button id="clMic" class="clmic" aria-label="Speak to Claude">' +
        svgIcon('M12 3a3 3 0 0 1 3 3v6a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3 M5 11a7 7 0 0 0 14 0 M12 18v3', 54) + '</button>' +
        '<div class="clwords"><b id="clWord"></b><span id="clSecs" class="ell"></span><span id="clHeard" class="clheard ell"></span></div></div><div id="clRun" class="clrun"><i></i></div>' +
        '<div class="clmain"><div id="clList" class="exlist scrolly"></div><div id="clSel" class="exsel clsel"></div><div class="clmap"><div id="clMap" class="osm"></div><button class="chip bmfit" data-all="1">Show all</button></div></div></div>';
      $('clMic').onclick = listen;
      mapGestures($('clMap'), function () { return V; }, function (v) { V = v; drawMap(); }, 5, 18, { free: true, tap: function (x, y) {
        var best = null, bd = 46; marks.forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)) + (k.small ? 12 : 0); if (d < bd) { bd = d; best = k; } }); if (best) choose(best.id);
      } });
    }
    poll();
  }
  PANELS.Claude = {
    title: 'Claude',
    enter: function () { V = null; if (window.Host && Host.claudeWarm) Host.claudeWarm(); loop(true); },
    leave: function () { loop(false); if (st.state === 'listening' && Host) Host.claudeCancel(); },
    render: render,
    onClick: function (e) {
      var at = function (a) { var b = e.target.closest('[data-' + a + ']'); return b && b.getAttribute('data-' + a); }, x;
      if ((x = at('q')) != null) { if (Host && Host.claudeAsk) { cat = ''; sel = null; V = null; Host.claudeAsk(QUICK[+x][1], page); setTimeout(poll, 300); } }
      else if ((x = at('cat')) != null) { cat = x; sel = null; V = null; $('clList').scrollTop = 0; draw(); }
      else if (at('go')) { var p = find(sel); if (p && Host) Host.navigate(p.title, '', p.lat, p.lng); }
      else if (at('un')) choose(sel);
      else if (at('all')) { V = null; drawMap(); }
      else if ((x = at('pl'))) choose(x);
    }
  };
  // 🎤 in Explore's header: straight to Claude, listening.
  if (PANELS.Explore) {
    var ex = PANELS.Explore, tools = ex.tools, onTool = ex.onTool;
    ex.tools = function () { return (tools ? tools() : '') + '<button class="chip" data-ask="1">🎤 Ask Claude</button>'; };
    ex.onTool = function (e) { if (e.target.closest('[data-ask]')) { ClaudeUI.open(true, 'Explore'); return; } if (onTool) onTool(e); };
  }
  return {
    /** Opens the panel; [talk]: start listening right away. */
    open: function (talk, from) { page = from || S.panel || 'Home'; openPanel('Claude'); if (talk) setTimeout(listen, 150); }
  };
})();
