/* Phase 4 panels over the widget pages: Bookmarks, Explore, Video, What's here, Settings (SPEC §2).
   Same layout as Apps: the menu strip and the map stay; big rows, nearest first, no typing. */
'use strict';
var Panels = (function () {
  var data = {}, loading = {}, sel = null, exploreKind = 'all', packs = null, packsAsked = 0;
  function load(name) { if (!Host || loading[name]) return; loading[name] = 1; Host.panelLoad(name); }
  function bodyRect() { return $('panelBody').getBoundingClientRect(); }
  function dist(lat, lng) {
    if (!H.pos || lat == null || lng == null) return null;
    var R = 6371000, p1 = H.pos[0] * Math.PI / 180, p2 = lat * Math.PI / 180, dp = p2 - p1, dl = (lng - H.pos[1]) * Math.PI / 180;
    var a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
    return 2 * R * Math.asin(Math.sqrt(a));
  }
  function bearing(lat, lng) {
    var p1 = H.pos[0] * Math.PI / 180, p2 = lat * Math.PI / 180, dl = (lng - H.pos[1]) * Math.PI / 180;
    var b = Math.atan2(Math.sin(dl) * Math.cos(p2), Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl)) * 180 / Math.PI;
    return ['↑', '↗', '→', '↘', '↓', '↙', '←', '↖'][Math.round(((b + 360) % 360) / 45) % 8];
  }
  function km(m) { return m == null ? '' : m < 1000 ? Math.round(m / 10) * 10 + ' m' : (m < 10000 ? (m / 1000).toFixed(1) : Math.round(m / 1000)) + ' km'; }
  function where(lat, lng) { var d = dist(lat, lng); return d == null ? '' : bearing(lat, lng) + ' ' + km(d); }
  function ago(t) { if (!t) return ''; var m = Math.round((Date.now() - t) / 60000); return m < 60 ? m + ' min ago' : m < 1440 ? Math.round(m / 60) + ' h ago' : Math.round(m / 1440) + ' d ago'; }
  function wait(msg) { return '<div class="empty">' + msg + '</div>'; }

  // ---- Bookmarks (owner, 2026-12-22): big, and only what still matters (BookmarkList.kt picks it) ----
  // Tap = drive there. Hold = its map over Waze; the finger can slide on to other places, lifting closes it,
  // sliding onto the map keeps it open. "More" = everything, with a search.
  var bmAll = false, bmQ = '';
  function bmPlain(s) { return String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase(); }
  function bmList() {
    var d = data.bookmarks || {}, all = d.places || [], by = {};
    all.forEach(function (p) { by[p.id] = p; });
    if (!bmAll) return (d.short || []).map(function (id) { return by[id]; }).filter(Boolean);
    var words = bmPlain(bmQ).split(/\s+/).filter(Boolean);
    return all.filter(function (p) { var t = bmPlain(p.title + ' ' + p.address + ' ' + p.city); return words.every(function (w) { return t.indexOf(w) >= 0; }); })
      .sort(function (a, b) { return Math.max(b.opened, b.created) - Math.max(a.opened, a.created); });
  }
  function bmTown(p) { return [p.city, p.region].filter(Boolean).join(', '); }
  function bmKm(p) {
    var m = dist(p.lat, p.lng); if (m == null) return '';
    var n = m < 950 ? Math.round(m / 50) * 50 : m < 9950 ? (m / 1000).toFixed(1) : Math.round(m / 1000);
    return '<small>' + bearing(p.lat, p.lng) + '</small> ' + n + ' <small>' + (m < 950 ? 'm' : 'km') + '</small>';
  }
  function bmIcon(p) { return p.camp ? '⛺' : String(p.icon || '').split(' ')[0].replace('❔', '📍') || '📍'; }
  function bmRows(l) {
    return l.map(function (p) {
      var fresh = !p.opened && Date.now() - p.created < 86400000;
      return '<button class="bm' + (p.camp ? ' camp' : '') + (fresh ? ' new' : '') + '" data-bm="' + esc(p.id) + '"><span class="ic">' + bmIcon(p) + '</span><span class="tx"><span class="t ell">' + esc(p.title) + '</span><span class="c ell">' + esc(bmTown(p) || (p.lat == null ? 'exact spot not known' : '')) + '</span></span><span class="km">' + bmKm(p) + '</span></button>';
    }).join('');
  }
  function bmGo(p) {
    if (!Host || !p) return;
    Host.navigate(p.title, p.address || '', p.lat == null ? NaN : p.lat, p.lng == null ? NaN : p.lng);
    if (Host.placeOpened) Host.placeOpened(p.id);
    closePanel();
  }
  PANELS.Bookmarks = {
    title: 'Bookmarks',
    enter: function () { bmAll = false; bmQ = ''; BV.v = null; BV.sel = ''; loading.bookmarks = 0; delete data.bookmarks; load('bookmarks'); },
    leave: function () { pvClose(); },
    tools: function () { return bmAll ? '<button class="chip" data-less="1">◀ Short list</button>' : ''; },
    onTool: function (e) { if (e.target.closest('[data-less]')) { bmAll = false; bmQ = ''; BV.v = null; renderPanel(); bmScroller().scrollTop = 0; } },
    render: function (body) {
      var d = data.bookmarks;
      if (PV.p) return; // a place's map is open: the rows under the finger stay
      if (d === undefined) { body.innerHTML = wait('Loading places sent to the car…'); return; }
      if (d === null) { body.innerHTML = wait("Dock isn't answering, so the places can't be read."); return; }
      if (bmAll) {
        body.innerHTML = bmWrap('<input id="bmQ" class="bmq" type="text" placeholder="Search name or town" autocomplete="off" aria-label="Search places"><div id="bmRows" class="vg10"></div>');
        $('bmQ').value = bmQ;
        $('bmQ').addEventListener('input', function () { bmQ = this.value; BV.v = null; bmFill(); });
        bmMapStart(); bmFill(); return;
      }
      var l = bmList();
      body.innerHTML = bmWrap((bmRows(l) || wait('Nothing near or new. Share a place from the phone to MapPal.')) + '<button class="chip bmmore" data-more="1">More</button>');
      bmMapStart();
    },
    onClick: function (e) {
      if (PV.swallow) { PV.swallow = false; return; }
      if (e.target.closest('[data-more]')) { bmAll = true; BV.v = null; renderPanel(); bmScroller().scrollTop = 0; return; }
      if (e.target.closest('[data-fit]')) { BV.v = null; bmDraw(); return; }
      var b = e.target.closest('[data-bm]'); if (b) bmGo(bmById(b.getAttribute('data-bm')));
    }
  };
  function bmFill() { $('bmRows').innerHTML = bmRows(bmList().slice(0, 150)) || wait('Nothing found.'); fixGaps($('bmRows')); bmDraw(); }
  function bmById(id) { return ((data.bookmarks || {}).places || []).filter(function (p) { return p.id === id; })[0]; }

  // ---- Beside the list, when there's room: all its places and the car. A tap on one finds it in the list. ----
  var BV = { v: null, sel: '', marks: [], key: '' };
  function bmWide() { return $('panelBody').clientWidth >= 860; }
  function bmWrap(h) {
    return bmWide() ? '<div class="bmsplit"><div id="bmLeft" class="bmleft scrolly">' + h + '</div><div class="bmmap"><div id="bmMap" class="osm"></div><button class="chip bmfit" data-fit="1">Show all</button></div></div>' : '<div class="vg10">' + h + '</div>';
  }
  function bmScroller() { return $('bmLeft') || $('panelBody'); }
  function bmMapStart() {
    var el = $('bmMap'); if (!el) return;
    mapGestures(el, function () { return BV.v; }, function (v) { BV.v = v; bmDraw(); }, 3, 18, { free: true, tap: function (x, y) {
      var best = null, bd = 50; BV.marks.forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)); if (d < bd) { bd = d; best = k; } });
      if (best) bmFind(best.id); else if (BV.sel) { BV.sel = ''; bmFind(''); }
    } });
    bmDraw();
  }
  function bmFind(id) {
    BV.sel = id;
    Array.prototype.forEach.call(document.querySelectorAll('.bm'), function (b) {
      var on = b.getAttribute('data-bm') === id; b.classList.toggle('sel', on);
      if (on) { var s = bmScroller(); s.scrollTop += (b.getBoundingClientRect().top - s.getBoundingClientRect().top) / scale - (s.clientHeight - b.offsetHeight) / 2; }
    });
    bmDraw();
  }
  /** The view that shows all [pts], with room at the edges. */
  function fitView(pts, w, h, pad, padT, padB, maxZ) {
    var x0 = 9, x1 = -9, y0 = 9, y1 = -9;
    pts.forEach(function (p) { var x = lon2x(p[1], 0) / 256, y = lat2y(p[0], 0) / 256; x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); });
    var z = maxZ, sx = (x1 - x0) * 256, sy = (y1 - y0) * 256;
    if (sx > 0) z = Math.min(z, Math.log((w - 2 * pad) / sx) / Math.LN2); if (sy > 0) z = Math.min(z, Math.log((h - padT - padB) / sy) / Math.LN2);
    z = Math.max(2, z); var k = 256 * Math.pow(2, z);
    return { z: z, cx: (x0 + x1) / 2 * k, cy: (y0 + y1) / 2 * k - (padT - padB) / 2 };
  }
  function bmDraw() {
    var el = $('bmMap'); if (!el || !el.clientWidth) return;
    var l = bmList().slice(0, 150).filter(function (p) { return p.lat != null; }), pts = l.map(function (p) { return [p.lat, p.lng]; });
    if (H.pos) pts.push([H.pos[0], H.pos[1]]);
    if (!pts.length) { el.innerHTML = ''; el.removeAttribute('data-k'); return; }
    if (!BV.v) BV.v = fitView(pts, el.clientWidth, el.clientHeight, 45, 70, 45, 14.5);
    var m = drawTiles(el, BV.v.z, BV.v.cx, BV.v.cy), s = '', top = ''; BV.marks = [];
    // The list's first ones lie on top; the chosen one above all, with its name.
    l.slice().reverse().forEach(function (p) {
      var q = m.p(p.lat, p.lng), on = p.id === BV.sel; if (q[0] < -40 || q[1] < -40 || q[0] > el.clientWidth + 40 || q[1] > el.clientHeight + 40) return;
      BV.marks.push({ id: p.id, x: q[0], y: q[1] });
      var g = '<g transform="translate(' + q[0].toFixed(1) + ' ' + q[1].toFixed(1) + ')"><circle r="' + (on ? 28 : 21) + '" fill="#0A0F16" stroke="' + (on ? '#FFFFFF' : p.camp ? '#3DDC97' : '#2E8BFF') + '" stroke-width="' + (on ? 5 : 3) + '"></circle><text y="' + (on ? 11 : 8) + '" font-size="' + (on ? 32 : 23) + '" text-anchor="middle">' + bmIcon(p) + '</text></g>';
      if (!on) { s += g; return; }
      var name = p.title.length > 26 ? p.title.slice(0, 25) + '…' : p.title, hw = name.length * 6.5, tx = Math.max(hw + 10, Math.min(el.clientWidth - hw - 10, q[0]));
      top = g + '<text x="' + tx.toFixed(1) + '" y="' + (q[1] + (q[1] > el.clientHeight - 70 ? -42 : 60)).toFixed(1) + '" fill="#FFFFFF" font-size="24" font-weight="700" text-anchor="middle" stroke="#04060A" stroke-width="5" paint-order="stroke">' + esc(name) + '</text>';
    });
    var c = H.pos && m.p(H.pos[0], H.pos[1]);
    if (c) s += '<circle cx="' + c[0] + '" cy="' + c[1] + '" r="20" fill="#2E8BFF" opacity="0.3"></circle><circle cx="' + c[0] + '" cy="' + c[1] + '" r="10" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="5"></circle>';
    BV.marks.reverse(); m.svg.innerHTML = s + top;
    BV.key = bmPosKey();
  }
  function bmPosKey() { return H.pos ? H.pos[0].toFixed(3) + ',' + H.pos[1].toFixed(3) : ''; }

  // The held place on a map, over the primary app ----
  var PV = { p: null, lock: false, hold: null, V: null, swallow: false, made: false };
  function pvOpen(p) {
    var el = $('placeView');
    if (!PV.made) {
      PV.made = true;
      el.innerHTML = '<div id="pvMap" class="osm"></div><div class="pvtop"><span class="t" id="pvT"></span><span class="c" id="pvC"></span><span class="a" id="pvA"></span></div><div class="pvbot" id="pvB"></div>';
      mapGestures($('pvMap'), function () { return PV.V; }, function (v) { PV.V = v; pvDraw(); }, 3, 18, { free: true });
      $('pvB').addEventListener('click', function (e) {
        var b = e.target.closest('[data-pv]'), q = PV.p; if (!b || !q) return; var a = b.getAttribute('data-pv');
        if (a === 'go') bmGo(q);
        else if (a === 'close') pvClose();
        else if (a === 'g') { pvClose(); var r = bodyRect(); Host.mapsBeside(q.title, q.lat, q.lng, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1); }
        else if (a === 'camp') { q.camp = !q.camp; if (Host && Host.placeCamp) Host.placeCamp(q.id, q.camp); PV.dirty = true; pvButtons(); }
      });
    }
    if (!PV.p) {
      var w = curW();
      el.style.left = '144px'; el.style.top = '16px'; el.style.width = w + 'px'; el.style.height = '688px'; el.style.display = 'block';
      if (Host && Host.overMap) Host.overMap(true); // Waze runs on underneath
    }
    if (PV.p === p) return;
    PV.p = p; PV.V = null;
    $('pvT').textContent = bmIcon(p) + ' ' + p.title;
    var m = dist(p.lat, p.lng); $('pvC').textContent = [m == null ? '' : bearing(p.lat, p.lng) + ' ' + km(m), bmTown(p)].filter(Boolean).join(' · ');
    $('pvA').textContent = p.address || (p.lat == null ? 'No address or exact spot: Waze searches it by name' : 'No address known, only the spot on the map');
    Array.prototype.forEach.call(document.querySelectorAll('.bm'), function (b) { b.classList.toggle('held', b.getAttribute('data-bm') === p.id); });
    pvDraw(); pvButtons();
  }
  function pvButtons() {
    $('placeView').classList.toggle('lock', PV.lock);
    $('pvB').innerHTML = !PV.lock ? '<span class="pvhint">Slide onto the map to keep it open</span>'
      : '<button class="chip go" data-pv="go">Drive there</button>' + (PV.p.lat != null ? '<button class="chip" data-pv="g">Google Maps</button>' : '') +
        '<button class="chip" data-pv="camp">' + (PV.p.camp ? 'Not a campsite' : '⛺ It\'s a campsite') + '</button><button class="chip" data-pv="close">Close</button>';
    fixGaps($('placeView'));
  }
  /** The car and the place, both in view, between the texts above and the buttons below. */
  function pvDraw() {
    var el = $('pvMap'), p = PV.p, w = el.clientWidth, h = el.clientHeight, pts = [];
    if (H.pos) pts.push([H.pos[0], H.pos[1]]); if (p.lat != null) pts.push([p.lat, p.lng]);
    if (!pts.length) { el.innerHTML = ''; el.removeAttribute('data-k'); return; }
    if (!PV.V) {
      PV.V = fitView(pts, w, h, 70, 210, 130, 14.5);
    }
    var m = drawTiles(el, PV.V.z, PV.V.cx, PV.V.cy), s = '';
    var c = H.pos && m.p(H.pos[0], H.pos[1]), q = p.lat != null && m.p(p.lat, p.lng);
    if (c && q) s += '<path d="M' + c[0] + ' ' + c[1] + ' L' + q[0] + ' ' + q[1] + '" stroke="#9CC8FF" stroke-width="4" stroke-dasharray="4 12" stroke-linecap="round"></path>';
    if (c) s += '<circle cx="' + c[0] + '" cy="' + c[1] + '" r="24" fill="#2E8BFF" opacity="0.3"></circle><circle cx="' + c[0] + '" cy="' + c[1] + '" r="12" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="6"></circle>';
    if (q) s += '<path transform="translate(' + q[0] + ' ' + q[1] + ')" d="M0 0c-14 -18 -20 -27 -20 -37a20 20 0 0 1 40 0c0 10 -6 19 -20 37z" fill="#FF5A5F" stroke="#FFFFFF" stroke-width="3"></path><circle cx="' + q[0] + '" cy="' + (q[1] - 37) + '" r="7" fill="#FFFFFF"></circle>';
    m.svg.innerHTML = s;
  }
  function pvClose() {
    if (!PV.p) return;
    PV.p = null; PV.lock = false; $('placeView').style.display = 'none';
    if (Host && Host.overMap) Host.overMap(false);
    Array.prototype.forEach.call(document.querySelectorAll('.bm.held'), function (b) { b.classList.remove('held'); });
    if (PV.dirty) { PV.dirty = false; loading.bookmarks = 0; setTimeout(function () { load('bookmarks'); }, 400); }
  }
  // Holding and sliding. Before the hold (350 ms still) a move is the list's own scrolling.
  (function () {
    var body = $('panelBody');
    function under() {
      var h = PV.hold, el = document.elementFromPoint(h.x, h.y); if (!el) return;
      if (el.closest('#placeView')) { if (!PV.lock) { PV.lock = true; pvButtons(); } return; }
      if (PV.lock) return;
      var b = el.closest('[data-bm]'); if (b) { var p = bmById(b.getAttribute('data-bm')); if (p) pvOpen(p); }
    }
    body.addEventListener('pointerdown', function (e) {
      PV.swallow = false;
      var b = S.panel === 'Bookmarks' && e.target.closest('[data-bm]'); if (!b || PV.hold) return;
      if (PV.p) pvClose(); // a kept map is open: this starts over
      var id = e.pointerId, h = PV.hold = { x: e.clientX, y: e.clientY, x0: e.clientX, y0: e.clientY, on: false };
      h.t = setTimeout(function () {
        if (PV.hold !== h) return; h.on = true;
        try { body.setPointerCapture(id); } catch (x) {}
        pvOpen(bmById(b.getAttribute('data-bm')));
        // At the list's edge it scrolls on under the finger.
        h.s = setInterval(function () {
          var sc = bmScroller(), r = sc.getBoundingClientRect(); if (PV.lock || h.x < r.left || h.x > r.right) return;
          var d = h.y > r.bottom - 50 * scale ? 1 : h.y < r.top + 40 * scale ? -1 : 0; if (d) { sc.scrollTop += d * 14; under(); }
        }, 40);
      }, 350);
    });
    body.addEventListener('pointermove', function (e) {
      var h = PV.hold; if (!h) return; h.x = e.clientX; h.y = e.clientY;
      if (h.on) under(); else if (Math.abs(h.x - h.x0) + Math.abs(h.y - h.y0) > 14) end(e);
    });
    function end(e) {
      var h = PV.hold; if (!h) return; PV.hold = null; clearTimeout(h.t); clearInterval(h.s);
      if (h.on) { PV.swallow = true; setTimeout(function () { PV.swallow = false; }, 400); if (!PV.lock) pvClose(); }
    }
    body.addEventListener('pointerup', end); body.addEventListener('pointercancel', end);
    body.addEventListener('touchmove', function (e) { if (PV.hold && PV.hold.on && e.cancelable) e.preventDefault(); }, { passive: false });
  })();

  // ---- Explore: Dock's offline POI index, nearest first; Google Maps side by side ----
  var KINDS = [['all', 'All'], ['fuel', 'Diesel'], ['food', 'Shops & services'], ['camper', 'Camper & WC'], ['kids', 'Kids'], ['cool', 'Cool stuff']];
  var KIND_LAYERS = { fuel: ['fuel'], food: ['grocery', 'rest'], camper: ['aire', 'dump', 'toilets', 'water'], kids: ['playground', 'picnic', 'beach'], cool: ['castle', 'viewpoint', 'lighthouse', 'dam', 'bridge', 'works', 'power', 'quarry', 'airport'] };
  // Explore: a map of what's around (OpenStreetMap tiles with the offline places, or Google Maps
  // in the same spot: the G icon swaps them) and the list below, nearest first.
  var exGoogle = false, exGoogleAt = null;
  var G_ICON = '<span style="font-family:Barlow Condensed,sans-serif;font-size:30px;font-weight:600;color:#4285F4">G</span>';
  var OSM_ICON = '<svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#3DDC97" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6l6-3 6 3 6-3v15l-6 3-6-3-6 3z M9 3v15 M15 6v15"></path></svg>';
  function exRect() { var el = $('exMap'); if (!el) return null; var r = el.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1]; }
  function exShowGoogle(name, lat, lng) {
    var r = exRect(); if (!r || !Host) return;
    exGoogle = true; exGoogleAt = [name, lat, lng];
    Host.mapsBeside.apply(Host, [name, lat, lng].concat(r));
  }
  function exDrawMap(list) {
    var el = $('exMap'); if (!el || !H.pos || exGoogle) return;
    var pts = list.slice(0, 25).concat([{ lat: H.pos[0], lng: H.pos[1] }]);
    var la0 = 90, la1 = -90, lo0 = 180, lo1 = -180;
    pts.forEach(function (p) { la0 = Math.min(la0, p.lat); la1 = Math.max(la1, p.lat); lo0 = Math.min(lo0, p.lng); lo1 = Math.max(lo1, p.lng); });
    var z = 16;
    while (z > 8 && (lon2x(lo1, z) - lon2x(lo0, z) > el.clientWidth - 60 || lat2y(la0, z) - lat2y(la1, z) > el.clientHeight - 60)) z--;
    var m = drawTiles(el, z, (lon2x(lo0, z) + lon2x(lo1, z)) / 2, (lat2y(la0, z) + lat2y(la1, z)) / 2);
    var svg = '';
    list.slice(0, 25).forEach(function (p, i) {
      var q = m.p(p.lat, p.lng);
      svg += '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="17" fill="#0B1017" stroke="#F2C46B" stroke-width="3"></circle><text x="' + q[0].toFixed(1) + '" y="' + (q[1] + 7).toFixed(1) + '" font-size="18" text-anchor="middle">' + p.icon + '</text>';
    });
    var c = m.p(H.pos[0], H.pos[1]);
    svg += '<circle cx="' + c[0] + '" cy="' + c[1] + '" r="20" fill="#2E8BFF" opacity="0.25"></circle><circle cx="' + c[0] + '" cy="' + c[1] + '" r="9" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="4"></circle>';
    m.svg.innerHTML = svg;
  }
  PANELS.Explore = {
    title: 'Explore',
    enter: function () { exGoogle = false; exGoogleAt = null; loading.explore = 0; delete data.explore; load('explore'); },
    leave: function () { if (Host) Host.closeBeside(); exGoogle = false; },
    tools: function () {
      return '<button class="chip" data-gmap="1" aria-label="' + (exGoogle ? 'Back to the OpenStreetMap map' : 'Show Google Maps here') + '" style="width:56px;padding:0;justify-content:center;border-color:#2E8BFF">' + (exGoogle ? OSM_ICON : G_ICON) + '</button>' +
        KINDS.map(function (k) { return '<button class="chip" data-kind="' + k[0] + '" style="border-color:' + (exploreKind === k[0] ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">' + k[1] + '</button>'; }).join('');
    },
    onTool: function (e) {
      if (e.target.closest('[data-gmap]')) {
        if (exGoogle) { exGoogle = false; if (Host) Host.closeBeside(); renderPanel(); }
        else if (H.pos) { renderPanel(); setTimeout(function () { exShowGoogle('Here', H.pos[0], H.pos[1]); renderPanel(); }, 50); }
        return;
      }
      var b = e.target.closest('[data-kind]'); if (b) { exploreKind = b.getAttribute('data-kind'); renderPanel(); }
    },
    render: function (body) {
      var d = data.explore;
      if (!H.pos) { body.innerHTML = wait("Waiting for the car's position…"); return; }
      var list = (d || []).filter(function (p) { return exploreKind === 'all' || KIND_LAYERS[exploreKind].indexOf(p.layer) >= 0; })
        .map(function (p) { p.m = dist(p.lat, p.lng); return p; }).sort(function (a, b) { return a.m - b.m; }).slice(0, 120);
      var below;
      if (d === undefined) below = wait('Looking in the offline map data…');
      else if (d === null) below = wait("Dock isn't answering, so its offline places can't be read.");
      else if (!d.length) { below = packsView(); askPacks(); }
      else if (!list.length) below = wait('Nothing of this kind within 25 km.');
      else below = '<div class="vg8">' + list.map(function (p, i) {
        return '<div class="row"><button class="main" data-nav="' + i + '"><span class="t ell">' + p.icon + ' ' + esc(p.title) + '</span><span class="i ell">' + esc([where(p.lat, p.lng), p.label, p.info].filter(Boolean).join(' · ')) + '</span></button>' +
          '<button class="chip" data-maps="' + i + '" aria-label="Show in Google Maps" style="width:56px;padding:0;justify-content:center">' + G_ICON + '</button></div>';
      }).join('') + '</div>';
      // The map keeps its element across renders, so the Google Maps window above it stays put.
      if (!$('exMap')) body.innerHTML = '<div style="display:flex;flex-direction:column;height:100%"><div id="exMap" class="osm" style="flex:0 0 55%;border-radius:16px"></div><div id="exList" class="scrolly" style="flex:1;min-height:0;margin-top:10px"></div></div>';
      $('exList').innerHTML = below;
      if (exGoogle) $('exMap').innerHTML = '<div class="empty">Google Maps…</div>'; else { $('exMap').removeAttribute('data-k'); exDrawMap(list); }
      PANELS.Explore.list = list;
    },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b || !Host) return; var list = PANELS.Explore.list || [];
      if (b.hasAttribute('data-dl')) { Host.dockDo('packsInstall'); packs = null; packsAsked = 0; askPacks(); renderPanel(); return; }
      var p = list[+(b.getAttribute('data-nav') || b.getAttribute('data-maps'))]; if (!p) return;
      if (b.hasAttribute('data-nav')) { Host.navigate(p.title, '', p.lat, p.lng); closePanel(); }
      else { exShowGoogle(p.title, p.lat, p.lng); renderPanel(); }
    }
  };

  // No offline places here: say what's missing and offer one button (Dock downloads them).
  function askPacks() { var now = Date.now(); if (Host && now - packsAsked > 2000) { packsAsked = now; Host.dockLoad('packs'); } }
  function packsView() {
    if (!packs) return wait('Checking the offline map data…');
    var names = packs.countries || {}, inst = packs.installed || [];
    var all = Object.keys(names).map(function (k) { return names[k]; }).join(', ');
    if (packs.busy || packs.progressCc) {
      return '<div class="card"><span class="t">Downloading offline map data…</span><span class="i">' + esc(packs.progressCc ? (names[packs.progressCc] || packs.progressCc) + ' ' + Math.round((packs.progress || 0) * 100) + '%' : packs.status) + '</span></div>';
    }
    var have = inst.length ? 'On the unit: ' + inst.map(function (k) { return names[k] || k; }).join(', ') + '. Nothing of it is near the car.' : 'No offline map data on the unit yet.';
    return '<div class="card"><span class="t">' + (inst.length ? 'No places nearby' : 'Offline places are missing') + '</span><span class="i">' + esc(have) + ' Available: ' + esc(all) + '.</span>' +
      '<span class="d">' + esc(packs.status || '') + '</span><div class="hg10" style="margin-top:8px"><button class="chip" data-dl="1" style="height:72px;font-size:24px;padding:0 32px;background:#2E8BFF;border-color:#2E8BFF">Download now</button></div></div>';
  }

  // ---- Video: the map shrinks, the real YouTube website over the widget pages ----
  var videoSplit = null;
  // ---- Links sent to the car that aren't places: YouTube videos/playlists and web pages ----
  function mapLink(u) {
    var h = u.hostname.replace(/^www\./, '');
    return /^(maps\.app\.goo\.gl|goo\.gl|g\.co|share\.google|waze\.com|ul\.waze\.com|maps\.apple\.com|openstreetmap\.org|osm\.org)$/i.test(h) ||
      (/^(maps\.)?google\./i.test(h) && (/^maps\./i.test(h) || u.pathname.indexOf('/maps') === 0));
  }
  /** m.youtube.com URL that keeps the video, playlist and start time; null when it isn't YouTube. */
  function ytWatch(raw) {
    var u; try { u = new URL(raw); } catch (e) { return null; }
    var h = u.hostname.replace(/^(www|m|music)\./, ''), id = null, list = u.searchParams.get('list');
    if (h === 'youtu.be') id = u.pathname.slice(1).split('/')[0];
    else if (h === 'youtube.com') {
      if (u.pathname === '/watch') id = u.searchParams.get('v');
      else { var m = u.pathname.match(/^\/(shorts|live|embed)\/([\w-]{6,})/); if (m) id = m[2]; else if (u.pathname !== '/playlist') return null; }
    } else return null;
    if (!id && !list) return null;
    var q = []; if (id) q.push('v=' + encodeURIComponent(id)); if (list) q.push('list=' + encodeURIComponent(list));
    var t = u.searchParams.get('t'); if (id && t) q.push('t=' + encodeURIComponent(t));
    return { kind: id ? 'video' : 'playlist', url: 'https://m.youtube.com/' + (id ? 'watch' : 'playlist') + '?' + q.join('&') };
  }
  function sentLinks(places) {
    return (places || []).map(function (p) {
      var raw = p.resolved && /youtube\.com/.test(p.resolved) ? p.resolved : (p.url || '');
      var yt = ytWatch(raw) || ytWatch(p.url || '');
      if (yt) return { title: p.title, kind: 'yt', yt: yt.kind, url: yt.url, created: p.created, opened: p.opened };
      var u; try { u = new URL(p.url || ''); } catch (e) { return null; }
      if (!/^https?:$/.test(u.protocol) || mapLink(u)) return null;
      return { title: p.title, kind: 'web', url: p.url, host: u.hostname.replace(/^www\./, ''), created: p.created, opened: p.opened };
    }).filter(Boolean).sort(function (a, b) { return Math.max(b.opened, b.created) - Math.max(a.opened, a.created); });
  }

  // Video starts with a choice: links sent to the car, websites (YouTube, filmai.in) in a full browser
  // here, Chrome beside the map, or a video app.
  var SITES = [{ id: 'youtube', name: 'YouTube', url: 'https://m.youtube.com/', mono: 'Y', color: '#FF6B6B' },
    { id: 'filmai', name: 'Filmai.in', url: 'https://filmai.in/', mono: 'F', color: '#7FE0F0' }];
  var videoOn = null, videoPending = null;
  function videoRect() { var r = bodyRect(); return [r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1]; }
  function videoStop() { if (Host) { Host.video(false, 0, 0, 0, 0, 1); Host.closeBeside(); } videoOn = null; }
  /** Play a sent link: YouTube in our browser (wheel keys go to it), anything else in Chrome beside the map. */
  function playLink(l) {
    videoOn = { name: l.title };
    renderPanel();
    setTimeout(function () {
      if (S.panel !== 'Video' || !Host) return;
      if (l.kind === 'yt') Host.videoOpen.apply(Host, [l.url].concat(videoRect()));
      else { Host.video(false, 0, 0, 0, 0, 1); Host.urlBeside.apply(Host, [l.url].concat(videoRect())); }
    }, 350);
  }
  PANELS.Video = {
    title: 'Video',
    enter: function () {
      videoSplit = { split: S.split, priW: S.priW };
      S.split = 4; S.priW = null; layout(true);
      videoOn = null; loading.videoapps = 0; load('videoapps'); loading.sent = 0; load('sent');
      if (videoPending) { var l = videoPending; videoPending = null; playLink(l); }
    },
    leave: function () {
      videoStop();
      if (Host) Host.videoDone(); // the radio comes back if the video paused it
      if (videoSplit) { S.split = videoSplit.split; S.priW = videoSplit.priW; videoSplit = null; layout(true); }
    },
    tools: function () { return videoOn ? '<button class="chip" data-pick="1" style="border-color:#2E8BFF">◀ My videos</button>' : ''; },
    onTool: function (e) { if (e.target.closest('[data-pick]')) { videoStop(); renderPanel(); } },
    render: function (body) {
      $('panelTitle').textContent = videoOn ? videoOn.name : 'Video';
      if (videoOn) { body.innerHTML = '<div class="vframe"></div>'; return; }
      var links = sentLinks(data.sent).slice(0, 30);
      PANELS.Video.links = links;
      var apps = (data.videoapps || []).filter(function (a) { return a.pkg !== 'com.google.android.youtube'; });
      var tile = function (attr, name, mono, color) {
        return '<div class="appt"><button class="open" ' + attr + ' aria-label="Open ' + esc(name) + '"><span class="mono96" style="width:56px;height:56px;border-radius:15px;font-size:28px;background:' + color + '">' + esc(mono) + '</span><span class="nm ell">' + esc(name) + '</span></button></div>';
      };
      body.innerHTML = '<div class="vg12">' +
        '<div class="appgrid">' + SITES.map(function (s) { return tile('data-site="' + s.id + '"', s.name, s.mono, s.color); }).join('') +
        tile('data-chrome="1"', 'Chrome', 'C', '#F2C46B') +
        apps.map(function (a) { return tile('data-app="' + esc(a.pkg) + '"', a.name, a.name.charAt(0), '#9CC8FF'); }).join('') + '</div>' +
        (links.length ? '<span style="font-size:20px;color:#8D9AAB">Sent to the car</span><div class="vg8">' + links.map(function (l, i) {
          return '<div class="row"><button class="main" data-link="' + i + '"><span class="t ell">' + (l.kind === 'yt' ? (l.yt === 'playlist' ? '▶▶ ' : '▶ ') : '🌐 ') + esc(l.title) + '</span><span class="i ell">' +
            esc((l.kind === 'yt' ? (l.yt === 'playlist' ? 'YouTube playlist' : 'YouTube video') : l.host + ' · opens in Chrome') + ' · ' + ago(l.created)) + '</span></button></div>';
        }).join('') + '</div>' : '<span style="font-size:20px;color:#8D9AAB">Share a YouTube video, playlist or any web page to the car and it shows here.</span>') + '</div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-site],[data-app],[data-chrome],[data-link]'); if (!b || !Host) return;
      if (b.hasAttribute('data-link')) { playLink(PANELS.Video.links[+b.getAttribute('data-link')]); return; }
      if (b.hasAttribute('data-chrome')) { videoOn = { name: 'Chrome' }; renderPanel(); Host.video(false, 0, 0, 0, 0, 1); Host.appBeside.apply(Host, ['com.android.chrome'].concat(videoRect())); return; }
      var site = b.getAttribute('data-site');
      if (site) {
        videoOn = SITES.filter(function (s) { return s.id === site; })[0];
        renderPanel();
        setTimeout(function () { if (S.panel === 'Video' && videoOn) Host.videoOpen.apply(Host, [videoOn.url].concat(videoRect())); }, 350);
      } else {
        videoOn = { name: b.querySelector('.nm').textContent }; renderPanel();
        Host.appBeside.apply(Host, [b.getAttribute('data-app')].concat(videoRect()));
      }
    }
  };

  // ---- What's here: for a curious kid ----
  // Wikipedia places around the car (with a photo and one plain sentence) plus the "cool stuff" in
  // Dock's offline index (factories, power plants, quarries, dams, castles… that often have no
  // article), on our own map so none of them gets hidden, with the list below. Live: follows the car
  // and refreshes as it moves. Pause freezes the list and the map so nothing slips away while browsing.
  var COOL = { works: 'A factory: things are made here.', power: 'A power plant: it makes electricity for homes and towns.',
    quarry: 'A quarry: stone and sand are dug out of the ground here.', dam: 'A dam: a big wall that holds back a lake of water.',
    bridge: 'A bridge: it carries the road or railway over a river or valley.', castle: 'A castle: people lived and defended themselves here long ago.',
    lighthouse: 'A lighthouse: its light shows ships the way at night.', viewpoint: 'A viewpoint: a place with a big view over the land.',
    airport: 'An airport: planes take off and land here.' };
  var wh = { paused: false, at: null, list: [], sel: -1, google: false, shownAt: 0 };
  function whBuild() {
    var wiki = data.whatshere || [], pois = (data.whpois || []).filter(function (p) { return COOL[p.layer]; });
    var items = wiki.map(function (p) { return { title: p.title, what: p.what, text: p.text, img: p.img, lat: p.lat, lng: p.lon, icon: '📖' }; });
    pois.forEach(function (p) {
      var dup = items.some(function (q) { return Math.abs(q.lat - p.lat) < 0.003 && Math.abs(q.lng - p.lng) < 0.004; });
      if (!dup) items.push({ title: p.title, what: p.label, text: COOL[p.layer] + (p.info ? ' ' + p.info : ''), img: '', lat: p.lat, lng: p.lng, icon: p.icon });
    });
    items.forEach(function (p) { p.m = dist(p.lat, p.lng); });
    items.sort(function (a, b) { return a.m - b.m; });
    wh.list = items.slice(0, 40);
  }
  function whLoad() {
    if (!H.pos) return;
    wh.at = [H.pos[0], H.pos[1]];
    loading.whatshere = 0; loading.whpois = 0; load('whatshere');
    if (Host && !loading.whpois) { loading.whpois = 1; Host.panelLoad('whpois'); }
  }
  function whMap() {
    var el = $('whMap'); if (!el || wh.google) return;
    var pts = wh.list.slice(0, 20), c = wh.paused && wh.at ? wh.at : (H.pos ? [H.pos[0], H.pos[1]] : null); if (!c) return;
    var la0 = c[0], la1 = c[0], lo0 = c[1], lo1 = c[1];
    pts.forEach(function (p) { la0 = Math.min(la0, p.lat); la1 = Math.max(la1, p.lat); lo0 = Math.min(lo0, p.lng); lo1 = Math.max(lo1, p.lng); });
    var z = 16;
    while (z > 8 && (lon2x(lo1, z) - lon2x(lo0, z) > el.clientWidth - 60 || lat2y(la0, z) - lat2y(la1, z) > el.clientHeight - 60)) z--;
    var m = drawTiles(el, z, (lon2x(lo0, z) + lon2x(lo1, z)) / 2, (lat2y(la0, z) + lat2y(la1, z)) / 2);
    var svg = '', top = '';
    pts.forEach(function (p, i) {
      var q = m.p(p.lat, p.lng), on = i === wh.sel;
      var pin = '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="' + (on ? 22 : 16) + '" fill="' + (on ? '#2E8BFF' : '#0B1017') + '" stroke="' + (on ? '#FFFFFF' : '#F2C46B') + '" stroke-width="3"></circle>' +
        '<text x="' + q[0].toFixed(1) + '" y="' + (q[1] + 7).toFixed(1) + '" font-size="20" font-weight="600" fill="#E6ECF3" text-anchor="middle">' + (i + 1) + '</text>';
      if (on) top = pin; else svg += pin; // the picked place is drawn last, on top of its neighbours
    });
    svg += top;
    if (H.pos) { var cc = m.p(H.pos[0], H.pos[1]); svg += '<circle cx="' + cc[0] + '" cy="' + cc[1] + '" r="20" fill="#2E8BFF" opacity="0.25"></circle><circle cx="' + cc[0] + '" cy="' + cc[1] + '" r="9" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="4"></circle>'; }
    m.svg.innerHTML = svg;
  }
  function whList() {
    var el = $('whList'); if (!el) return;
    var keep = el.scrollTop; // live refreshes must not throw you back to the top of the list
    if (data.whatshere === undefined && !wh.list.length) { el.innerHTML = wait('Looking around…'); return; }
    if (!wh.list.length) { el.innerHTML = wait('Nothing special found around here (or no signal yet).'); return; }
    el.innerHTML = '<div class="vg10">' + wh.list.map(function (p, i) {
      return '<div class="card ph' + (i === wh.sel ? ' sel' : '') + '" data-i="' + i + '" role="button" tabindex="0">' +
        (p.img ? '<img alt="" src="' + esc(p.img) + '">' : '<span class="noimg">' + p.icon + '</span>') +
        '<div class="tx"><span class="t ell">' + (i + 1) + '. ' + esc(p.title) + '</span><span class="d ell">' + esc([p.what, where(p.lat, p.lng)].filter(Boolean).join(' · ')) + '</span><span class="i">' + esc(p.text) + '</span></div>' +
        '<button class="chip" data-go="' + i + '" style="flex:none">Go</button></div>';
    }).join('') + '</div>';
    el.scrollTop = keep;
  }
  function whShowGoogle(p) {
    var el = $('whMap'); if (!el || !Host) return; var r = el.getBoundingClientRect();
    wh.google = true; Host.mapsBeside(p.title, p.lat, p.lng, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1);
    el.innerHTML = '<div class="empty">Google Maps…</div>'; el.removeAttribute('data-k');
  }
  PANELS["What's here"] = {
    title: "What's here",
    enter: function () { wh.sel = -1; wh.google = false; delete data.whatshere; delete data.whpois; wh.list = []; whLoad(); },
    leave: function () { if (Host) Host.closeBeside(); wh.google = false; },
    tools: function () {
      return '<button class="chip" data-pause="1" style="border-color:' + (wh.paused ? '#FF8A3D' : '#3DDC97') + '">' + (wh.paused ? '▶ Paused: tap for live' : '⏸ Live: pause') + '</button>' +
        '<button class="chip" data-gmap="1" aria-label="' + (wh.google ? 'Back to our map' : 'Show Google Maps here') + '" style="width:56px;padding:0;justify-content:center;border-color:#2E8BFF">' + (wh.google ? OSM_ICON : G_ICON) + '</button>';
    },
    onTool: function (e) {
      if (e.target.closest('[data-pause]')) { wh.paused = !wh.paused; if (!wh.paused) whLoad(); renderPanel(); return; }
      if (e.target.closest('[data-gmap]')) {
        if (wh.google) { wh.google = false; if (Host) Host.closeBeside(); renderPanel(); }
        else whShowGoogle(wh.list[wh.sel] || { title: 'Here', lat: H.pos[0], lng: H.pos[1] }), renderPanel();
      }
    },
    render: function (body) {
      if (!H.pos) { body.innerHTML = wait("Waiting for the car's position…"); return; }
      if (!$('whMap')) body.innerHTML = '<div style="display:flex;flex-direction:column;height:100%"><div id="whMap" class="osm" style="flex:0 0 45%;border-radius:16px"></div><div id="whList" class="scrolly" style="flex:1;min-height:0;margin-top:10px"></div></div>';
      if (!wh.paused) whBuild();
      whList(); whMap(); wh.shownAt = Date.now();
    },
    onClick: function (e) {
      var g = e.target.closest('[data-go]');
      if (g && Host) { var p = wh.list[+g.getAttribute('data-go')]; Host.navigate(p.title, '', p.lat, p.lng); closePanel(); return; }
      var b = e.target.closest('[data-i]'); if (!b) return;
      wh.sel = +b.getAttribute('data-i');
      // Picking a place means exploring it: hold the list so it doesn't move away.
      if (!wh.paused) { wh.paused = true; $('panelTools').innerHTML = PANELS["What's here"].tools(); }
      if (wh.google) whShowGoogle(wh.list[wh.sel]); else { $('whMap').removeAttribute('data-k'); whMap(); }
      whList();
    },
    /** Live: new places when the car has moved ~700 m, distances and the map every few seconds. */
    tick: function () {
      if (!H.pos) return;
      if (!wh.paused && (!wh.at || dist(wh.at[0], wh.at[1]) > 700)) whLoad();
      if (!wh.paused && Date.now() - wh.shownAt > 5000) renderPanel();
    }
  };

  // ---- Settings: all of Car home's settings, opened from Apps (SPEC §2) ----
  PANELS.Settings = {
    title: 'Car home settings',
    render: function (body) {
      var r = H.radio || {}, lib = r.lib || {}, z = H.zone || {};
      var row = function (t, i, btns) { return '<div class="row"><div class="main" style="flex:1;min-width:0;display:flex;flex-direction:column;justify-content:center;padding:8px 0 8px 16px"><span class="t ell">' + t + '</span><span class="i ell">' + esc(i) + '</span></div>' + btns + '</div>'; };
      body.innerHTML = '<div class="vg8">' +
        row('Primary zone', (z.name || '') + ': ' + (z.method || ''), '<button class="chip" data-s="reembed">Try again</button>') +
        row('Radio recording', r.rec ? 'On: songs heard 3+ min are kept for dead zones' : 'Off', '<button class="chip" data-s="rec">' + (r.rec ? 'Turn off' : 'Turn on') + '</button>') +
        row('Radio storage', (lib.count || 0) + ' songs, ' + (lib.mb || 0) + ' MB of ' + Math.round((lib.capMb || 4096) / 1024 * 10) / 10 + ' GB · oldest removed first', '<button class="chip" data-s="cap-">−1 GB</button><button class="chip" data-s="cap+">+1 GB</button>') +
        row('Background recording', r.bg || '', '') +
        row('Keyboard', H.kb && H.kb.ours ? 'Car home keyboard in use: side panel, iDrive controllable' : 'In use now: ' + ((H.kb && H.kb.current) || '?'),
          H.kb && H.kb.ours ? (H.kb.canGoBack ? '<button class="chip" data-s="kbPrev">Previous keyboard</button>' : '') : '<button class="chip" data-s="kbOurs">Use Car home keyboard</button>') +
        row('Steering wheel keys seen', (r.keys || []).slice(-4).join(', ') || 'Press next/previous on the wheel while the radio plays', '') +
        row('Old Dock', 'The previous Dock screen (still runs the floating button, doctors, places)', '<button class="chip" data-s="dock">Open</button>') +
        row('Version', 'Car home ' + (H.version || '') + (H.dock && H.dock.reachable ? ' · Dock connected' : ' · Dock not reachable'), '') +
        '<div class="vg8" style="padding:8px 4px"><span class="i" style="font-size:18px;color:#8D9AAB">Log</span>' + (H.log || []).slice(-8).map(function (l) { return '<span style="font-size:18px;color:#8D9AAB" class="ell">' + esc(l) + '</span>'; }).join('') + '</div></div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-s]'); if (!b || !Host) return; var s = b.getAttribute('data-s'), r = H.radio || {};
      if (s === 'rec') Host.radio('rec', r.rec ? 'off' : 'on');
      if (s === 'cap-' || s === 'cap+') Host.radio('cap', String(Math.max(256, ((r.lib && r.lib.capMb) || 4096) + (s === 'cap+' ? 1024 : -1024))));
      if (s === 'dock') Host.openDock();
      if (s === 'kbOurs') Host.keyboard('ours');
      if (s === 'kbPrev') Host.keyboard('previous');
      if (s === 'reembed') { lastZone = ''; sendZone(); }
      setTimeout(renderPanel, 400);
    }
  };

  return {
    sentLinks: sentLinks,
    /** The zones changed size: Bookmarks may get or lose its map. */
    resize: function () { if (S.panel === 'Bookmarks' && !PV.p) { BV.v = null; renderPanel(); } },
    /** Back key: a held place's map goes first. */
    closePlace: function () { if (!PV.p) return false; pvClose(); return true; },
    /** From the radio's Videos list: open Video and play it there. */
    playSent: function (l) { if (S.panel === 'Video') playLink(l); else { videoPending = l; openPanel('Video'); } },
    onPacks: function (p) {
      var was = packs && (packs.busy || packs.progressCc);
      packs = p;
      if (S.panel !== 'Explore') return;
      if (was && p && !p.busy && !p.progressCc) { loading.explore = 0; delete data.explore; load('explore'); } // done: look again
      renderPanel();
    },
    onData: function (name, json) {
      loading[name] = 0;
      try { data[name] = JSON.parse(json); } catch (e) { data[name] = null; }
      if (S.panel) renderPanel();
    },
    onHost: function () {
      if (S.panel === 'Bookmarks' && $('bmMap') && BV.key !== bmPosKey()) bmDraw();
      if (S.panel === 'Settings' && Date.now() % 3000 < 1000) renderPanel();
      if (S.panel === 'Explore' && data.explore && !data.explore.length) askPacks();
      if (S.panel === "What's here") PANELS["What's here"].tick();
    }
  };
})();
