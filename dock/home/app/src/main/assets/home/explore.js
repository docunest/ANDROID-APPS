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
    shopping: [['', 'All'], ['grocery', '🛒'], ['bazaar', '🏮'], ['mall', '🏬']]
  };
  var WORD = { fuel: 'Fuel', toilets: 'Toilets', parking: 'Parking', rest: 'Rest areas', water: 'Water', dump: 'Camper service', nature: 'Nature', historic: 'Old places', industrial: 'Industrial', kids: 'Kids', pastry: 'Sweets', fastfood: 'Fast food', grocery: 'Groceries', bazaar: 'Bazaars', mall: 'Malls' };
  var ICON = { fuel: '⛽', toilets: '🚻', parking: '🅿️', rest: '☕', water: '💧', dump: '🚐', castle: '🏰', viewpoint: '⛰️', beach: '🏖️', lighthouse: '🗼', dam: '🌊', quarry: '⛏️', works: '🏭', picnic: '🧺', nature: '🌿',
    historic: '🏛️', village: '🏘️', museum: '🖼️', industrial: '🏭', kids: '🛝', event: '🎪', other: '✨', pastry: '🧁', ice_cream: '🍦', chocolate: '🍫', churros: '🍩', fastfood: '🍔', grocery: '🛒', bazaar: '🏮', mall: '🏬', small_shop: '🏪' };
  var tab = 'pit', kind = {}, D = null, sel = null, more = {}, V = null, marks = [], google = false, asked = 0, last = '', gUrl = '';

  function load() { asked = Date.now(); if (Host && Host.exploreLoad) Host.exploreLoad(tab, kind[tab] || ''); }
  function wide() { var w = $('panelBody').clientWidth; return w >= 1100 ? 3 : w >= 720 ? 2 : 1; }
  function icon(p) { return ICON[p.kind] || '📍'; }
  function find(id) { return D && D.list.filter(function (p) { return p.id === id; })[0]; }
  function kmText(k) { return k < 0.95 ? Math.round(k * 20) * 50 + ' <small>m</small>' : (k < 9.95 ? k.toFixed(1) : Math.round(k)) + ' <small>km</small>'; }
  var SIDE = { yours: 'on your side', other: 'other side of the motorway', right: 'on the right', left: 'across the road', exit: 'leave the motorway' };
  function stateColor(p) { return p.state === 'open' ? '#3DDC97' : p.state === 'closed' ? '#FF8A8A' : '#F2C46B'; }
  function stars(p) { return p.rating ? '★ ' + p.rating.toFixed(1) + (p.ratings ? ' (' + p.ratings + ')' : '') : ''; }

  // ---- The list ----
  function row(p) {
    var line = [p.open ? '<b style="color:' + stateColor(p) + '">' + esc(p.open) + '</b>' : '', p.side ? esc(SIDE[p.side]) : '', stars(p), p.info ? esc(p.info) : '', p.summary && !p.info ? esc(p.summary) : ''].filter(Boolean).join(' · ');
    return '<button class="bm ex' + (p.group > 1 ? ' dimmed' : '') + (sel === p.id ? ' sel' : '') + '" data-ex="' + esc(p.id) + '"><span class="ic">' + icon(p) + '</span><span class="tx"><span class="t ell">' + esc(p.title) + (p.checked ? ' <i class="ck">✓</i>' : '') + '</span><span class="c ell">' + (line || esc(p.brand || '')) + '</span></span><span class="km">' + kmText(p.km) + '<em>' + p.min + ' min</em></span></button>';
  }
  /** Is a folded group open? Untouched: only when there's nothing better to show (at night: what opens when). */
  function folded(k) { return more[k] == null ? !(D && !D.list.some(function (p) { return p.group === 0 && D.doubled === 0; }) && k !== 2 && tab !== 'pit') : !more[k]; }
  function head() {
    var s = tab === 'explore' ? (D.centerName ? 'Around ' + esc(D.centerName) : 'Around you') + ' · about 1 h'
      : (D.route ? 'On your way' : 'Around you') + ' · ' + (D.doubled ? 'nothing usable closer, so ' : '') + Math.round(D.reachKm) + ' km';
    return '<div class="exchips">' + CHIPS[tab].map(function (c) { return '<button class="chip' + ((kind[tab] || '') === c[0] ? ' sel' : '') + '" data-ek="' + c[0] + '" aria-label="' + (WORD[c[0]] || 'All') + '">' + c[1] + '</button>'; }).join('') + '</div><span class="exnote">' + s + '</span>';
  }
  function list() {
    var g = [[], [], [], []], s = head(); D.list.forEach(function (p) { g[p.group].push(p); });
    if (!D.packs) { Panels.askPacks(); s += Panels.packsView(); }
    if (tab === 'explore') {
      s += g[0].map(row).join('') || '<div class="card"><span class="i">Nothing checked here yet. Tell Claude: “index this area”.</span></div>';
      if (g[1].length) s += '<span class="exnote">From the map, not checked</span>' + g[1].map(row).join('');
      return s;
    }
    s += g[0].map(row).join('') || '<div class="card"><span class="t">Nothing open' + (kind[tab] ? ' of this kind' : '') + ' within ' + Math.round(D.reachKm) + ' km</span><span class="i">Checked twice as far, too. Tell Claude “index now” to look up opening hours.</span></div>';
    [[1, 'Hours unknown'], [2, 'Other side of the motorway'], [3, 'Closed when you get there']].forEach(function (x) {
      var l = g[x[0]]; if (!l.length) return;
      s += '<button class="chip exfold" data-more="' + x[0] + '">' + (folded(x[0]) ? '▸ ' : '▾ ') + x[1] + ' (' + (x[0] === 3 ? D.closed : l.length) + ')</button>' + (folded(x[0]) ? '' : l.map(row).join(''));
    });
    return s;
  }

  // ---- One place ----
  function details(p) {
    var f = function (k, v) { return v ? '<span class="exf"><small>' + k + '</small>' + v + '</span>' : ''; };
    var when = p.hoursAt ? 'checked ' + new Date(p.hoursAt).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }) : p.hours ? 'from OpenStreetMap' : '';
    return '<div class="extop"><button class="chip" data-back="1" aria-label="Back to the list">◀</button><span class="t">' + icon(p) + ' ' + esc(p.title) + '</span></div>' +
      (p.open || p.group === 1 ? '<span class="exopen" style="color:' + stateColor(p) + '">' + esc(p.open || 'Hours unknown') + '</span>' : '') +
      '<span class="exline">' + kmText(p.km) + ' · ' + p.min + ' min' + (p.side ? ' · ' + SIDE[p.side] : '') + '</span>' +
      '<div class="hg10 exgo"><button class="chip go" data-go="1">Drive there</button>' + (wide() < 3 ? '<button class="chip" data-g="1">Google Maps</button>' : '') + '</div>' +
      (p.rating ? '<span class="exline">' + stars(p) + (p.ratedBy ? ' <small>' + esc(p.ratedBy) + '</small>' : '') + '</span>' : '') +
      (p.summary ? '<span class="exsum">' + esc(p.summary) + '</span>' : '') + (p.note ? '<span class="exsum">🚐 ' + esc(p.note) + '</span>' : '') +
      (p.week ? '<div class="exweek">' + p.week.map(function (d, i) { return '<span' + (i ? '' : ' class="now"') + '><b>' + esc(d[0]) + '</b>' + esc(d[1]) + '</span>'; }).join('') + '<small>' + when + '</small></div>' : p.hours ? f('Hours', esc(p.hours)) : '') +
      f('Info', esc(p.info || '')) + f('Price', esc(p.price || '')) + f('Time to visit', p.visitMin ? p.visitMin + ' min' : '') + f('Address', esc(p.addr || '')) + f('Phone', esc(p.phone || '')) + f('Website', esc(String(p.web || '').replace(/^https?:\/\/(www\.)?/, '').replace(/\/$/, '')));
  }

  // ---- The map ----
  function view() {
    var el = $('exMap'), pts = [], c = H.pos;
    if (tab === 'explore') { D.list.filter(function (p) { return p.checked || D.list.length < 30; }).slice(0, 30).forEach(function (p) { pts.push([p.lat, p.lng]); }); pts.push(D.center); }
    else { if (c) pts.push([c[0], c[1]]); (D.line || []).forEach(function (q) { pts.push(q); }); if (!D.line) D.list.filter(function (p) { return p.group === 0; }).slice(0, 12).forEach(function (p) { pts.push([p.lat, p.lng]); }); }
    if (!pts.length) return null;
    return Panels.fitView(pts, el.clientWidth, el.clientHeight, 40, 50, 40, 15);
  }
  function draw() {
    var el = $('exMap'); if (!el || !D || !el.clientWidth) return;
    if (!V) V = view(); if (!V) return;
    var m = drawTiles(el, V.z, V.cx, V.cy), s = '', top = '', w = el.clientWidth, h = el.clientHeight; marks = [];
    if (D.line) s += '<path d="' + D.line.map(function (q, i) { var x = m.p(q[0], q[1]); return (i ? 'L' : 'M') + x[0].toFixed(1) + ' ' + x[1].toFixed(1); }).join('') + '" fill="none" stroke="#2E8BFF" stroke-width="7" stroke-linejoin="round" stroke-linecap="round" opacity="0.85"></path>';
    // Best on top; far-off kinds that are folded away only as small dots. Crowded ones wait for a closer look.
    var taken = [];
    D.list.forEach(function (p) {
      var q = m.p(p.lat, p.lng), on = p.id === sel; if (q[0] < -30 || q[1] < -30 || q[0] > w + 30 || q[1] > h + 30) return;
      var small = !on && ((p.group > 1 && folded(p.group)) || (p.group === 1 && tab !== 'explore' && folded(1)) || taken.some(function (t) { return Math.abs(t[0] - q[0]) < 34 && Math.abs(t[1] - q[1]) < 34; }));
      if (!small) taken.push(q);
      marks.push({ id: p.id, x: q[0], y: q[1], small: small });
      var col = p.group === 3 ? '#FF8A8A' : p.group === 2 ? '#8D9AAB' : p.state === 'open' ? '#3DDC97' : '#F2C46B', at = 'transform="translate(' + q[0].toFixed(1) + ' ' + q[1].toFixed(1) + ')"';
      if (small) { s += '<circle ' + at + ' r="7" fill="' + col + '" stroke="#04060A" stroke-width="2"></circle>'; return; }
      top = '<g ' + at + '><circle r="' + (on ? 27 : 20) + '" fill="#0A0F16" stroke="' + (on ? '#FFFFFF' : col) + '" stroke-width="' + (on ? 5 : 3) + '"></circle><text y="' + (on ? 11 : 8) + '" font-size="' + (on ? 30 : 22) + '" text-anchor="middle">' + icon(p) + '</text></g>' + top;
    });
    var c = H.pos && m.p(H.pos[0], H.pos[1]);
    if (c) top += '<circle cx="' + c[0] + '" cy="' + c[1] + '" r="20" fill="#2E8BFF" opacity="0.3"></circle><circle cx="' + c[0] + '" cy="' + c[1] + '" r="10" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="5"></circle>';
    m.svg.innerHTML = s + top;
  }

  // ---- Google Maps (its website) for the chosen place ----
  function mapsUrl(p) {
    if (/^https:\/\/www\.google\.com\/maps\//.test(p.gmaps || '')) return p.gmaps;
    return 'https://www.google.com/maps/search/' + encodeURIComponent(p.title + (p.addr ? ', ' + p.addr : '')) + '/@' + p.lat.toFixed(6) + ',' + p.lng.toFixed(6) + ',17z';
  }
  function gmap() {
    var p = sel && find(sel), el = !p ? null : wide() === 3 ? $('exG') : google ? $('panelBody') : null;
    if (!Host || !Host.gmap) return;
    if (!el) { if (gUrl) { gUrl = ''; Host.gmap('', 0, 0, 0, 0, 1); } return; }
    var r = el.getBoundingClientRect(); gUrl = mapsUrl(p);
    Host.gmap(gUrl, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1);
  }

  function choose(id) { sel = id; google = false; renderPanel(); if ($('exList')) $('exList').scrollTop = 0; if (id) { var p = find(id), m = $('exMap'); if (p && V && m) { var x = lon2x(p.lng, V.z), y = lat2y(p.lat, V.z); if (Math.abs(x - V.cx) > m.clientWidth / 2 - 40 || Math.abs(y - V.cy) > m.clientHeight / 2 - 40) V = { z: V.z, cx: x, cy: y }; draw(); } } }
  function setTab(t) { tab = t; D = null; sel = null; more = {}; V = null; google = false; last = ''; renderPanel(); load(); }

  PANELS.Explore = {
    title: ' ',
    enter: function () { tab = 'pit'; kind = {}; D = null; sel = null; more = {}; V = null; google = false; last = ''; load(); },
    leave: function () { if (gUrl && Host) Host.gmap('', 0, 0, 0, 0, 1); gUrl = ''; google = false; },
    tools: function () {
      if (google && wide() < 3) return '<button class="chip" data-gback="1">◀ Back</button>';
      return TABS.map(function (t) { return '<button class="chip extab' + (t[0] === tab ? ' sel' : '') + '" data-tab="' + t[0] + '">' + (wide() > 1 ? t[1] + ' ' : '') + t[2] + '</button>'; }).join('');
    },
    onTool: function (e) {
      if (e.target.closest('[data-gback]')) { google = false; renderPanel(); return; }
      var b = e.target.closest('[data-tab]'); if (b) setTab(b.getAttribute('data-tab'));
    },
    render: function (body) {
      var n = wide(), p = sel && find(sel); if (sel && D && !p) sel = null;
      if (!$('exList') || body.getAttribute('data-n') !== '' + n) {
        body.setAttribute('data-n', n);
        body.innerHTML = '<div class="exwrap c' + n + '"><div id="exList" class="exlist scrolly"></div><div class="exmap"><div id="exMap" class="osm"></div><button class="chip bmfit" data-fit="1">Show all</button></div><div id="exG" class="exg"></div></div>';
        mapGestures($('exMap'), function () { return V; }, function (v) { V = v; draw(); }, 5, 18, { free: true, tap: function (x, y) {
          var best = null, bd = 46; marks.forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)) + (k.small ? 12 : 0); if (d < bd) { bd = d; best = k; } }); if (best) choose(best.id);
        } });
      }
      $('exG').style.display = n === 3 && p ? 'block' : 'none';
      $('exList').innerHTML = !H.pos && !D ? '<div class="empty">Waiting for the car\'s position…</div>' : D === null ? '<div class="empty">Looking…</div>' : p ? details(p) : list();
      draw(); gmap();
    },
    onClick: function (e) {
      var q = function (a) { var b = e.target.closest('[data-' + a + ']'); return b && b.getAttribute('data-' + a); }, x;
      if (q('fit')) { V = null; draw(); }
      else if (q('back')) choose(null);
      else if (q('go')) { var p = find(sel); if (p && Host) { Host.navigate(p.title, p.addr || '', p.lat, p.lng); closePanel(); } }
      else if (q('g')) { google = true; renderPanel(); }
      else if (q('dl')) { Panels.packsInstall(); renderPanel(); }
      else if ((x = q('more'))) { more[x] = folded(+x); renderPanel(); }
      else if ((x = q('ek')) != null) { kind[tab] = x; V = null; last = ''; $('exList').scrollTop = 0; load(); }
      else if ((x = q('ex'))) choose(x);
    }
  };

  return {
    onData: function (json) {
      var d = null; try { d = JSON.parse(json); } catch (e) {}
      if (!d) { setTimeout(function () { if (S.panel === 'Explore' && !D) load(); }, 2000); return; }
      if (S.panel !== 'Explore' || d.tab !== tab || d.kind !== (kind[tab] || '')) return;
      if (json === last) return; last = json;
      var y = $('exList') ? $('exList').scrollTop : 0; D = d; renderPanel(); $('exList').scrollTop = y;
    },
    /** Dock's download of the offline places: [done] = look again. */
    onPacks: function (done) { if (done) load(); else if (D && !D.packs) renderPanel(); },
    /** New checked places arrived. */
    fresh: function () { if (S.panel === 'Explore') load(); },
    resize: function () { if (S.panel === 'Explore') { V = null; renderPanel(); } },
    /** Once a second: the car moves on, so does the list. */
    poll: function () { if (S.panel === 'Explore' && Date.now() - asked > (D && !D.packs ? 5000 : 15000)) load(); }
  };
})();
