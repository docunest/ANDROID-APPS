/* Explore (owner, 2026-12-22). Four tabs: Pit stops (the default: "when I need this, I need this now"), Explore (cool
   places about an hour around the destination, or here), Snack (sweets and fast-food chains, no restaurants), Shopping.
   The first, third and fourth show what lies about 30 minutes ahead and is open when the car gets there; closed ones are
   folded away. A tap shows the details, with Google Maps in a third column when Waze is small. Places: Dock's offline
   map (OSM) + what assistants checked (Explore.kt, ExploreRule.kt). */
'use strict';
var Explore = (function () {
  var TABS = [['pit', '⛽', 'Pit stops'], ['explore', '✨', 'Explore'], ['snack', '🧁', 'Snack'], ['shopping', '🛒', 'Shopping']];
  var CHIPS = {
    pit: [['', 'All'], ['fuel', '⛽'], ['toilets', '🚻'], ['parking', '🅿️'], ['rest', '☕'], ['water', '💧'], ['dump', '🚐']],
    explore: [['', 'All'], ['nature', '🌿'], ['historic', '🏰'], ['industrial', '🏭'], ['kids', '🛝']],
    snack: [['', 'All'], ['pastry', '🧁'], ['fastfood', '🍔']],
    shopping: [['', 'All'], ['grocery', '🛒'], ['bazaar', '中'], ['mall', '🏬']]
  };
  var WORD = { fuel: 'Fuel', toilets: 'Toilets', parking: 'Parking', rest: 'Rest areas', water: 'Water', dump: 'Camper service', nature: 'Nature', historic: 'Old places', industrial: 'Industrial', kids: 'Kids', pastry: 'Sweets', fastfood: 'Fast food', grocery: 'Groceries', bazaar: 'Bazaars', mall: 'Malls' };
  var ICON = { fuel: '⛽', toilets: '🚻', parking: '🅿️', rest: '☕', water: '💧', dump: '🚐', castle: '🏰', viewpoint: '⛰️', beach: '🏖️', lighthouse: '🗼', dam: '🌊', quarry: '⛏️', works: '🏭', picnic: '🧺', nature: '🌿',
    historic: '🏛️', village: '🏘️', museum: '🖼️', industrial: '🏭', kids: '🛝', event: '🎪', other: '✨', pastry: '🧁', ice_cream: '🍦', chocolate: '🍫', churros: '🍩', fastfood: '🍔', grocery: '🛒', bazaar: '🏮', mall: '🏬', small_shop: '🏪' };
  var SUB = { bakery: '🥖', ice_cream: '🍦', confectionery: '🍬', chocolate: '🍫', cafe: '🧁', convenience: '🏪', supermarket: '🛒' };
  // Chains by their logo (brands.js): longest matching name wins. Kinds keep "Dia" the shop apart from "Dia" the bar.
  var K = { fuel: 'f', grocery: 'g', small_shop: 'g', fastfood: 's', pastry: 's', ice_cream: 's', chocolate: 's', churros: 's', bazaar: 'b', mall: 'b' }, logos = {};
  function plain(s) { return ' ' + String(s || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^a-z0-9]+/g, ' ').trim() + ' '; }
  function logo(p) {
    var key = p.kind + '|' + p.title + '|' + (p.brand || ''); if (logos[key] !== undefined) return logos[key];
    var k = K[p.kind], best = null, len = 0, t = plain(p.title), b = plain(p.brand);
    if (k) BRANDS.forEach(function (x) { if (x[1].indexOf(k) >= 0) x[2].forEach(function (w) {
      // Short names only at the start of the shop's own name; anywhere in the brand.
      if (w.length > len && ((w.length > 3 ? t.indexOf(' ' + w + ' ') >= 0 : t.indexOf(' ' + w + ' ') === 0) || b.indexOf(' ' + w + ' ') >= 0)) { best = x[0]; len = w.length; }
    }); });
    return (logos[key] = best && 'brands/' + best + '.png');
  }
  // Without a logo: a plain coloured disc (owner 2026-12-22: outlines too heavy, the pale blue parking sign hard to spot).
  var DISC = { parking: ['#1565E8', 'P'], toilets: ['#6B3FD4', 'WC'], fuel: ['#D9480F', ''], water: ['#0B7EA8', ''], rest: ['#7A4B24', ''], dump: ['#4B5A6B', ''], pastry: ['#C2447F', ''], ice_cream: ['#C2447F', ''], fastfood: ['#C77700', ''], grocery: ['#1E7F4D', ''], small_shop: ['#1E7F4D', ''], bazaar: ['#B3212D', '中'], mall: ['#4350B8', ''] };
  function disc(p) { return DISC[p.kind] || ['#26323F', '']; }
  function badge(p) { var l = logo(p); return l ? '<img class="exlogo" src="' + l + '" alt="">' : '<span class="ic disc" style="background:' + disc(p)[0] + '">' + (disc(p)[1] || icon(p)) + '</span>'; }
  var lay = 'peek', tab = 'pit', kind = {}, D = null, sel = null, week = false, more = {}, V = null, marks = [], google = false, asked = 0, last = '', area = '', areaT = 0;

  function load() { asked = Date.now(); if (Host && Host.exploreLoad) Host.exploreLoad(tab, kind[tab] || '', area); }
  /** The map was moved: list what's on it now (owner: scrolling to Málaga lists Málaga's shops). */
  function look() {
    clearTimeout(areaT); if (sel || !V) return;
    areaT = setTimeout(function () {
      var el = $('exMap'); if (!el || sel || S.panel !== 'Explore') return;
      var n = 256 * Math.pow(2, V.z), lat = Math.atan(Math.sinh(Math.PI * (1 - 2 * V.cy / n))) * 180 / Math.PI, lng = V.cx / n * 360 - 180;
      var km = Math.min(el.clientWidth, el.clientHeight) / 2 * 40075 * Math.cos(lat * Math.PI / 180) / n * 1.15;
      var a = lat.toFixed(4) + ' ' + lng.toFixed(4) + ' ' + Math.max(1.5, Math.min(80, km)).toFixed(1); if (a !== area) { area = a; $('exList').scrollTop = 0; load(); }
    }, 500);
  }
  function home() { area = ''; V = null; clearTimeout(areaT); }
  function wide() { var w = $('panelBody').clientWidth; return w >= 1100 ? 3 : w >= 720 ? 2 : 1; }
  function icon(p) { return (p.kind === 'grocery' || p.kind === 'pastry') && SUB[p.sub] || ICON[p.kind] || '📍'; }
  function find(id) { return D && D.list.filter(function (p) { return p.id === id; })[0]; }
  function kmText(k) { return k < 0.95 ? Math.round(k * 20) * 50 + ' <small>m</small>' : (k < 9.95 ? k.toFixed(1) : Math.round(k)) + ' <small>km</small>'; }
  var SIDE = { yours: 'on your side', other: 'other side of the motorway', right: 'on the right', left: 'across the road', exit: 'leave the motorway' };
  function stateColor(p) { return p.state === 'open' ? '#3DDC97' : p.state === 'closed' ? '#FF8A8A' : '#F2C46B'; }
  function stars(p) { return p.rating ? '★ ' + p.rating.toFixed(1) + (p.ratings ? ' (' + p.ratings + ')' : '') : ''; }

  // ---- The list ----
  function row(p) {
    var line = [p.open ? '<b style="color:' + stateColor(p) + '">' + esc(p.open) + '</b>' : '', p.side ? esc(SIDE[p.side]) : '', stars(p), p.info ? esc(p.info) : '', p.summary && !p.info ? esc(p.summary) : ''].filter(Boolean).join(' · ');
    return '<button class="bm ex' + (p.group > 1 && D.list.some(function (x) { return x.group === 0; }) ? ' dimmed' : '') + (sel === p.id ? ' sel' : '') + '" data-ex="' + esc(p.id) + '">' + badge(p) + '<span class="tx"><span class="t ell">' + esc(p.title) + (p.checked ? ' <i class="ck">✓</i>' : '') + '</span><span class="c ell">' + (line || esc(p.brand || '')) + '</span></span><span class="km">' + kmText(p.km) + '<em>' + p.min + ' min</em></span></button>';
  }
  /** The unit's map file is from before shops and snacks were in it. */
  function oldView() {
    var p = Panels.packs(), b = p && (p.busy || p.progressCc);
    return '<div class="card"><span class="t">' + (b ? 'Getting shops and snacks…' : 'Shops and snacks are missing') + '</span><span class="i">' + (b ? esc(p.status || '') + (p.progress ? ' · ' + Math.round(p.progress * 100) + '%' : '') : 'The map file on the unit is too old for them. It updates by itself on Starlink; now takes 15–50 MB of this connection.') + '</span>' +
      (b ? '' : '<button class="chip" data-dl="' + (D.here || '1') + '" style="height:64px;font-size:24px;background:#2E8BFF;border-color:#2E8BFF">Download now</button>') + '</div>';
  }
  /** Is a folded group open? Untouched: only when there's nothing better to show (at night: what opens when). */
  function folded(k) { if (k === 1 && more[1] == null && (tab === 'snack' || tab === 'shopping')) return false; return more[k] == null ? !(D && !D.list.some(function (p) { return p.group === 0 && D.doubled === 0; }) && k !== 2 && tab !== 'pit') : !more[k]; }
  /** What the list covers, in a few words. */
  function note() {
    var s = D.area ? 'On the map · ' + Math.round(D.reachKm) + ' km around its middle' : tab === 'explore' ? (D.centerName ? 'Around ' + esc(D.centerName) : 'Around you') + ' · about 1 h'
      : (D.route ? 'On your way' : 'Around you') + (D.doubled && !D.list.some(function (p) { return p.group === 0; }) ? '' : ' · ' + (D.doubled ? 'nothing closer, so ' : '') + Math.round(D.reachKm) + ' km');
    return s;
  }
  /** The kind filter: floats over the map, always in reach (owner, 2026-12-29). */
  function chips() { return CHIPS[tab].map(function (c) { return '<button class="chip' + ((kind[tab] || '') === c[0] ? ' sel' : '') + '" data-ek="' + c[0] + '" aria-label="' + (WORD[c[0]] || 'All') + '">' + c[1] + '</button>'; }).join(''); }
  function count() { return D ? D.list.filter(function (p) { return p.group === 0 || (tab === 'explore' && p.group === 1); }).length : 0; }
  /** The map's foot: the two best, and the way to the whole list. */
  function peek() {
    if (!D) return '<div class="expk"><span class="exnote">' + (H.pos ? 'Looking…' : 'Waiting for the car\'s position…') + '</span></div>';
    var use = D.list.filter(function (p) { return p.group === 0; }); if (!use.length) use = D.list.filter(function (p) { return p.group === 1; });
    var n = wide() > 1 ? 3 : 2;
    return '<div class="expk"><span class="exnote ell">' + note() + '</span><button class="chip" data-lay="list">☰ List (' + D.list.length + ')</button><button class="chip exsq" data-lay="map" aria-label="Map only">▾</button></div>' +
      (use.length ? use.slice(0, n).map(row).join('') : '<span class="exnone">Nothing open here. Open the list for what opens later.</span>');
  }
  function list() {
    var g = [[], [], [], []], s = '<div class="expk"><span class="exnote ell">' + note() + '</span><button class="chip" data-lay="peek">▾ Map</button></div>'; D.list.forEach(function (p) { g[p.group].push(p); });
    if (!D.packs) { Panels.askPacks(); s += Panels.packsView(); }
    else if (D.old && (!D.here || D.old.split(',').indexOf(D.here) >= 0) && (tab === 'snack' || tab === 'shopping')) { Panels.askPacks(); s += oldView(); }
    if (tab === 'explore') {
      s += g[0].map(row).join('') || '<div class="card"><span class="i">Nothing checked here yet. Tell Claude: “index this area”.</span></div>';
      if (g[1].length) s += '<span class="exnote">From the map, not checked</span>' + g[1].map(row).join('');
      return s;
    }
    s += g[0].map(row).join('') || '<span class="exnone">' + (g[1].length ? 'None with known hours that are open now, but these are here:' : '') + '</span><span class="exnone"' + (g[1].length ? ' style="display:none"' : '') + '>Nothing open' + (kind[tab] ? ' of this kind' : '') + ' within ' + Math.round(D.reachKm) + ' km' + (D.area ? ' of the middle of the map' : ' when you get there') + '</span>';
    var G = [[1, 'Hours unknown'], [2, 'Other side of the motorway'], [3, g[0].length ? 'Closed when you get there' : 'Opens later']];
    if (!g[0].length) G = [G[2], G[1], G[0]]; // nothing open: what opens when is the best there is
    G.forEach(function (x) {
      var l = g[x[0]]; if (!l.length) return;
      s += '<button class="chip exfold" data-more="' + x[0] + '">' + (folded(x[0]) ? '▸ ' : '▾ ') + x[1] + ' (' + (x[0] === 3 ? D.closed : l.length) + ')</button>' + (folded(x[0]) ? '' : l.map(row).join(''));
    });
    return s;
  }

  // ---- One place: a slim bar over the map; a tap on it unfolds the week and the rest ----
  function details(p) {
    var f = function (k, v) { return v ? '<span class="exf"><small>' + k + '</small>' + v + '</span>' : ''; };
    var when = p.hoursAt ? 'checked ' + new Date(p.hoursAt).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }) : p.hours ? 'from OpenStreetMap' : '';
    return (p.summary ? '<span class="exsum">' + esc(p.summary) + '</span>' : '') + (p.note ? '<span class="exsum">🚐 ' + esc(p.note) + '</span>' : '') +
      (p.week ? '<div class="exweek">' + p.week.map(function (d, i) { return '<span' + (i ? '' : ' class="now"') + '><b>' + esc(d[0]) + '</b>' + esc(d[1]) + '</span>'; }).join('') + '<small>' + when + '</small></div>' : p.hours ? f('Hours', esc(p.hours)) : '') +
      f('Rating', p.rating ? stars(p) + ' ' + esc(p.ratedBy || '') : '') + f('Info', esc(p.info || '')) + f('Price', esc(p.price || '')) + f('Visit', p.visitMin ? p.visitMin + ' min' : '') + f('Address', esc(p.addr || '')) + f('Phone', esc(p.phone || '')) + f('Website', esc(String(p.web || '').replace(/^https?:\/\/(www\.)?/, '').replace(/\/$/, '')));
  }
  function bar(p) {
    var today = p.week && p.week[0][1], more = details(p);
    // "Closed · opens 09:00" already says it all when today is one stretch that hasn't begun.
    var sub = [today && today !== 'closed' && today !== '?' && today !== '24 h' ? 'Today ' + esc(today) : '', p.side ? SIDE[p.side] : '', stars(p)].filter(Boolean).join(' · ');
    return (week && more ? '<div class="exmore scrolly">' + more + '</div>' : '') +
      '<div class="exrow"><button class="chip exsq" data-back="1" aria-label="Back to the list">◀</button>' +
      '<button class="exinfo" data-week="1" aria-label="Opening hours and details">' + badge(p) + '<span class="tx"><span class="t ell">' + esc(p.title) + (more ? ' <i>' + (week ? '▾' : '▴') + '</i>' : '') + '</span>' +
      '<span class="c ell"><b style="color:' + stateColor(p) + '">' + esc(p.open || (p.state === 'open' ? 'Always open' : 'Hours unknown')) + '</b>' + (sub ? ' · ' + sub : '') + '</span></span><span class="km">' + kmText(p.km) + '<em>' + p.min + ' min</em></span></button>' +
      (wide() < 3 ? '<button class="chip exsq g" data-g="1" aria-label="Google Maps">G</button>' : '') + '<button class="chip go" data-go="1">Drive</button></div>';
  }

  // ---- The map ----
  /** A place on the map: its chain's logo or a coloured disc, with a small dot for open, unknown or closed. */
  function pin(p, l, R, on, col, at) {
    var i = R * 0.68;
    return '<g ' + at + '><circle r="' + R + '" fill="' + (l ? '#FFFFFF' : disc(p)[0]) + '" stroke="' + (on ? '#FFFFFF' : '#04060A') + '" stroke-width="' + (on ? 5 : 1.5) + '"></circle>' +
        (l ? '<image href="' + l + '" x="' + -i + '" y="' + -i + '" width="' + 2 * i + '" height="' + 2 * i + '"></image>' : '<text y="' + (R * 0.38).toFixed(1) + '" font-size="' + (R * 1.1).toFixed(0) + '" text-anchor="middle" fill="#FFFFFF" font-weight="700">' + (disc(p)[1] ? (disc(p)[1].length > 1 ? '<tspan font-size="' + (R * 0.8).toFixed(0) + '">' + disc(p)[1] + '</tspan>' : disc(p)[1]) : icon(p)) + '</text>') +
        // Open, unknown or closed: a small dot, not a ring around everything.
        '<circle cx="' + (R * 0.72).toFixed(1) + '" cy="' + (-R * 0.72).toFixed(1) + '" r="7" fill="' + col + '" stroke="#04060A" stroke-width="2"></circle></g>';
  }
  function view() {
    var el = $('exMap'), pts = [], c = H.pos;
    if (tab === 'explore') { D.list.filter(function (p) { return p.checked || D.list.length < 30; }).slice(0, 30).forEach(function (p) { pts.push([p.lat, p.lng]); }); pts.push(D.center); }
    else { if (c) pts.push([c[0], c[1]]); (D.line || []).forEach(function (q) { pts.push(q); }); var use = D.list.filter(function (p) { return p.group === 0; }); if (!use.length) use = D.list.filter(function (p) { return p.group !== 2; });
      use.slice().sort(function (a, b) { return a.km - b.km; }).slice(0, D.line ? 4 : 12).forEach(function (p) { pts.push([p.lat, p.lng]); }); }
    if (!pts.length) return null;
    return Panels.fitView(pts, el.clientWidth, el.clientHeight, 40, 80, sel ? 150 : lay === 'peek' ? peekH() + 20 : 40, 15);
  }
  function peekH() { var k = $('exPeek'); return k && k.offsetHeight ? k.offsetHeight : 200;
  }
  function draw() {
    var el = $('exMap'); if (!el || !D || !el.clientWidth) return;
    if (!V) V = view(); if (!V) return;
    var m = drawTiles(el, V.z, V.cx, V.cy), s = '', top = '', w = el.clientWidth, h = el.clientHeight; marks = [];
    var R0 = window.route || [];
    if (R0.length > 1) s += '<path d="' + R0.map(function (q, i) { var x = m.p(q[0], q[1]); return (i ? 'L' : 'M') + x[0].toFixed(1) + ' ' + x[1].toFixed(1); }).join('') + '" fill="none" stroke="#2E8BFF" stroke-opacity="0.55" stroke-width="6" stroke-linejoin="round" stroke-linecap="round"></path>';
    var dst = H.trip && H.trip.dest; if (dst && dst.lat != null) { var dq = m.p(dst.lat, dst.lng); s += '<g transform="translate(' + dq[0].toFixed(1) + ' ' + dq[1].toFixed(1) + ')"><circle r="13" fill="#FFFFFF" stroke="#04060A" stroke-width="3"></circle><text y="7" font-size="18" text-anchor="middle">🏁</text></g>'; }
    if (D.line) s += '<path d="' + D.line.map(function (q, i) { var x = m.p(q[0], q[1]); return (i ? 'L' : 'M') + x[0].toFixed(1) + ' ' + x[1].toFixed(1); }).join('') + '" fill="none" stroke="#2E8BFF" stroke-width="7" stroke-linejoin="round" stroke-linecap="round" opacity="0.85"></path>';
    // Chains first (their logo, big), then the rest smaller; folded-away and crowded ones only as dots.
    var taken = [], show = D.list.map(function (p) { return { p: p, l: logo(p) }; });
    show = show.filter(function (x) { return x.p.id === sel; }).concat(show.filter(function (x) { return x.p.id !== sel && x.l; }), show.filter(function (x) { return x.p.id !== sel && !x.l; }));
    show.forEach(function (x) {
      var p = x.p, q = m.p(p.lat, p.lng), on = p.id === sel, R = on ? 34 : x.l ? 25 : 18; if (q[0] < -40 || q[1] < -40 || q[0] > w + 40 || q[1] > h + 40) return;
      var small = !on && ((p.group > 1 && folded(p.group)) || (p.group === 1 && tab !== 'explore' && folded(1)) || taken.some(function (t) { return Math.abs(t[0] - q[0]) < R + t[2] - 6 && Math.abs(t[1] - q[1]) < R + t[2] - 6; }));
      if (!small) taken.push([q[0], q[1], R]);
      marks.push({ id: p.id, x: q[0], y: q[1], small: small });
      var col = p.group === 3 ? '#FF8A8A' : p.group === 2 ? '#8D9AAB' : p.state === 'open' ? '#3DDC97' : '#F2C46B', at = 'transform="translate(' + q[0].toFixed(1) + ' ' + q[1].toFixed(1) + ')"';
      if (small) { s += '<circle ' + at + ' r="6" fill="' + col + '" stroke="#04060A" stroke-width="2"></circle>'; return; }
      top = pin(p, x.l, R, on, col, at) + top;
    });
    var c = H.pos && m.p(H.pos[0], H.pos[1]);
    if (c) top += carMark(c[0], c[1], H.pos[2]);
    m.svg.innerHTML = s + top;
  }

  // ---- Google Maps (its website) for the chosen place ----
  function gmap() {
    var p = sel && find(sel), el = !p ? null : wide() === 3 ? $('exG') : google ? $('panelBody') : null;
    if (el) Panels.gShow(Panels.mapsUrl(p), el); else Panels.gHide();
  }

  function choose(id) {
    sel = id; google = false; week = false; renderPanel();
    var p = id && find(id), m = $('exMap'); if (!p || !V || !m) return;
    // Under the bar or off the edge: move the map there.
    var x = lon2x(p.lng, V.z), y = lat2y(p.lat, V.z), dy = y - V.cy + m.clientHeight / 2;
    if (Math.abs(x - V.cx) > m.clientWidth / 2 - 50 || dy < 50 || dy > m.clientHeight - 170) { V = { z: V.z, cx: x, cy: y + 60 }; draw(); }
  }
  /** peek = map with the best two at its foot · list = the whole list beside or under the map · map = the map alone. */
  function setLay(l) { if (l === lay) return; lay = l; if (!area) V = null; renderPanel(); }
  function setTab(t) { tab = t; D = null; sel = null; week = false; more = {}; if (!area) V = null; google = false; last = ''; renderPanel(); load(); }

  function tabs() {
    var n = wide(); $('second').classList.toggle('exnarrow', $('panelBody').clientWidth < 900);
    var h = google && n < 3 ? '<button class="chip extab" data-gback="1">◀ Back</button>' : TABS.map(function (t) { return '<button class="chip extab' + (t[0] === tab ? ' sel' : '') + '" data-tab="' + t[0] + '" aria-label="' + t[2] + '">' + t[1] + (n > 1 ? ' ' + t[2] : '') + '</button>'; }).join('');
    h += '<button class="chip extab" data-close="1" aria-label="Close">' + (n > 1 ? 'Close' : '✕') + '</button>';
    if ($('exBar').getAttribute('data-h') !== h) { $('exBar').setAttribute('data-h', h); $('exBar').innerHTML = h; fixGaps($('exBar')); }
  }
  $('exBar').addEventListener('click', function (e) {
    if (e.target.closest('[data-close]')) { closePanel(); return; }
    if (e.target.closest('[data-gback]')) { google = false; renderPanel(); return; }
    var b = e.target.closest('[data-tab]'); if (b) setTab(b.getAttribute('data-tab'));
  });

  PANELS.Explore = {
    title: ' ',
    enter: function () { home(); lay = 'peek'; tab = 'pit'; kind = {}; D = null; sel = null; more = {}; V = null; google = false; last = ''; $('second').classList.add('exmode'); load(); },
    leave: function () { $('second').classList.remove('exmode'); Panels.gHide(); google = false; },
    render: function (body) {
      var n = wide(), p = sel && find(sel); if (sel && D && !p) sel = null; tabs();
      if (!$('exList') || body.getAttribute('data-n') !== '' + n) {
        body.setAttribute('data-n', n);
        body.innerHTML = '<div id="exWrap" class="exwrap c' + n + '"><div id="exList" class="exlist scrolly"></div><div class="exmap"><div id="exMap" class="osm"></div>' +
          '<div id="exChips" class="exchips exfloat"></div><button class="chip bmfit" data-fit="1">Around me</button><button class="chip exmaponly" data-lay="peek">☰</button><div id="exPeek" class="expeek"></div><div id="exSel" class="exsel"></div></div><div id="exG" class="exg"></div></div>';
        mapGestures($('exMap'), function () { return V; }, function (v) { V = v; if (lay === 'list' && wide() === 1) setLay('peek'); draw(); look(); }, 5, 18, { free: true, tap: function (x, y) {
          var best = null, bd = 46; marks.forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)) + (k.small ? 12 : 0); if (d < bd) { bd = d; best = k; } }); if (best) choose(best.id);
        } });
      }
      var L = p ? 'sel' : lay, W = $('exWrap'); ['peek', 'list', 'map', 'sel'].forEach(function (k) { W.classList.toggle('lay-' + k, k === L); });
      $('exG').style.display = n === 3 && p ? 'block' : 'none'; $('exSel').innerHTML = p ? bar(p) : '';
      var ch = chips(); if ($('exChips').getAttribute('data-h') !== ch + tab) { $('exChips').setAttribute('data-h', ch + tab); $('exChips').innerHTML = ch; }
      if (L === 'peek') { $('exPeek').innerHTML = peek(); fixGaps($('exPeek')); }
      if (L === 'list') $('exList').innerHTML = !H.pos && !D ? '<div class="empty">Waiting for the car\'s position…</div>' : D === null ? '<div class="empty">Looking…</div>' : list();
      draw(); gmap();
    },
    onClick: function (e) {
      var q = function (a) { var b = e.target.closest('[data-' + a + ']'); return b && b.getAttribute('data-' + a); }, x;
      if ((x = q('lay'))) setLay(lay === 'map' && x === 'peek' ? 'peek' : x);
      else if (q('fit')) { home(); last = ''; draw(); load(); }
      else if (q('back')) choose(null);
      else if (q('go')) { var p = find(sel); if (p && Host) { Host.navigate(p.title, p.addr || '', p.lat, p.lng); closePanel(); } }
      else if (q('week')) { week = !week; renderPanel(); }
      else if (q('g')) { google = true; renderPanel(); }
      else if ((x = q('dl'))) { Panels.packsInstall(x.length === 2 ? x : ''); renderPanel(); }
      else if ((x = q('more'))) { more[x] = folded(+x); renderPanel(); }
      else if ((x = q('ek')) != null) { kind[tab] = x; if (!area) V = null; last = ''; $('exList').scrollTop = 0; load(); }
      else if ((x = q('ex'))) choose(x);
    }
  };

  return {
    // Shared with Claude's results (claude.js).
    badge: badge, logo: logo, pin: pin, stateColor: stateColor, kmText: kmText,
    onData: function (json) {
      var d = null; try { d = JSON.parse(json); } catch (e) {}
      if (!d) { setTimeout(function () { if (S.panel === 'Explore' && !D) load(); }, 2000); return; }
      if (S.panel !== 'Explore' || d.tab !== tab || d.kind !== (kind[tab] || '') || d.area !== area) return;
      if (json === last) return; last = json;
      var y = $('exList') ? $('exList').scrollTop : 0; D = d; renderPanel(); $('exList').scrollTop = y;
    },
    /** Dock's download of the offline places: [done] = look again. */
    onPacks: function (done) { if (done) load(); else if (D && (!D.packs || D.old)) renderPanel(); },
    /** New checked places arrived. */
    fresh: function () { if (S.panel === 'Explore') load(); },
    resize: function () { if (S.panel === 'Explore') { if (!area) V = null; renderPanel(); } },
    /** Once a second: the car moves on, so does the list. */
    poll: function () { if (S.panel === 'Explore' && Date.now() - asked > (D && (!D.packs || D.old) ? 5000 : 15000)) load(); }
  };
})();
