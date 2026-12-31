/* Phase 4 panels over the widget pages: Bookmarks, Explore, Video, What's here, Settings (SPEC §2).
   Same layout as Apps: the menu strip and the map stay; big rows, nearest first, no typing. */
'use strict';
var Panels = (function () {
  var data = {}, loading = {}, sel = null, packs = null, packsAsked = 0;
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
  // Read again every few seconds while it's open; Refresh, or pulling the list down, asks MapPal at once.
  var bmAll = false, bmQ = '', bmAt = 0, bmAsk = 0, bmLast = '';
  function bmRefresh() { bmAsk = Date.now(); bmTool(); if (Host) { Host.dockDo('sync'); setTimeout(bmPoll, 1500); setTimeout(bmPoll, 4000); } setTimeout(bmTool, 4500); }
  function bmPoll() { if (S.panel !== 'Bookmarks') return; bmAt = Date.now(); loading.bookmarks = 0; load('bookmarks'); }
  function bmTool() { var b = $('bmRe'); if (b) b.textContent = Date.now() - bmAsk < 4000 ? 'Checking…' : '↻ Refresh'; }
  function bmPull(el) {
    var y0 = null, d = 0; if (el.getAttribute('data-pull')) return; el.setAttribute('data-pull', 1);
    el.addEventListener('touchstart', function (e) { y0 = S.panel === 'Bookmarks' && el.scrollTop <= 0 ? e.touches[0].clientY : null; d = 0; }, { passive: true });
    el.addEventListener('touchmove', function (e) { if (y0 != null) d = (e.touches[0].clientY - y0) / scale; }, { passive: true });
    el.addEventListener('touchend', function () { if (y0 != null && d > 110 && el.scrollTop <= 0 && !PV.p) bmRefresh(); y0 = null; });
  }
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
    enter: function () { bmAll = false; bmQ = ''; BV.v = null; BV.sel = ''; loading.bookmarks = 0; delete data.bookmarks; bmLast = ''; bmAt = Date.now(); load('bookmarks'); if (Host) Host.dockDo('sync'); },
    leave: function () { pvClose(); bmG = null; gHide(); },
    tools: function () { return bmG ? '<button class="chip" data-gback="1">◀ Back</button>' : bmAll ? '<button class="chip" data-less="1">◀ Short list</button>' : '<button class="chip" id="bmRe" data-re="1">↻ Refresh</button>'; },
    onTool: function (e) { if (e.target.closest('[data-re]')) { bmRefresh(); return; } if (e.target.closest('[data-gback]')) { bmG = null; gHide(); $('panelBody').innerHTML = ''; renderPanel(); return; } if (e.target.closest('[data-less]')) { bmAll = false; bmQ = ''; BV.v = null; renderPanel(); bmScroller().scrollTop = 0; } },
    render: function (body) {
      var d = data.bookmarks;
      if (PV.p) return; // a place's map is open: the rows under the finger stay
      if (bmG) { body.innerHTML = '<div class="empty">Google Maps…</div>'; gShow(mapsUrl(bmG), body); return; }
      if (d === undefined) { body.innerHTML = wait('Loading places sent to the car…'); return; }
      if (d === null) { body.innerHTML = wait("Car home's background part isn't answering, so the places can't be read."); return; }
      if (bmAll) {
        body.innerHTML = bmWrap('<input id="bmQ" class="bmq" type="text" placeholder="Search name or town" autocomplete="off" aria-label="Search places"><div id="bmRows" class="vg10"></div>');
        $('bmQ').value = bmQ;
        $('bmQ').addEventListener('input', function () { bmQ = this.value; BV.v = null; bmFill(); });
        bmMapStart(); bmFill(); return;
      }
      // The campsite(s) on top in their own block, then everything else newest first (owner, 2026-12-29).
      var l = bmList(), k = 0; while (k < l.length && l[k].camp) k++;
      var camps = l.slice(0, k), rest = l.slice(k);
      body.innerHTML = bmWrap((camps.length ? '<div class="bmcamp"><span class="bmhd">⛺ Campsite <small>· hold Bookmarks in the menu to go</small></span>' + bmRows(camps) + '</div>' : '') +
        (rest.length ? '<span class="bmhd">Newest first</span>' + bmRows(rest) : camps.length ? '' : wait('Nothing near or new. Share a place from the phone to MapPal.')) +
        '<button class="chip bmmore" data-more="1">More</button>');
      bmMapStart(); bmPull(bmScroller());
    },
    onClick: function (e) {
      if (PV.swallow) { PV.swallow = false; return; }
      if (e.target.closest('[data-more]')) { bmAll = true; BV.v = null; renderPanel(); bmScroller().scrollTop = 0; return; }
      if (e.target.closest('[data-fit]')) { BV.v = null; bmDraw(); return; }
      var b = e.target.closest('[data-bm]'); if (b) bmGo(bmById(b.getAttribute('data-bm')));
    }
  };
  var bmG = null; // the place shown in Google Maps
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
    if (c) s += carMark(c[0], c[1], H.pos[2]);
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
        else if (a === 'g') { pvClose(); bmG = q; renderPanel(); }
        else if (a === 'camp') { q.camp = !q.camp; if (Host && Host.placeCamp) Host.placeCamp(q.id, q.camp); PV.dirty = true; pvButtons(); }
      });
    }
    if (!PV.p) {
      var w = curW();
      el.style.left = LEFT + 'px'; el.style.top = '16px'; el.style.width = w + 'px'; el.style.height = '688px'; el.style.display = 'block';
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
    mapCover();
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

  // Google Maps' website: one browser kept loaded behind the page, only its place changes (owner, 2026-12-22).
  function mapsUrl(p) {
    if (/^https:\/\/www\.google\.com\/maps\//.test(p.gmaps || '')) return p.gmaps;
    return 'https://www.google.com/maps/search/' + encodeURIComponent(p.title + (p.addr ? ', ' + p.addr : '')) + '/@' + p.lat.toFixed(6) + ',' + p.lng.toFixed(6) + ',17z';
  }
  var gOn = false;
  function gShow(url, el) { if (!Host || !Host.gmap) return; var r = el.getBoundingClientRect(); gOn = true; Host.gmap(url, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1); }
  function gHide() { if (gOn && Host) Host.gmap('', 0, 0, 0, 0, 1); gOn = false; }

  // Icons that swap a map for Google Maps and back (What's here). Explore itself is explore.js.
  var G_ICON = '<span style="font-family:Barlow Condensed,sans-serif;font-size:30px;font-weight:600;color:#4285F4">G</span>';
  var OSM_ICON = '<svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#3DDC97" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6l6-3 6 3 6-3v15l-6 3-6-3-6 3z M9 3v15 M15 6v15"></path></svg>';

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

  // ---- Video: the real YouTube website over the widget pages. The split stays as it is: a new size makes Waze draw itself anew (owner, 2026-12-22) ----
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

  // Video starts with a choice: links sent to the car, YouTube in a full browser, films (FI)
  // here, Chrome beside the map, or a video app.
  var SITES = [{ id: 'youtube', name: 'YouTube', url: 'https://m.youtube.com/', mono: 'Y', color: '#FF6B6B' },
    { id: 'filmai', name: 'FI', url: '', mono: 'F', color: '#7FE0F0' },
    { id: 'cast', name: 'iPhone / Mac', url: '', mono: '▣', color: '#B9E3A8' }]; // their screen here, over AirPlay (cast/)
  // Films of filmai.in: our own player inside Car home (fi/ in the Kotlin code), not the website. It also takes
  // filmai.in pages, the add-on's address and this car's Kino link when they are sent to the car.
  function fiLink(l) { return /(^|\.)filmai\.in$/.test(l.host || '') || /\/kino\?(.*&)?t=/.test(l.url || ''); }
  var videoOn = null, videoPending = null;
  // What the YouTube player shows (from VideoWeb.kt): {id, title, player, browse}; mark: "" | "busy" | "fail".
  var YT = {}, mark = '';
  function ytSaved(id) { return (data.sent || []).some(function (p) { return ((p.url || '') + ' ' + (p.resolved || '')).indexOf(id) >= 0; }); }
  // A playing video or film has the whole secondary area, status bar included; its own ☰ menu has what the header had (owner, 2026-12-29).
  var film = false, vFull = false, barBack = false; // barBack: the owner asked for the top bar back for this video
  function videoFull() {
    var on = S.panel === 'Video' && !!videoOn && (film || YT.player === true) && !barBack; if (on === vFull) return;
    vFull = on; Panels.resize(); videoInfo();
  }
  function videoInfo() { if (Host && Host.videoInfo && YT.player) Host.videoInfo(JSON.stringify({ saved: !!YT.id && ytSaved(YT.id), busy: mark === 'busy', browse: !!YT.browse, full: vFull, net: netNow(), kw: kwNow.kw, load: kwNow.load, list: YT.browse ? 'My videos' : 'List' })); }
  function videoRect() { var r = vFull ? $('second').getBoundingClientRect() : bodyRect(); return [r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1]; }
  function netNow() { var b = $('wifiBtn'), m = b && /st-(\w+)/.exec(b.className); return m ? m[1] : 'unknown'; }
  var kwNow = {};
  /** Every second while full screen: the car's power for the strip (none with the engine off, or while the badge over Waze shows it). */
  function kwRead() { var j = null; try { j = JSON.parse(Host.carNow()); } catch (e) {} kwNow = j && j.live && !(Host.kwShown && Host.kwShown()) ? { kw: j.kw || 0, load: Math.min(100, (j.kw || 0) / 1.4) } : {}; }
  setInterval(function () { if (vFull && YT.player && Host && Host.carNow) { kwRead(); videoInfo(); } }, 1000);
  function videoStop() { YT = {}; film = vFull = barBack = false; mark = ''; if (Host) { Host.video(false, 0, 0, 0, 0, 1); Host.closeBeside(); } videoOn = null; }
  /** Where this video or playlist stopped: {v, t, d}, or null. */
  function stopped(l) {
    if (l.kind !== 'yt') return null;
    var u = new URL(l.url), all; try { all = JSON.parse(Host.videoPos()); } catch (e) { return null; }
    return all[u.searchParams.get('list') || u.searchParams.get('v')] || null;
  }
  function hms(s) { var h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60; return (h ? h + ':' + two(m) : m) + ':' + two(Math.floor(s % 60)); }
  /** from: "start", or where it stopped (as a plain tap does). Never stopped before: as the link says. */
  function ytFrom(l, from) {
    var u = new URL(l.url), p = stopped(l), q = u.searchParams;
    if (from === 'start') { q.delete('t'); return u.href; }
    if (p) { u.pathname = '/watch'; q.set('v', p.v); q.set('t', String(Math.max(0, p.t - 3))); }
    return u.href;
  }
  /** Play a sent link: YouTube in our browser (wheel keys go to it), anything else in Chrome beside the map. */
  function playLink(l, from) {
    videoOn = { name: fiLink(l) ? 'FI' : l.title, id: fiLink(l) ? 'filmai' : '' };
    renderPanel();
    setTimeout(function () {
      if (S.panel !== 'Video' || !Host) return;
      if (l.kind === 'yt') Host.videoOpen.apply(Host, [ytFrom(l, from)].concat(videoRect()));
      else if (fiLink(l)) { Host.films.apply(Host, [l.url].concat(videoRect())); }
      else { Host.video(false, 0, 0, 0, 0, 1); Host.urlBeside.apply(Host, [l.url].concat(videoRect())); }
    }, 350);
  }
  // Ready-made searches. YouTube's own "over 20 minutes" for podcasts; the exact lengths are ytfilter.js's.
  var FINDS = { music: [['Rock', 'rock hits official video'], ['90s rock', '90s rock hits official video'], ['80s', '80s hits official video'], ['New', 'new songs this month official video'], ['Lietuviška', 'lietuviška muzika oficialus klipas'],
    ['Electronic', 'electronic music official video'], ['Chill', 'chill songs official video'], ['Road trip', 'road trip songs official video'], ['Acoustic', 'acoustic live session song']],
    talk: [['AI', 'artificial intelligence podcast'], ['Technology', 'technology podcast interview'], ['Science', 'science podcast scientist interview'], ['Space', 'space physics podcast'], ['Building things', 'maker engineering project stuff made here'],
      ['Engineering', 'how it works engineering explained documentary'], ['History', 'history podcast'], ['Ideas', 'long podcast conversation philosopher scientist'], ['Startups', 'startup founder podcast']] };
  var TOPICS = { ai: 'AI', tech: 'Technology', science: 'Science', space: 'Space', math: 'Maths', engineering: 'Engineering', build: 'Building', history: 'History', mind: 'Ideas', business: 'Business' };
  var vtab = 'links', topic = 1, chans = null, chanMax = 40; // chans.pick: [handle, name, topic, quality 1-3, recommendations, since, Hacker News videos]
  function vtabs() {
    return '<div class="cklist">' + [['links', 'My videos'], ['music', '♪ Music'], ['talk', '🎙 Podcasts'], ['chan', 'Channels']].map(function (t) { return '<button class="chip' + (vtab === t[0] ? ' sel' : '') + '" data-vtab="' + t[0] + '">' + t[1] + '</button>'; }).join('') + '</div>';
  }
  function finds() {
    var say = function (t) { return '<span style="font-size:20px;color:#8D9AAB">' + t + '</span>'; };
    if (vtab !== 'chan') return '<div class="cklist">' + FINDS[vtab].map(function (f, i) { return '<button class="chip" data-find="' + i + '">' + esc(f[0]) + '</button>'; }).join('') + '</div>' +
      say(vtab === 'music' ? 'Only songs of 2:30 to 6 minutes. Search for anything else on the page that opens; the filter stays on.' : 'Only 20 minutes and longer, from channels that are well known or big and old enough. The filter stays on when you search.');
    if (!chans) { try { chans = JSON.parse(Host.channels()); } catch (e) { chans = {}; } }
    var T = chans.topics || [], list = [];
    (chans.pick || []).forEach(function (c, i) { if (c[2] === topic) list.push(i); }); // best recommended first
    return '<div class="cklist">' + T.map(function (t, i) { return '<button class="chip' + (i === topic ? ' sel' : '') + '" data-topic="' + i + '">' + (TOPICS[t] || t) + '</button>'; }).join('') + '</div><div class="vg8">' +
      list.slice(0, chanMax).map(function (i) { var c = chans.pick[i]; return '<div class="row"><button class="main" data-chan="' + i + '"><span class="t ell">' + (c[3] === 3 ? '★ ' : '') + esc(c[1]) + '</span><span class="i ell">' +
        esc([c[6] ? c[6] + (c[6] > 1 ? ' videos' : ' video') + ' on Hacker News' : '', c[4] > 1 ? 'in ' + c[4] + ' sources' : '', c[5] ? 'since ' + c[5] : ''].filter(Boolean).join(' · ') || '@' + c[0]) + '</span></button></div>'; }).join('') +
      (list.length > chanMax ? '<button class="chip" data-chanmore="1">Show more (' + (list.length - chanMax) + ')</button>' : '') + '</div>';
  }
  function ytOpen(url, pick) {
    videoOn = SITES[0]; Host.videoPick(pick); renderPanel();
    setTimeout(function () { if (S.panel === 'Video' && videoOn) Host.videoOpen.apply(Host, [url].concat(videoRect())); }, 350);
  }
  /** One line always: a taller header would push the video's place down. The player shows the full name itself. */
  function videoTitle() { var t = $('panelTitle'); t.classList.add('ell'); t.textContent = videoOn ? YT.title || videoOn.name : 'Video'; }
  /** Only the header: drawing the panel again would take the video's place away for a moment. */
  function ytHead() {
    if (S.panel !== 'Video' || !videoOn) return;
    videoTitle(); $('panelTools').innerHTML = PANELS.Video.tools(); fixGaps($('panelTools')); videoInfo();
  }
  PANELS.Video = {
    title: 'Video',
    enter: function () {
      videoOn = null; loading.videoapps = 0; load('videoapps'); loading.sent = 0; load('sent');
      if (videoPending) { var l = videoPending; videoPending = null; playLink(l); }
    },
    leave: function () {
      videoStop();
      if (Host) Host.videoDone(); // the radio comes back if the video paused it
    },
    tools: function () {
      if (!videoOn) return '';
      var on = YT.id && ytSaved(YT.id);
      return (YT.id ? '<button class="chip' + (on ? ' sel' : '') + '" data-mark="1" aria-label="' + (on ? 'Remove the bookmark' : 'Bookmark this video') + '">' + (mark === 'busy' ? '…' : mark === 'fail' ? 'Not saved' : on ? '★ Saved' : '☆ Save') + '</button>' : '') +
        (YT.browse ? '<button class="chip" data-ytback="1">◀ YouTube</button>' : '') +
        (YT.player === false && YT.back ? '<button class="chip" data-ytback="1">◀ Back</button>' : '') +
        (YT.player === false && !YT.id ? '<button class="chip' + (YT.pick ? ' sel' : '') + '" data-ytpick="1" aria-label="What the lists show">' + ({ music: '♪ Music', talk: '🎙 Talk' }[YT.pick] || 'All') + '</button>' : '') +
        (YT.player === false && !YT.id && !YT.pick ? '<button class="chip" data-ytclean="1">' + (YT.clean ? 'Full site' : 'Tidy') + '</button>' : '') +
        '<button class="chip" data-pick="1" style="border-color:#2E8BFF">' + (YT.player === undefined ? '◀ My videos' : '◀ List') + '</button>';
    },
    onTool: function (e) {
      if (e.target.closest('[data-pick]')) { videoStop(); loading.sent = 0; load('sent'); renderPanel(); }
      else if (e.target.closest('[data-ytback]')) Host.videoBack();
      else if (e.target.closest('[data-ytpick]')) Host.videoPick({ '': 'music', music: 'talk', talk: '' }[YT.pick || '']);
      else if (e.target.closest('[data-ytclean]')) Host.videoClean(!YT.clean);
      else if (e.target.closest('[data-mark]') && YT.id && mark !== 'busy') { mark = 'busy'; Host.videoMark(YT.id, !ytSaved(YT.id)); ytHead(); }
    },
    render: function (body) {
      videoTitle();
      if (videoOn) { body.innerHTML = '<div class="vframe"></div>'; videoInfo(); return; }
      var links = sentLinks(data.sent).slice(0, 30);
      PANELS.Video.links = links;
      var apps = (data.videoapps || []).filter(function (a) { return a.pkg !== 'com.google.android.youtube'; });
      var tile = function (attr, name, mono, color) {
        return '<div class="appt"><button class="open" ' + attr + ' aria-label="Open ' + esc(name) + '"><span class="mono96" style="width:56px;height:56px;border-radius:15px;font-size:28px;background:' + color + '">' + esc(mono) + '</span><span class="nm ell">' + esc(name) + '</span></button></div>';
      };
      if (vtab !== 'links') { body.innerHTML = '<div class="vg12">' + vtabs() + finds() + '</div>'; return; }
      body.innerHTML = '<div class="vg12">' + vtabs() +
        '<div class="appgrid">' + SITES.map(function (s) { return tile('data-site="' + s.id + '"', s.name, s.mono, s.color); }).join('') +
        tile('data-chrome="1"', 'Chrome', 'C', '#F2C46B') +
        apps.map(function (a) { return tile('data-app="' + esc(a.pkg) + '"', a.name, a.name.charAt(0), '#9CC8FF'); }).join('') + '</div>' +
        (links.length ? '<span style="font-size:20px;color:#8D9AAB">Bookmarked and sent to the car</span><div class="vg8">' + links.map(function (l, i) {
          var p = stopped(l);
          return '<div class="row' + (p ? ' vrow' : '') + '"><button class="main" data-link="' + i + '"><span class="t ell">' + (l.kind === 'yt' ? (l.yt === 'playlist' ? '▶▶ ' : '▶ ') : '🌐 ') + esc(l.title) + '</span><span class="i ell">' +
            esc((l.kind === 'yt' ? (l.yt === 'playlist' ? 'YouTube playlist' : 'YouTube video') : l.host + (fiLink(l) ? ' · opens in FI' : ' · opens in Chrome')) + ' · ' + (p ? 'stopped at ' + hms(p.t) + ' of ' + hms(p.d) : ago(l.created))) + '</span></button>' +
            (p ? '<span class="vbar"><i style="width:' + Math.round(p.t / p.d * 100) + '%"></i></span><span class="vbtns"><button class="chip go" data-link="' + i + '" data-from="resume">▶ Resume ' + hms(p.t) + '</button><button class="chip" data-link="' + i + '" data-from="start">↺ From the start</button></span>' : '') + '</div>';
        }).join('') + '</div>' : '<span style="font-size:20px;color:#8D9AAB">Share a YouTube video, playlist or any web page to the car and it shows here.</span>') + '</div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-site],[data-app],[data-chrome],[data-link],[data-vtab],[data-find],[data-topic],[data-chan],[data-chanmore]'); if (!b || !Host) return;
      var at = function (k) { return b.getAttribute('data-' + k); };
      if (at('vtab')) { vtab = at('vtab'); renderPanel(); return; }
      if (at('chanmore')) { chanMax += 100; renderPanel(); return; }
      if (at('topic')) { chanMax = 40; topic = +at('topic'); renderPanel(); return; }
      if (at('find')) { ytOpen('https://m.youtube.com/results?search_query=' + encodeURIComponent(FINDS[vtab][+at('find')][1]) + (vtab === 'talk' ? '&sp=EgIYAg%253D%253D' : ''), vtab); return; }
      if (at('chan')) { ytOpen('https://m.youtube.com/@' + encodeURIComponent(chans.pick[+at('chan')][0]) + '/videos', ''); return; }
      if (at('site') === 'youtube') { ytOpen('https://m.youtube.com/', ''); return; }
      if (b.hasAttribute('data-link')) { playLink(PANELS.Video.links[+b.getAttribute('data-link')], at('from')); return; }
      if (b.hasAttribute('data-chrome')) { videoOn = { name: 'Chrome', pkg: 'com.android.chrome' }; renderPanel(); Host.video(false, 0, 0, 0, 0, 1); Host.appBeside.apply(Host, ['com.android.chrome'].concat(videoRect())); return; }
      var site = b.getAttribute('data-site');
      if (site) {
        videoOn = SITES.filter(function (s) { return s.id === site; })[0];
        renderPanel();
        setTimeout(function () { if (S.panel !== 'Video' || !videoOn) return; if (site === 'filmai') Host.films.apply(Host, [''].concat(videoRect())); else if (site === 'cast') Host.cast.apply(Host, videoRect()); else Host.videoOpen.apply(Host, [videoOn.url].concat(videoRect())); }, 350);
      } else {
        videoOn = { name: b.querySelector('.nm').textContent, pkg: b.getAttribute('data-app') }; renderPanel();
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
  var WH_KM = 1; // what is seen driving by is close (owner, 2026-12-22); pinch out for more
  // all: everything known around, list: what lies on the map shown. V: the owner's own view, null = WH_KM around the car.
  var wh = { paused: false, at: null, all: [], list: [], sel: '', google: false, shownAt: 0, V: null };
  function whKey(p) { return p.title + p.lat; }
  function whPick() { return wh.list.filter(function (p) { return whKey(p) === wh.sel; })[0]; }
  function whBuild() {
    var wiki = data.whatshere || [], pois = (data.whpois || []).filter(function (p) { return COOL[p.layer]; });
    var items = wiki.map(function (p) { return { title: p.title, what: p.what, text: p.text, img: p.img, lat: p.lat, lng: p.lon, icon: '📖' }; });
    pois.forEach(function (p) {
      var dup = items.some(function (q) { return Math.abs(q.lat - p.lat) < 0.003 && Math.abs(q.lng - p.lng) < 0.004; });
      if (!dup) items.push({ title: p.title, what: p.label, text: COOL[p.layer] + (p.info ? ' ' + p.info : ''), img: '', lat: p.lat, lng: p.lng, icon: p.icon });
    });
    items.forEach(function (p) { p.m = dist(p.lat, p.lng); });
    items.sort(function (a, b) { return a.m - b.m; });
    wh.all = items;
  }
  function whLoad() {
    if (!H.pos) return;
    wh.at = [H.pos[0], H.pos[1]];
    loading.whatshere = 0; loading.whpois = 0; load('whatshere');
    if (Host && !loading.whpois) { loading.whpois = 1; Host.panelLoad('whpois'); }
  }
  /** The view shown now: the owner's, or WH_KM to each side of the car. */
  function whView(el) {
    if (wh.V) return wh.V;
    var c = wh.paused && wh.at ? wh.at : H.pos; if (!c) return null;
    var z = Math.log(156543.03 * Math.cos(c[0] * Math.PI / 180) * Math.min(el.clientWidth, el.clientHeight) / (WH_KM * 2000)) / Math.LN2;
    return { z: z, cx: lon2x(c[1], z), cy: lat2y(c[0], z) };
  }
  function whInView() {
    var el = $('whMap'), v = el && el.clientWidth && whView(el); if (!v) return;
    wh.list = wh.all.filter(function (p) { return Math.abs(lon2x(p.lng, v.z) - v.cx) < el.clientWidth / 2 - 8 && Math.abs(lat2y(p.lat, v.z) - v.cy) < el.clientHeight / 2 - 8; }).slice(0, 40);
  }
  /** Nothing on this map: out to the nearest one. */
  function whNearest() { var p = wh.all[0], el = $('whMap'); if (!p || !el) return; wh.V = Panels.fitView([[p.lat, p.lng], [H.pos[0], H.pos[1]]], el.clientWidth, el.clientHeight, 50, 50, 50, 16); whShow(); }
  function whShow() { whInView(); whList(); whMap(); var b = $('whFit'); if (b) b.style.display = wh.V ? 'flex' : 'none'; }
  function whMap() {
    var el = $('whMap'); if (!el || wh.google) return;
    var pts = wh.list.slice(0, 30), v = whView(el); if (!v) return;
    var m = drawTiles(el, v.z, v.cx, v.cy);
    var svg = '', top = '';
    pts.forEach(function (p, i) {
      var q = m.p(p.lat, p.lng), on = whKey(p) === wh.sel;
      var pin = '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="' + (on ? 22 : 16) + '" fill="' + (on ? '#2E8BFF' : '#0B1017') + '" stroke="' + (on ? '#FFFFFF' : '#F2C46B') + '" stroke-width="3"></circle>' +
        '<text x="' + q[0].toFixed(1) + '" y="' + (q[1] + 7).toFixed(1) + '" font-size="20" font-weight="600" fill="#E6ECF3" text-anchor="middle">' + (i + 1) + '</text>';
      if (on) top = pin; else svg += pin; // the picked place is drawn last, on top of its neighbours
    });
    svg += top;
    if (H.pos) { var cc = m.p(H.pos[0], H.pos[1]); svg += carMark(cc[0], cc[1], H.pos[2]); }
    m.svg.innerHTML = svg;
  }
  function whList() {
    var el = $('whList'); if (!el) return;
    var keep = el.scrollTop; // live refreshes must not throw you back to the top of the list
    if (data.whatshere === undefined && !wh.all.length) { el.innerHTML = wait('Looking around…'); return; }
    if (!wh.list.length) {
      var n = wh.all[0];
      el.innerHTML = n ? wait('Nothing special ' + (wh.V ? 'on this map' : 'within ' + WH_KM + ' km') + '. The nearest: ' + n.title + ', ' + where(n.lat, n.lng) + '.') + '<button class="chip bmmore" data-near="1">Show it</button>' : wait('Nothing special found around here (or no signal yet).');
      return;
    }
    el.innerHTML = '<div class="vg10">' + wh.list.map(function (p, i) {
      return '<div class="card ph' + (whKey(p) === wh.sel ? ' sel' : '') + '" data-i="' + i + '" role="button" tabindex="0">' +
        (p.img ? '<img alt="" src="' + esc(p.img) + '">' : '<span class="noimg">' + p.icon + '</span>') +
        '<div class="tx"><span class="t ell">' + (i + 1) + '. ' + esc(p.title) + '</span><span class="d ell">' + esc([p.what, where(p.lat, p.lng)].filter(Boolean).join(' · ')) + '</span><span class="i">' + esc(p.text) + '</span></div>' +
        '<button class="chip" data-go="' + i + '" style="flex:none">Go</button></div>';
    }).join('') + '</div>';
    el.scrollTop = keep;
  }
  function whShowGoogle(p) {
    var el = $('whMap'); if (!el || !Host) return;
    wh.google = true; gShow(mapsUrl(p), el);
    el.innerHTML = '<div class="empty">Google Maps…</div>'; el.removeAttribute('data-k');
  }
  function whChoose(p) {
    wh.sel = whKey(p);
    // Picking a place means exploring it: hold the list so it doesn't move away.
    if (!wh.paused) { wh.paused = true; $('panelTools').innerHTML = PANELS["What's here"].tools(); }
    if (wh.google) whShowGoogle(p); else whMap();
    whList(); var c = document.querySelector('#whList .sel'); if (c) c.scrollIntoView({ block: 'nearest' });
  }
  PANELS["What's here"] = {
    title: "What's here",
    enter: function () { wh.sel = ''; wh.V = null; wh.google = false; delete data.whatshere; delete data.whpois; wh.all = []; wh.list = []; whLoad(); },
    leave: function () { gHide(); wh.google = false; },
    tools: function () {
      return '<button class="chip" data-pause="1" style="border-color:' + (wh.paused ? '#FF8A3D' : '#3DDC97') + '">' + (wh.paused ? '▶ Paused: tap for live' : '⏸ Live: pause') + '</button>' +
        '<button class="chip" data-gmap="1" aria-label="' + (wh.google ? 'Back to our map' : 'Show Google Maps here') + '" style="width:56px;padding:0;justify-content:center;border-color:#2E8BFF">' + (wh.google ? OSM_ICON : G_ICON) + '</button>';
    },
    onTool: function (e) {
      if (e.target.closest('[data-pause]')) { wh.paused = !wh.paused; if (!wh.paused) whLoad(); renderPanel(); return; }
      if (e.target.closest('[data-gmap]')) {
        if (wh.google) { wh.google = false; gHide(); $('whMap').innerHTML = ''; renderPanel(); }
        else whShowGoogle(whPick() || { title: 'Here', lat: H.pos[0], lng: H.pos[1], gmaps: 'https://www.google.com/maps/@' + H.pos[0].toFixed(6) + ',' + H.pos[1].toFixed(6) + ',16z' }), renderPanel();
      }
    },
    render: function (body) {
      if (!H.pos) { body.innerHTML = wait("Waiting for the car's position…"); return; }
      if (!$('whMap')) {
        body.innerHTML = '<div style="display:flex;flex-direction:column;height:100%"><div style="position:relative;flex:0 0 52%"><div id="whMap" class="osm" style="height:100%;border-radius:16px"></div><button id="whFit" class="chip mapctr" data-whfit="1" style="display:none">' + WH_KM + ' km around</button></div><div id="whList" class="scrolly" style="flex:1;min-height:0;margin-top:10px"></div></div>';
        mapGestures($('whMap'), function () { return wh.google ? null : whView($('whMap')); }, function (v) { wh.V = v; whShow(); }, 5, 18, { free: true, tap: function (x, y) {
          var v = whView($('whMap')), el = $('whMap'), best = null, bd = 44; if (!v) return;
          wh.list.forEach(function (p) { var d = Math.sqrt(Math.pow(lon2x(p.lng, v.z) - v.cx + el.clientWidth / 2 - x, 2) + Math.pow(lat2y(p.lat, v.z) - v.cy + el.clientHeight / 2 - y, 2)); if (d < bd) { bd = d; best = p; } });
          if (best) whChoose(best);
        } });
      }
      if (!wh.paused) whBuild();
      if (wh.google) whList(); else whShow(); wh.shownAt = Date.now();
    },
    onClick: function (e) {
      if (e.target.closest('[data-whfit]')) { wh.V = null; whShow(); return; }
      if (e.target.closest('[data-near]')) { whNearest(); return; }
      var g = e.target.closest('[data-go]');
      if (g && Host) { var p = wh.list[+g.getAttribute('data-go')]; Host.navigate(p.title, '', p.lat, p.lng); closePanel(); return; }
      var b = e.target.closest('[data-i]'); if (!b) return;
      whChoose(wh.list[+b.getAttribute('data-i')]);
    },
    /** Live: new places when the car has moved ~700 m, distances and the map every few seconds. */
    tick: function () {
      if (!H.pos) return;
      if (!wh.paused && (!wh.at || dist(wh.at[0], wh.at[1]) > 400)) whLoad();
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
        (z.start ? row('Last start of ' + esc(z.name || 'the map'), z.start, '') : '') +
        row('Radio recording', r.rec ? 'On: songs heard 3+ min are kept for dead zones' : 'Off', '<button class="chip" data-s="rec">' + (r.rec ? 'Turn off' : 'Turn on') + '</button>') +
        row('Radio storage', (lib.count || 0) + ' songs, ' + (lib.mb || 0) + ' MB of ' + Math.round((lib.capMb || 4096) / 1024 * 10) / 10 + ' GB · oldest removed first', '<button class="chip" data-s="cap-">−1 GB</button><button class="chip" data-s="cap+">+1 GB</button>') +
        row('Background recording', r.bg || '', '') +
        row('Keyboard', H.kb && H.kb.ours ? 'Car home keyboard in use: side panel, iDrive controllable' : 'In use now: ' + ((H.kb && H.kb.current) || '?'),
          H.kb && H.kb.ours ? (H.kb.canGoBack ? '<button class="chip" data-s="kbPrev">Previous keyboard</button>' : '') : '<button class="chip" data-s="kbOurs">Use Car home keyboard</button>') +
        row('Steering wheel keys seen', (r.keys || []).slice(-4).join(', ') || 'Press next/previous on the wheel while the radio plays', '') +
        row('Background part', (H.dock && H.dock.own ? 'Wi-Fi, GPS, places, police alert and updates: done by Car home itself' : H.dock && H.dock.reachable ? 'Still done by the old Dock, which hands over once' : 'Not answering'), '<button class="chip" data-s="core">Settings</button><button class="chip" data-s="debug">Log</button>') +
        row('Old Dock', 'The backup: works again by itself if the background part stops for 3 minutes', '<button class="chip" data-s="dock">Open</button>') +
        row('Offline maps', (function (o) { return !o ? '–' : o.now ? o.now + ' ' + o.pct + ' %' : o.have + ' regions on the unit' + (o.error ? ' · ' + o.error : o.act === 'wait' && o.needMb ? ' · ' + o.need.join(', ') + ' waits for Starlink' : ''); })(H.offline), '') +
        row('Tests and tools', 'Every test, the switches for boot logging and other experiments, and the tool screens', '<button class="chip" data-s="tests">Open</button>') +
        row('Version', 'Car home ' + (H.version || '') + (H.dock && H.dock.reachable ? '' : ' · background part not reachable'), '') +
        '<div class="vg8" style="padding:8px 4px"><span class="i" style="font-size:18px;color:#8D9AAB">Log</span>' + (H.log || []).slice(-8).map(function (l) { return '<span style="font-size:18px;color:#8D9AAB" class="ell">' + esc(l) + '</span>'; }).join('') + '</div></div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-s]'); if (!b || !Host) return; var s = b.getAttribute('data-s'), r = H.radio || {};
      if (s === 'rec') Host.radio('rec', r.rec ? 'off' : 'on');
      if (s === 'cap-' || s === 'cap+') Host.radio('cap', String(Math.max(256, ((r.lib && r.lib.capMb) || 4096) + (s === 'cap+' ? 1024 : -1024))));
      if (s === 'dock') Host.openDock();
      if (s === 'core') Host.openDoctor('settings');
      if (s === 'debug') Host.openDoctor('log');
      if (s === 'tests') { openPanel('Tests'); return; }
      if (s === 'kbOurs') Host.keyboard('ours');
      if (s === 'kbPrev') Host.keyboard('previous');
      if (s === 'reembed') { lastZone = ''; sendZone(); }
      setTimeout(renderPanel, 400);
    }
  };

  return {
    bmIcon: bmIcon, where: where,
    /** Hold Bookmarks in the menu: drive to the campsite (the one on top of Bookmarks). */
    toCamp: function () {
      var d = data.bookmarks, p = d && d.places && (d.places.filter(function (x) { return x.id === (d.short || [])[0]; })[0]);
      if (!(p && p.camp)) p = window.Marks && Marks.camp();
      if (!p) { if (Host && Host.toast) Host.toast('No campsite saved yet: mark one ⛺ in Bookmarks'); return; }
      if (S.panel) closePanel();
      if (window.Marks) Marks.go(p); else bmGo(p);
    },
    placeOpen: function () { return !!PV.p; },
    sentLinks: sentLinks, fitView: fitView, packsView: packsView, askPacks: askPacks, packs: function () { return packs; },
    packsInstall: function (cc) { Host.dockDo('packsInstall' + (cc ? ':' + cc : '')); packs = null; packsAsked = 0; askPacks(); },
    /** The zones changed size: Bookmarks may get or lose its map. */
    mapsUrl: mapsUrl, gShow: gShow, gHide: gHide,
    resize: function () { if (window.Explore) Explore.resize(); if (S.panel === 'Video' && videoOn && Host) { if (videoOn.id === 'filmai') Host.films.apply(Host, [''].concat(videoRect())); else if (videoOn.id === 'cast') Host.cast.apply(Host, videoRect()); else if (videoOn.pkg) Host.appBeside.apply(Host, [videoOn.pkg].concat(videoRect())); else if (Host.videoMove) Host.videoMove.apply(Host, videoRect()); } if (S.panel === "What's here") renderPanel(); if (S.panel === 'Bookmarks' && !PV.p) { BV.v = null; renderPanel(); } },
    /** Back key: a held place's map goes first. */
    closePlace: function () { if (!PV.p) return false; pvClose(); return true; },
    onVideo: function (d) { if (d.id !== YT.id) mark = ''; YT = d; ytHead(); videoFull(); },
    onFilm: function (on) { film = on; videoFull(); },
    /** The player's own ☰ menu. */
    videoMenu: function (what) {
      if (S.panel !== 'Video' || !videoOn) return;
      if (what === 'close') { closePanel(); return; }
      if (what === 'bar') { barBack = !barBack; videoFull(); videoInfo(); return; }
      var b = document.createElement('i'); b.setAttribute({ save: 'data-mark', back: 'data-ytback', list: 'data-pick' }[what], '1');
      PANELS.Video.onTool({ target: b });
    },
    onMark: function (id, ok) { if (id !== YT.id) return; mark = ok ? '' : 'fail'; loading.sent = 0; load('sent'); ytHead(); },
    /** From the radio's Videos list: open Video and play it there. */
    playSent: function (l) { if (S.panel === 'Video') playLink(l); else { videoPending = l; openPanel('Video'); } },
    onPacks: function (p) {
      var was = packs && (packs.busy || packs.progressCc);
      packs = p;
      if (S.panel === 'Explore') Explore.onPacks(!!was && !!p && !p.busy && !p.progressCc);
    },
    onData: function (name, json) {
      if (name === 'mapmarks') { if (window.Marks) Marks.onData(json); return; }
      loading[name] = 0;
      // The list read again in the background: drawn only when something changed, and where it was scrolled to stays.
      if (name === 'bookmarks') {
        if (json === bmLast || (json === 'null' && data.bookmarks)) return; bmLast = json;
        if (data.bookmarks && S.panel === 'Bookmarks') { try { data.bookmarks = JSON.parse(json); } catch (e) { return; } if (bmAll) { bmFill(); return; } var y = bmScroller().scrollTop; renderPanel(); bmScroller().scrollTop = y; return; }
      }
      try { data[name] = JSON.parse(json); } catch (e) { data[name] = null; }
      if (S.panel) renderPanel();
    },
    onHost: function () {
      if (S.panel === 'Bookmarks' && !PV.p && !bmG && Date.now() - bmAt > 5000) bmPoll();
      if (S.panel === 'Bookmarks' && $('bmMap') && BV.key !== bmPosKey()) bmDraw();
      if (S.panel === 'Settings' && Date.now() % 3000 < 1000) renderPanel();
      if (window.Explore) Explore.poll();
      if (S.panel === "What's here") PANELS["What's here"].tick();
    }
  };
})();
