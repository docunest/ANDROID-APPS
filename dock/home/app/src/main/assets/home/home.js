/* Car home page. Live data comes from the app once a second (onHost); actions go to window.Host.
   Older WebView on the head unit: plain ES2017, no ?. / ?? / replaceChildren / flex gap (fixGaps). */
'use strict';
var Host = window.Host || null; // null in a desktop browser: the page still draws, with no data
var $ = function (id) { return document.getElementById(id); };
if (!Host) document.body.classList.add('nohost');
// Every second the app sends its state: only what differs is written, or the whole screen is drawn again for nothing.
function setT(el, t) { if (typeof el === 'string') el = $(el); t = String(t); if (el.textContent !== t) el.textContent = t; }
function setA(el, a, v) { if (typeof el === 'string') el = $(el); v = String(v); if (el.getAttribute(a) !== v) el.setAttribute(a, v); }
function setS(el, p, v) { if (typeof el === 'string') el = $(el); if (el.getAttribute('data-s-' + p) !== v) { el.setAttribute('data-s-' + p, v); el.style[p] = v; } }
var H = {}; // last state from the app
var S = { page: 0, back: 0, split: 1, priW: 720, panel: null, rail: 'Home', appsEdit: false, mapW: 0 };
try { var saved = JSON.parse(localStorage.getItem('home') || '{}'); if (saved.split != null) S.split = saved.split; if (saved.priW != null) S.priW = saved.priW; } catch (e) {}
function save() { try { localStorage.setItem('home', JSON.stringify({ split: S.split, priW: S.priW })); } catch (e) {} }

// ---------- Screen fit (built for 1920×720) ----------
var scale = 1;
function fit() {
  var w = window.innerWidth, h = window.innerHeight;
  if (!w || !h) return;
  scale = Math.min(w / 1920, h / 720);
  $('stage').style.transform = 'translate(' + (w - 1920 * scale) / 2 + 'px,' + (h - 720 * scale) / 2 + 'px) scale(' + scale + ')';
  layout();
}
window.addEventListener('resize', fit);
window.addEventListener('load', fit);
// What the app sends only once (the route) got lost when it came before this page was loaded: after a cold start, no blue line (2026-12-22).
window.addEventListener('load', function () { if (window.Host && Host.ready) Host.ready(); });

// ---------- Flex gap for WebViews older than Chrome 84 ----------
var flexGap = (function () {
  var d = document.createElement('div'); d.style.display = 'flex'; d.style.flexDirection = 'column'; d.style.rowGap = '1px';
  d.appendChild(document.createElement('div')); d.appendChild(document.createElement('div'));
  document.body.appendChild(d); var ok = d.scrollHeight === 1; d.parentNode.removeChild(d); return ok;
})();
function fixGaps(root) {
  if (flexGap) return;
  var all = (root || document).querySelectorAll('*');
  for (var i = 0; i < all.length; i++) {
    var el = all[i], cs = getComputedStyle(el);
    if (cs.display !== 'flex' && cs.display !== 'inline-flex') continue;
    var col = cs.flexDirection.indexOf('column') === 0;
    var g = parseFloat(col ? cs.rowGap : cs.columnGap);
    if (!g) continue;
    var kids = el.children, first = true;
    for (var k = 0; k < kids.length; k++) {
      if (getComputedStyle(kids[k]).position === 'absolute') continue;
      // Both margins every time: a box that switches between row and column must not keep the old one.
      kids[k].style[col ? 'marginTop' : 'marginLeft'] = first ? '' : g + 'px';
      kids[k].style[col ? 'marginLeft' : 'marginTop'] = '';
      first = false;
    }
  }
}

// ---------- iDrive knob / D-pad: move focus to the nearest control that way ----------
document.addEventListener('keydown', function (e) {
  var dirs = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
  var d = dirs[e.key];
  document.body.classList.add('keys');
  if (!d) return;
  var cur = document.activeElement;
  if (cur && cur.classList.contains('grip') && d[1] === 0) return; // the resize handle uses left/right itself
  var list = Array.prototype.filter.call(document.querySelectorAll('button,[tabindex]'), function (b) {
    if (b.disabled) return false; var r = b.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight;
  });
  if (!cur || list.indexOf(cur) < 0) { if (list[0]) list[0].focus(); e.preventDefault(); return; }
  var a = cur.getBoundingClientRect(), ax = a.left + a.width / 2, ay = a.top + a.height / 2, best = null, bs = 1e9;
  list.forEach(function (b) {
    if (b === cur) return;
    var r = b.getBoundingClientRect(), dx = r.left + r.width / 2 - ax, dy = r.top + r.height / 2 - ay;
    var along = dx * d[0] + dy * d[1]; if (along <= 4) return;
    var across = Math.abs(dx * d[1]) + Math.abs(dy * d[0]);
    var sc = along + across * 2.5; if (sc < bs) { bs = sc; best = b; }
  });
  if (best) { best.focus(); best.scrollIntoView({ block: 'nearest', inline: 'nearest' }); e.preventDefault(); }
});
document.addEventListener('pointerdown', function () { document.body.classList.remove('keys'); }, true);

// ---------- Icons (copied from Main.dc.html) ----------
var RAIL = [
  ['Home', 'M3 11l9-8 9 8 M5 10v10h14V10 M10 20v-6h4v6'],
  ['Bookmarks', 'M6 3h12v18l-6-4-6 4z'],
  ['Explore', 'M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18 M15.5 8.5l-2 5-5 2 2-5z'],
  ['Video', 'M3 6h12v12H3z M15 10l6-3v10l-6-3z'],
  // Claude on the unit (owner, 2026-12-26): say what you want, the answer with places to drive to (claude.js).
  ['Claude', 'M12 3v4 M12 17v4 M3 12h4 M17 12h4 M5.6 5.6l2.8 2.8 M15.6 15.6l2.8 2.8 M5.6 18.4l2.8-2.8 M15.6 8.4l2.8-2.8'],
  ['Apps', 'M4 4h6v6H4z M14 4h6v6h-6z M4 14h6v6H4z M14 14h6v6h-6z'],
  ["What's here", 'M6 4h3v7 M15 4h3v7 M3 15a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0 M14 15a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0 M10 15h4'],
  // The car's camera (owner, 2026-12-21): same as the KSW launcher's DVR button.
  ['DVR', 'M3 7h4l2-3h6l2 3h4v12H3z M12 9.5a3.5 3.5 0 1 1 0 7a3.5 3.5 0 1 1 0-7']
];
var WX = { rain: 'M7 15a4 4 0 1 1 .9-7.9A6 6 0 0 1 19 9a3.5 3.5 0 0 1 0 7H7 M8 19l-1 2 M12 19l-1 2 M16 19l-1 2', sun: 'M12 8a4 4 0 1 1 0 8a4 4 0 1 1 0-8 M12 2v2 M12 20v2 M4.9 4.9l1.4 1.4 M17.7 17.7l1.4 1.4 M2 12h2 M20 12h2 M4.9 19.1l1.4-1.4 M17.7 6.3l1.4-1.4', cloud: 'M7 18a4 4 0 1 1 .9-7.9A6 6 0 0 1 19 12a3.5 3.5 0 0 1 0 7H7', warn: 'M12 3L2 20h20Z M12 10v4 M12 17v.5' };
var WXC = { rain: '#9CC8FF', sun: '#FFB27F', cloud: '#B6C1CE', warn: '#FF6B6B' };
var PLAY = 'M7 4v16l13-8z', PAUSE = 'M6 5h4v14H6z M14 5h4v14h-4z';
var STAR = 'M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z';
var BLOCK = 'M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18 M5.6 5.6l12.8 12.8';
function svgIcon(d, size, attrs) { return '<svg width="' + size + '" height="' + size + '" viewBox="0 0 24 24" ' + (attrs || 'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') + ' aria-hidden="true"><path d="' + d + '"></path></svg>'; }
function esc(s) { return String(s == null ? '' : s).replace(/[&<>"]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]; }); }

// ---------- Menu strip ----------
function buildRail() {
  $('rail').innerHTML = RAIL.map(function (it) {
    return '<button class="nav' + (S.rail === it[0] ? ' on' : '') + '" data-rail="' + esc(it[0]) + '" aria-label="' + esc(it[0]) + '">' +
      svgIcon(it[1], 36, 'fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"') + '<span>' + esc(it[0]) + '</span></button>';
  }).join('');
}
var longPress = null, longFired = false;
$('rail').addEventListener('pointerdown', function (e) {
  longFired = false; // also for the other buttons: the first tap after the Home menu was swallowed (2026-12-22)
  if (e.target.closest('[data-rail="Bookmarks"]')) { // hold: drive to the campsite (owner, 2026-12-29)
    longPress = setTimeout(function () { longFired = true; Panels.toCamp(); }, 800); return;
  }
  var b = e.target.closest('[data-rail="Home"]'); if (!b) return;
  longPress = setTimeout(function () { longFired = true; HomeMenu.show(); }, 800);
});
['pointerup', 'pointercancel', 'pointerleave'].forEach(function (ev) { $('rail').addEventListener(ev, function () { clearTimeout(longPress); }); });
$('rail').addEventListener('click', function (e) {
  var b = e.target.closest('[data-rail]'); if (!b) return;
  if (longFired) { longFired = false; return; } // the long press opened the menu: not also "Home"
  pickRail(b.getAttribute('data-rail'));
});
function pickRail(name) {
  if (name === 'Home') { closePanel(); if (S.page !== 0) scrollToPage(0); return; }
  if (name === 'Video') { openPanel('Video'); return; }
  if (name === 'DVR') { if (Host && Host.dvr) Host.dvr(); return; }
  openPanel(name);
}

// ---------- Priority slider and the drag handle (SPEC §3) ----------
var SPLITS = [['Map only', 1800], ['Map first', 1200], ['Even', 880], ['Second first', 560], ['Second biggest', 400]];
/** The unit shows 2 pixels for 3 of ours: a zone that starts between two pixels has blurry text (2026-12-27). So sizes in threes. */
function whole(w) { return Math.round(w / 3) * 3; }
function curW() { return S.priW != null ? clampW(S.priW) : whole(SPLITS[S.split][1]); }
function activeStop() {
  if (S.priW == null) return S.split;
  var best = 0, bd = 1e9; SPLITS.forEach(function (x, i) { var d = Math.abs(x[1] - S.priW); if (d < bd) { bd = d; best = i; } }); return best;
}
/** Fixed steps of about 1 cm on the car's screen: Waze gets a new size only when a step is passed (owner, 2026-12-22).
    Up to 1200 the status bar still fits beside the map; pulled well past that = map only. */
var STEP = 80;
function clampW(w) { return w > 1420 ? 1800 : whole(Math.max(400, Math.min(1200, Math.round(w / STEP) * STEP))); }

var drag = null;
/** Tap sizes (owner, 2026-12-29): 720 = the smallest Waze that's still fine for driving, and the default; a tap on the
    handle makes it one step bigger (880) and back. Dragging still gives any size. */
var TAP_SMALL = 720, TAP_BIG = 880;
/** The handle by the clock: drag = any size, tap = small or big. The one in the map-only bar brings the rest back. */
['gripA', 'gripB'].forEach(function (id) {
  var g = $(id);
  g.addEventListener('pointerdown', function (e) { try { g.setPointerCapture(e.pointerId); } catch (x) {} drag = { x: e.clientX, w: curW(), id: id }; g.classList.add('on'); });
  function follow(e) {
    if (!drag || drag.id !== id || (!drag.moved && Math.abs(e.clientX - drag.x) < 10)) return; drag.moved = true;
    var to = clampW(drag.w + (e.clientX - drag.x) / scale); if (to === curW()) return;
    S.priW = to; layout(true); // the app's picture jumps with the step (stretched); it re-lays itself out when the finger rests
  }
  g.addEventListener('pointermove', follow);
  function swap() { var w = curW(); S.priW = w < 1800 && w > (TAP_SMALL + TAP_BIG) / 2 ? TAP_SMALL : TAP_BIG; }
  function end(e) { if (!drag || drag.id !== id) return; if (e.type === 'pointerup') { follow(e); if (!drag.moved) swap(); } // a quick flick: where the finger left counts
    drag = null; g.classList.remove('on'); save(); layout(true); }
  g.addEventListener('pointerup', end); g.addEventListener('pointercancel', end);
  g.addEventListener('keydown', function (e) {
    if (e.key === 'Enter') { e.preventDefault(); swap(); save(); layout(true); $('gripA').focus(); return; }
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault(); var w = curW(), left = e.key === 'ArrowLeft';
      S.priW = w >= 1800 ? (left ? 1200 : 1800) : w >= 1200 && !left ? 1800 : clampW(w + (left ? -STEP : STEP)); save(); layout(true);
      $(S.priW >= 1800 ? 'gripB' : 'gripA').focus();
    }
  });
});

/** Sizes the zones, cuts the ground around the app window, and (when [send]) tells the app where its window goes. */
var lastZone = '';
/** Where the app's area starts: right at the menu's edge, no gap or frame (owner, 2026-12-29: the dark stripe between
    the menu and Waze was wasted). 90 = a multiple of 3, so the zone starts on a whole screen pixel. */
var LEFT = 104;
function layout(send) {
  var w = curW(), mapOnly = w >= 1800;
  $('primary').style.width = w + 'px';
  // A handle being dragged stays on screen, or the finger would lose it.
  $('second').style.display = mapOnly && !(drag && drag.id === 'gripA') ? 'none' : 'flex';
  $('mapOnlyBar').style.display = mapOnly || (drag && drag.id === 'gripB') ? 'flex' : 'none';
  $('priHole').style.height = mapOnly ? 'calc(100% - 88px)' : '100%';
  // The app window: the whole zone (minus the clock strip in Map only).
  var x0 = LEFT, y0 = 15, x1 = x0 + w, y1 = 720 - 15 - (mapOnly ? 88 : 0);
  var bg = { bgT: [0, 0, 1920, y0], bgB: [0, y1, 1920, 720], bgL: [0, y0, x0, y1], bgR: [x1, y0, 1920, y1] };
  Object.keys(bg).forEach(function (k) { var r = bg[k], el = $(k); el.style.left = r[0] + 'px'; el.style.top = r[1] + 'px'; el.style.width = (r[2] - r[0]) + 'px'; el.style.height = (r[3] - r[1]) + 'px'; el.style.backgroundPosition = (-r[0]) + 'px ' + (-r[1]) + 'px'; });
  if (send !== false) sendZone();
  if (window.NavUI) NavUI.resize();
  if (!mapOnly) drawTravel();
  if (!mapOnly && S.page === 4 && window.Wx && send !== false) setTimeout(Wx.resize, 60); // the map's size changed
  if (!mapOnly && window.Panels && send !== false) Panels.resize();
}
function sendZone() {
  var r = $('priHole').getBoundingClientRect(); // after the page's own scaling
  var key = [r.left, r.top, r.right, r.bottom].map(Math.round).join(',');
  if (Host && key !== lastZone) Host.log('zone ' + key + ' scale ' + scale);
  if (key === lastZone || !Host || !r.width) return;
  lastZone = key;
  Host.zone(r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1);
}
$('priHole').addEventListener('click', function () { if (Host) Host.tapPrimary(); });
$('priHole').addEventListener('keydown', function (e) { if (e.key === 'Enter' && Host) Host.tapPrimary(); });
$('priOpen').addEventListener('click', function () { if (Host) Host.tapPrimary(); });

// ---------- Widget pages ----------
/** Shows page [i] only (the others aren't drawn at all). No swiping between pages (owner, 2026-12-21):
    each page opens from its own button and Close goes back. */
function scrollToPage(i, instant) {
  var pages = $('pages').children, from = S.page;
  i = Math.max(0, Math.min(pages.length - 1, i));
  for (var k = 0; k < pages.length; k++) pages[k].classList.remove('cur');
  pages[i].classList.add('cur');
  if (!pages[i].spaced) { pages[i].spaced = true; fixGaps($('pages')); } // a hidden page has no rows to space yet
  S.page = i; markStatus();
  if (i < 2 && window.Radio) Radio.place(i);
  if (i !== from || instant) onPage(i);
}
/** Status-bar items open their page at the end of the carousel; the same item again goes back (SPEC §2). */
function toggle(i) { closePanel(); if (S.page === i) scrollToPage(S.back || 0); else { if (S.page < 3) S.back = S.page; scrollToPage(i); } }
function markStatus() {
  [['sunBtn', 3], ['wxBtn', 4], ['wifiBtn', 5], ['gpsBtn', 6], ['sndBtn', 7]].forEach(function (x) { $(x[0]).classList.toggle('sel', S.page === x[1]); });
}
$('sunBtn').onclick = function () { toggle(3); };
$('wxBtn').onclick = function () { toggle(4); };
$('wifiBtn').onclick = function () {
  toggle(5);
  var w = wfLast; if (!w || w.state !== 'down' || w.why !== 'you') return;
  setT('wfAlertWhy', w.text + (w.downS > 0 ? ' No internet for ' + (w.downS < 120 ? w.downS + ' s.' : Math.round(w.downS / 60) + ' min.') : ''));
  $('wfAlert').style.display = 'flex'; popsOffHole();
};
$('gpsBtn').onclick = function () { var go = S.page !== 6; toggle(6); if (go && Host && !(window.GpsPick && GpsPick.holds())) Host.fix('gps'); };
$('sndBtn').onclick = function () { toggle(7); };
Array.prototype.forEach.call(document.querySelectorAll('.close'), function (b) { b.onclick = function () { scrollToPage(S.back || 0); }; });
$('radioTop').onclick = function () { if (S.page === 1) { Radio.showNow(); return; } scrollToPage(1); onPage(1); };
$('gpsDoctor').onclick = function () { if (Host) Host.openDoctor('gps'); };
$('volDown').onclick = function () { if (Host) Host.volume(-1); };
$('volUp').onclick = function () { if (Host) Host.volume(1); };
function onPage(i) {
  if (i === 4 && window.Wx) Wx.open();
  if (i === 6 && window.GpsUI) GpsUI.open();
  if (i === 7 && window.SoundUI) SoundUI.open();
  if (i === 5 && window.WifiUI) WifiUI.open();
  if (i === 3) { if (window.ClockUI) ClockUI.open(); else drawSun(); }
  if (i === 0) drawTravel(true);
  if (window.Radio && i === 1) Radio.renderDirectory();
}

// ---------- Clock ----------
function two(n) { return (n < 10 ? '0' : '') + n; }
function hhmm(t) { var d = new Date(t); return two(d.getHours()) + ':' + two(d.getMinutes()); }
function tickClock() { var t = Host && Host.clockWait && Host.clockWait() === true ? '--:--' : hhmm(Date.now()); Array.prototype.forEach.call(document.querySelectorAll('.clock'), function (el) { if (el.textContent !== t) el.textContent = t; }); }
setInterval(tickClock, 1000);

/* Pop-ups never under the map app (owner, 2026-12-27: the Wi-Fi alert sat in the middle, under Waze, only a blue button
   edge showed). Waze's window is drawn on top of this page, so a pop-up that overlaps its area moves beside it, to the
   wider free side. Every second, for every visible pop-up. */
function popsOffHole() {
  var h = $('priHole').getBoundingClientRect(); if (!h.width) return;
  var W = 1920 * scale;
  document.querySelectorAll('.offask,#wfAlert').forEach(function (el) {
    if (el.style.display === 'none' || !el.offsetWidth) return;
    var r = el.getBoundingClientRect();
    if (r.right <= h.left + 2 || r.left >= h.right - 2) return; // already beside it
    var right = W - h.right, left = h.left;
    if (right >= left) { el.style.left = 'auto'; el.style.right = '28px'; }
    else { el.style.right = 'auto'; el.style.left = Math.max(8, (h.left / scale - el.offsetWidth) / 2) + 'px'; }
    el.style.maxWidth = Math.max(right, left) / scale - 40 + 'px';
  });
}
setInterval(popsOffHole, 1000);

// ---------- OpenStreetMap tiles (cached by the WebView: shows offline what was seen) ----------
var MAP = { style: 'CLEAR', big: true, all: [] };
try { MAP = JSON.parse(Host.mapLook('')); } catch (e) {}
/** Home button held → Map style / Map text: every map at once. */
function mapLook(ask) {
  try { MAP = JSON.parse(Host.mapLook(ask)); } catch (e) { return; }
  travelKey = ''; layout(true); if (S.panel) renderPanel(); if (window.Wx) Wx.redraw();
}
function lon2x(lon, z) { return (lon + 180) / 360 * 256 * Math.pow(2, z); }
function lat2y(lat, z) { var s = Math.sin(lat * Math.PI / 180); return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * 256 * Math.pow(2, z); }
/** Draws tiles centred on [cx, cy] (world px at zoom z) into el; returns a projector to element px. */
function drawTiles(el, z, cx, cy, extra) {
  var w = el.clientWidth, h = el.clientHeight, ox = cx - w / 2, oy = cy - h / 2;
  // z may be between two tile levels (500 km across, a pinch): the nearest level's tiles, scaled.
  // Large text (owner, 2026-12-22: "about 2 mm"): one level less, twice as large: bigger letters, fewer names.
  var zi = Math.max(0, Math.min(19, Math.round(z - (MAP.big ? 1 : 0)))), ts = 256 * Math.pow(2, z - zi);
  var key = z.toFixed(3) + ':' + Math.round(ox / 32) + ':' + Math.round(oy / 32) + ':' + w + 'x' + h + MAP.style + MAP.big + (extra || '');
  if (el.getAttribute('data-k') !== key) {
    el.setAttribute('data-k', key);
    var n = Math.pow(2, zi), mv = el.querySelector('.mv'), had = {}, sv = '<svg width="' + w + '" height="' + h + '"></svg>';
    if (!mv) { el.innerHTML = '<div class="mv"><div class="tl"></div>' + sv + '</div>'; mv = el.querySelector('.mv'); }
    var old = mv.querySelector('svg'); setA(old, 'width', w); setA(old, 'height', h);
    // Pictures already loaded stay and only move: loading them again blinks and costs.
    var tl = mv.firstChild, put = function (cls, src, l, t, r, b) {
      var k = cls + src + '@' + r[0], im = had[k]; if (im) delete had[k]; else { im = document.createElement('img'); im.alt = ''; if (cls) im.className = cls; im.src = src; im.setAttribute('data-t', k); tl.appendChild(im); }
      im.style.cssText = 'left:' + l + 'px;top:' + t + 'px;width:' + r[1] + 'px;height:' + b + 'px';
    };
    Array.prototype.forEach.call(tl.children, function (im) { had[im.getAttribute('data-t')] = im; });
    for (var tx = Math.floor(ox / ts); tx * ts < ox + w; tx++) for (var ty = Math.floor(oy / ts); ty * ts < oy + h; ty++) {
      if (ty < 0 || ty >= n) continue;
      var wx = ((tx % n) + n) % n, l = Math.round(tx * ts - ox), t = Math.round(ty * ts - oy);
      var size = [tx, Math.round((tx + 1) * ts - ox) - l + 1], tall = Math.round((ty + 1) * ts - oy) - t + 1;
      put('', 'https://tile.openstreetmap.org/' + zi + '/' + wx + '/' + ty + '.png?' + MAP.style, l, t, size, tall);
      if (extra) put('rain', extra.replace('{z}', zi).replace('{x}', wx).replace('{y}', ty), l, t, size, tall);
    }
    Object.keys(had).forEach(function (k) { tl.removeChild(had[k]); });
  }
  return { svg: el.querySelector('svg'), p: function (lat, lon) { return [lon2x(lon, z) - ox, lat2y(lat, z) - oy]; } };
}

/**
 * Drag with one finger, pinch with two (owner, 2026-12-21). While the fingers move the drawn map moves
 * and scales as a picture; on lift [done] gets the new view: the world pixel at the map's middle and
 * how many zoom steps to add (whole steps, the tiles come in those).
 *   view(): {z, cx, cy} now (cx/cy = world pixels at zoom z under the middle), or null.
 *   opt.free: any zoom, not only whole steps; opt.tap(x, y): a tap, in the map's own pixels.
 *   opt.grab(x, y), opt.hold(x, y): something on the map is touched, or empty map held for half a second — return
 *   {move(x, y), end()} and the finger drags that instead of the map (a pin), or nothing.
 */
function mapGestures(el, view, done, minZ, maxZ, opt) {
  var pts = {}, base = { t: [0, 0], s: 1 }, seg = null, T = { t: [0, 0], s: 1 }, moved = false, G = null, holdT = 0;
  function local(e) { var r = el.getBoundingClientRect(); return [(e.clientX - r.left) / scale, (e.clientY - r.top) / scale]; }
  function snap() {
    var k = Object.keys(pts), n = k.length; if (!n) return null;
    var x = 0, y = 0; k.forEach(function (i) { x += pts[i][0]; y += pts[i][1]; });
    var d = n > 1 ? Math.sqrt(Math.pow(pts[k[0]][0] - pts[k[1]][0], 2) + Math.pow(pts[k[0]][1] - pts[k[1]][1], 2)) : 0;
    return { c: [x / n, y / n], d: d, n: n };
  }
  function rebase() { base = { t: T.t.slice(), s: T.s }; seg = snap(); }
  function paint() { var mv = el.querySelector('.mv'); if (mv) mv.style.transform = 'translate(' + T.t[0] + 'px,' + T.t[1] + 'px) scale(' + T.s + ')'; }
  el.addEventListener('pointerdown', function (e) {
    if (e.target.closest('button')) return;
    try { el.setPointerCapture(e.pointerId); } catch (x) {}
    if (!Object.keys(pts).length) { T = { t: [0, 0], s: 1 }; moved = false; }
    pts[e.pointerId] = local(e); rebase();
    clearTimeout(holdT);
    var one = Object.keys(pts).length === 1, q = pts[e.pointerId];
    if (!one) { if (G) { G.end(); G = null; } return; }
    G = opt && opt.grab ? opt.grab(q[0], q[1]) : null;
    if (!G && opt && opt.hold) holdT = setTimeout(function () { if (!moved && Object.keys(pts).length === 1) { G = opt.hold(q[0], q[1]) || null; } }, 500);
  });
  el.addEventListener('pointermove', function (e) {
    if (!pts[e.pointerId] || !seg) return;
    pts[e.pointerId] = local(e);
    if (G) { G.move(pts[e.pointerId][0], pts[e.pointerId][1]); return; }
    var cur = snap(), k = (seg.n > 1 && cur.n > 1 && seg.d > 10) ? cur.d / seg.d : 1;
    T.s = Math.max(0.12, Math.min(8, base.s * k));
    k = T.s / base.s;
    T.t = [cur.c[0] + k * (base.t[0] - seg.c[0]), cur.c[1] + k * (base.t[1] - seg.c[1])];
    if (Math.abs(T.t[0]) + Math.abs(T.t[1]) > 8 || Math.abs(T.s - 1) > 0.05) { moved = true; clearTimeout(holdT); }
    paint();
  });
  function up(e) {
    if (!pts[e.pointerId]) return;
    delete pts[e.pointerId]; clearTimeout(holdT);
    if (G) { var g = G; G = null; g.end(); return; }
    if (Object.keys(pts).length) { rebase(); return; }
    var v = view();
    if (!moved || !v) {
      T = { t: [0, 0], s: 1 }; paint();
      if (!moved && opt && opt.tap && e.type === 'pointerup') { var q = local(e); opt.tap(q[0], q[1]); }
      return;
    }
    var w = el.clientWidth, h = el.clientHeight;
    var dz = Math.max(minZ - v.z, Math.min(maxZ - v.z, opt && opt.free ? Math.log(T.s) / Math.LN2 : Math.round(Math.log(T.s) / Math.LN2))), f = Math.pow(2, dz);
    // The point now in the middle of the picture, in the old map's pixels.
    var px = (w / 2 - T.t[0]) / T.s, py = (h / 2 - T.t[1]) / T.s;
    var nv = { z: v.z + dz, cx: (v.cx - w / 2 + px) * f, cy: (v.cy - h / 2 + py) * f };
    T = { t: [0, 0], s: 1 }; paint();
    done(nv);
  }
  el.addEventListener('pointerup', up); el.addEventListener('pointercancel', up);
}
/** Much higher (or lower) ground with its height and temperature (HeightWatch): the same sign on every map. */
var PEAK = 'M2 19L9 7l4 6 2-3 7 9z';
function heightMark(x, y, h) {
  var col = h.level === 2 ? '#F2C46B' : '#E6ECF3', text = h.elev + ' m ' + h.temp + '°', w = 50 + text.length * 11;
  return '<g transform="translate(' + x.toFixed(1) + ' ' + y.toFixed(1) + ')"><path d="M0 0l-9 -14h18z" fill="' + col + '"></path><rect x="' + (-w / 2) + '" y="-52" width="' + w + '" height="40" rx="12" fill="#0A0F16" stroke="' + col + '" stroke-width="2.5"></rect>' +
    '<path transform="translate(' + (-w / 2 + 8) + ' -44) scale(1)" d="' + PEAK + '" fill="' + col + '"></path><text x="' + (-w / 2 + 38) + '" y="-25" fill="' + col + '" font-size="21" font-weight="700">' + text + '</text></g>';
}
function worldToLatLng(x, y, z) {
  var n = Math.pow(2, z) * 256, m = Math.PI - 2 * Math.PI * y / n;
  return [180 / Math.PI * Math.atan(0.5 * (Math.exp(m) - Math.exp(-m))), x / n * 360 - 180];
}

// ---------- Travel overview: every drive, the car, the route left (owner, 2026-12-20) ----------
// Bright green = since this start of the head unit, then by the day's age (ageStyle), blue = the route still to drive. Framed on this start's drive and
// the route ahead (never all of Europe). History is drawn on a canvas, only when the view or the data changes.
var path = [], route = [], routeEnd = null, wazeRoute = [[], null], navLine = null;
var travelKey = '';
var DRV = { p: -1, t: -1, past: [], before: [], boot: [], hikes: [] };
/**
 * A drive's colour by its age in days (owner, 2026-12-23: two weeks in one town shouldn't be one green mess). Logarithmic:
 * yesterday and the day before differ as much as one week and two. Bright and wide when fresh, dark and thin when old.
 */
var AGE = [[0, 166, 226, 46], [1, 240, 205, 50], [3, 232, 140, 48], [7, 205, 84, 78], [14, 156, 72, 128], [30, 104, 78, 150], [90, 66, 84, 112]];
function ageStyle(days) {
  var L = function (d) { return Math.log(1 + Math.max(0, d)); }, x = L(days), i = 0;
  while (i < AGE.length - 2 && x > L(AGE[i + 1][0])) i++;
  var a = AGE[i], b = AGE[i + 1], u = Math.max(0, Math.min(1, (x - L(a[0])) / (L(b[0]) - L(a[0])))), t = Math.min(1, x / L(90));
  return { color: 'rgba(' + [1, 2, 3].map(function (k) { return Math.round(a[k] + (b[k] - a[k]) * u); }).join(',') + ',' + (0.95 - 0.2 * t).toFixed(2) + ')', width: 6 - 2.5 * t };
}
/** "2026-12-20" → whole days before [today]; an imported trip (FindPenguins) is simply old. */
function ageDays(key, today) { var d = Date.parse(key + 'T12:00:00Z'), n = Date.parse((today || '') + 'T12:00:00Z'); return isNaN(d) || isNaN(n) ? 999 : Math.max(0, Math.round((n - d) / 86400000)); }

function decPoly(s) {
  var out = [], i = 0, lat = 0, lon = 0;
  while (i < s.length) {
    for (var k = 0; k < 2; k++) {
      var sh = 0, res = 0, b;
      do { b = s.charCodeAt(i++) - 63; res |= (b & 31) << sh; sh += 5; } while (b >= 32);
      var d = (res & 1) ? ~(res >> 1) : (res >> 1);
      if (k === 0) lat += d; else lon += d;
    }
    out.push([lat / 1e5, lon / 1e5]);
  }
  return out;
}
function segsOf(list) {
  var out = [];
  (list || []).forEach(function (s) {
    // A jump of ~20 km between two points is a gap in the tracking (FindPenguins), not a road: no straight line across the map.
    var cur = [];
    decPoly(s).forEach(function (p) {
      var l = cur[cur.length - 1];
      if (l && Math.abs(p[0] - l[0]) + Math.abs(p[1] - l[1]) > 0.25) { if (cur.length > 1) out.push(cur); cur = []; }
      cur.push(p);
    });
    if (cur.length > 1) out.push(cur);
  });
  return out.map(function (pts) {
    var b = [90, -90, 180, -180];
    pts.forEach(function (p) { if (p[0] < b[0]) b[0] = p[0]; if (p[0] > b[1]) b[1] = p[0]; if (p[1] < b[2]) b[2] = p[1]; if (p[1] > b[3]) b[3] = p[1]; });
    return { pts: pts, bb: b };
  });
}
function loadDrives() {
  var v = H.drv; if (!v || !Host || !Host.drives) return;
  try {
    if (v.p !== DRV.p) { var a = JSON.parse(Host.drives('past')); DRV.hikes = hikesOf(a.days); DRV.past = (a.days || []).filter(function (d) { return !hikeKey(d.k); }).map(function (d) { return { age: ageDays(d.k, a.today), segs: segsOf(d.s) }; }).sort(function (x, y) { return y.age - x.age; }); DRV.p = v.p; travelKey = ''; }
    if (v.t !== DRV.t) { var b = JSON.parse(Host.drives('today')); DRV.before = segsOf(b.before); DRV.boot = segsOf(b.boot); DRV.t = v.t; travelKey = ''; }
  } catch (e) { if (Host) Host.log('drives: ' + e.message); }
}
/**
 * A walk to come, coloured by height (owner, 2026-12-29: "show elevation in colors, purple to red"). It arrives like an import,
 * one row per height band: "fp:hike|<name>|<band>|<bands>|<lowest m>|<highest m>"; band "s" = the steep parts (15 % or more).
 */
function hikeKey(k) { var a = String(k).split('|'); return a[0] === 'fp:hike' && a.length === 6 ? { name: a[1], band: a[2], n: +a[3], lo: +a[4], hi: +a[5] } : null; }
function hikesOf(days) {
  return (days || []).map(function (d) { var k = hikeKey(d.k); if (k) k.segs = segsOf(d.s); return k; }).filter(Boolean)
    .sort(function (x, y) { return (x.band === 's' ? 1e6 : +x.band) - (y.band === 's' ? 1e6 : +y.band); });
}
/** 0 = the lowest (purple) … 1 = the highest (red), through magenta. */
function heightColor(u) {
  var S = [[0, 112, 48, 240], [0.5, 226, 40, 190], [1, 255, 30, 30]], i = u < 0.5 ? 0 : 1, a = S[i], b = S[i + 1], t = (u - a[0]) / 0.5;
  return 'rgb(' + [1, 2, 3].map(function (k) { return Math.round(a[k] + (b[k] - a[k]) * t); }).join(',') + ')';
}
function drawHikes(ctx, hikes, m, w, h, z) {
  if (!hikes.length) return;
  var near = z >= 12;
  hikes.forEach(function (d) { if (d.band !== 's') drawSegs(ctx, d.segs, m, w, h, 'rgba(255,255,255,.95)', near ? 12 : 6); });
  hikes.forEach(function (d) { if (d.band !== 's') drawSegs(ctx, d.segs, m, w, h, heightColor(+d.band / Math.max(1, d.n - 1)), near ? 8 : 4); });
  if (!near) return;
  ctx.setLineDash([2, 9]); hikes.forEach(function (d) { if (d.band === 's') drawSegs(ctx, d.segs, m, w, h, '#fff', 4); }); ctx.setLineDash([]);
  // the lowest and the highest height, written where they are
  hikes.forEach(function (d) {
    var top = +d.band === d.n - 1; if (d.band === 's' || !d.segs.length || !(top || +d.band === 0)) return;
    var p = d.segs[0].pts, c = p[Math.floor(p.length / 2)], q = m.p(c[0], c[1]), t = (top ? d.hi : d.lo) + ' m';
    ctx.font = 'bold 22px sans-serif'; ctx.textAlign = 'center'; ctx.lineWidth = 6; ctx.lineJoin = 'round';
    ctx.strokeStyle = '#fff'; ctx.strokeText(t, q[0], q[1] - 16); ctx.fillStyle = heightColor(top ? 1 : 0); ctx.fillText(t, q[0], q[1] - 16);
  });
}
function drawSegs(ctx, segs, m, w, h, color, width) {
  ctx.strokeStyle = color; ctx.lineWidth = width; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  var tl = m.ll(0, 0), br = m.ll(w, h); // view bounds in lat/lon (+ margin)
  var mla = br[0] - 0.05, xla = tl[0] + 0.05, mlo = tl[1] - 0.05, xlo = br[1] + 0.05;
  ctx.beginPath();
  segs.forEach(function (sg) {
    var b = sg.bb; if (b[1] < mla || b[0] > xla || b[3] < mlo || b[2] > xlo) return;
    var lx = -1e9, ly = -1e9;
    sg.pts.forEach(function (p, i) {
      var q = m.p(p[0], p[1]);
      if (i === 0) { ctx.moveTo(q[0], q[1]); lx = q[0]; ly = q[1]; return; }
      if (Math.abs(q[0] - lx) + Math.abs(q[1] - ly) < 2 && i < sg.pts.length - 1) return;
      ctx.lineTo(q[0], q[1]); lx = q[0]; ly = q[1];
    });
  });
  ctx.stroke();
}
// The owner's own view (dragged or pinched), kept until "Center": {z, cx, cy} in world pixels; null = framed by itself.
var TV = null, travelView = null;
mapGestures($('travelMap'), function () { return travelView; }, function (v) { if (LM) { LM.v = v; drawTravel(true); return; } TV = v; $('travelCenter').style.display = 'flex'; drawTravel(true); }, 4, 18, { tap: function (x, y) { if (window.Marks) Marks.tap(x, y); } });
$('travelCenter').addEventListener('click', function () { TV = null; $('travelCenter').style.display = 'none'; drawTravel(true); });

// ---- Last 5 km (owner, 2026-12-22: "to show a kid how we drive there"): the map stands still, only the car
// moves and leaves its green trail, circles through one-way streets and all. By itself from 5 km before the
// destination; the button starts it earlier or ends it. Only the zoom differs from the normal map: the whole route, every
// drive and the numbers stay (owner, 2026-12-22). ----
var LM = null, LM_KM = 5, lmOff = '';
function lmDest() { return H.trip && H.trip.dest; }
function lmKey() { var d = lmDest(); return d ? d.lat.toFixed(4) + ',' + d.lng.toFixed(4) : ''; }
function metres(a, b) { var k = Math.cos(a[0] * Math.PI / 180), y = (b[0] - a[0]) * 111320, x = (b[1] - a[1]) * 111320 * k; return Math.sqrt(x * x + y * y); }
function lmLine() {
  var src = routeEnd && routeEnd.length > 1 ? routeEnd : route, line = [], m = 0;
  for (var i = src.length - 1; i >= 0; i--) { if (line.length) m += metres(src[i], line[0]); if (m > LM_KM * 1000 && line.length > 1) break; line.unshift(src[i]); }
  return line;
}
function lmStart() {
  LM = { key: lmKey(), line: lmLine(), trail: [], v: null, w: 0, lb: null }; TV = null; $('travelCenter').style.display = 'none';
}
function lmStop() { LM = null; $('lmCar').style.display = 'none'; }
/** Every update: starts by itself near the destination, ends when there's a new one, keeps the trail. */
function lmTick() {
  var d = lmDest(), left = H.trip && H.trip.leftKm, b = $('lmBtn');
  if (LM && LM.key !== lmKey() && d) lmStop(); // Waze forgets the destination on arrival: the picture stays then
  if (!LM && d && left != null && left <= LM_KM && left > 0.15 && lmOff !== lmKey()) lmStart();
  b.style.display = d || LM ? '' : 'none'; b.classList.toggle('on', !!LM); setA(b, 'aria-pressed', LM ? 'true' : 'false');
  setT(b, LM ? '✕ ' + (left != null ? (left < 0.95 ? Math.round(left * 20) * 50 + ' m' : left.toFixed(1) + ' km') + ' to go' : 'Last 5 km') : '🏁 Last 5 km');
  if (LM && H.pos) { var l = LM.trail[LM.trail.length - 1], p = [H.pos[0], H.pos[1]]; if (!l || metres(l, p) > 4) LM.trail.push(p); }
}
$('lmBtn').addEventListener('click', function () { if (LM) { lmOff = LM.key; lmStop(); } else { lmOff = ''; lmStart(); } lmTick(); drawTravel(true); });
function lmDraw(el, m, z) {
  var w = el.clientWidth, h = el.clientHeight, P = function (l) { return l.map(function (p, i) { var q = m.p(p[0], p[1]); return (i && (l !== LM.trail || metres(l[i - 1], p) < 300) ? 'L' : 'M') + q[0].toFixed(1) + ' ' + q[1].toFixed(1); }).join(' '); }; // a GPS jump isn't a road
  var end = LM.line[LM.line.length - 1] || (lmDest() && [lmDest().lat, lmDest().lng]), e = end && m.p(end[0], end[1]);
  var full = route.length > 1 ? route : LM.line; // Waze forgets the route on arrival: the last stretch stays then
  m.svg.innerHTML = (full.length > 1 ? '<path d="' + P(full) + '" fill="none" stroke="#2E8BFF" stroke-width="9" stroke-linecap="round" stroke-linejoin="round" opacity="0.9"></path>' : '') + riskPaths(m) +
    (LM.trail.length > 1 ? '<path d="' + P(LM.trail) + '" fill="none" stroke="#39FF6E" stroke-width="9" stroke-linecap="round" stroke-linejoin="round"></path>' : '') +
    (window.Marks ? Marks.svg(m, w, h) : '') + lastBit(m, full, lmDest(), 9) + (lmDest() ? destMark(m.p(lmDest().lat, lmDest().lng)[0], m.p(lmDest().lat, lmDest().lng)[1]) : e ? destMark(e[0], e[1]) : '');
  // The car; still outside the picture = at its edge, on the side it will come from.
  var c = m.p(H.pos[0], H.pos[1]), x = Math.max(44, Math.min(w - 44, c[0])), y = Math.max(60, Math.min(h - 90, c[1])), out = Math.abs(x - c[0]) + Math.abs(y - c[1]) > 60, car = $('lmCar');
  if (!out) { x = c[0]; y = c[1]; }
  if (H.pos[2] != null) LM.lb = H.pos[2];
  var a = out ? Math.atan2(c[0] - x, y - c[1]) * 180 / Math.PI : LM.lb;
  car.classList.toggle('out', out); car.style.display = 'block'; car.style.transform = 'translate(' + x.toFixed(1) + 'px,' + y.toFixed(1) + 'px)';
  car.querySelector('i').style.display = a == null ? 'none' : ''; car.querySelector('i').style.transform = 'rotate(' + (a || 0).toFixed(0) + 'deg)';
}

// ---------- Average speed: how it's counted (owner, 2026-12-22) ----------
// One small button on the map, "3.4 km · 24 km/h"; tapped, it says what each number can be (owner, 2026-12-23).
var AVG = [['drive', 'Driving', 'Without stops over 2 min and the slow first minutes'], ['roll', 'Wheels turning', 'Every stop left out, traffic lights too'], ['all', 'Everything', 'All the time since the start, stops included']];
var KMS = [['trip', 'This drive'], ['today', 'Today'], ['left', 'To go']], shown = { avg: 'drive', span: 0, km: 'trip' };
try { var sh = JSON.parse(localStorage.getItem('drvShown') || 'null') || { avg: localStorage.getItem('avg'), span: 0, km: 'trip' };
  if (AVG.some(function (a) { return a[0] === sh.avg; })) shown.avg = sh.avg; if (sh.span === 1) shown.span = 1; if (KMS.some(function (a) { return a[0] === sh.km; })) shown.km = sh.km; } catch (e) {}
function kmh(v) { return v == null ? '–' : Math.round(v) + ' km/h'; }
function kmT(v) { return v == null ? '–' : (v < 9.95 ? v.toFixed(1) : Math.round(v)) + ' km'; }
function segsKm(l) { return l.reduce(function (n, sg) { for (var i = 1; i < sg.pts.length; i++) n += metres(sg.pts[i - 1], sg.pts[i]); return n; }, 0) / 1000; }
var todayKm = { k: '', v: 0 };
function kmOf(what) {
  var t = H.trip || {}; if (what === 'left') return t.leftKm; if (what === 'trip') return t.drivenKm || 0;
  var k = DRV.p + ':' + DRV.t; if (todayKm.k !== k) todayKm = { k: k, v: segsKm(DRV.before) + segsKm(DRV.boot) + DRV.past.reduce(function (n, d) { return n + (d.age === 0 ? segsKm(d.segs) : 0); }, 0) };
  return Math.max(todayKm.v, t.drivenKm || 0);
}
function drawAvg(a) {
  setT('drvKm', kmT(kmOf(shown.km)) + (shown.km === 'left' ? ' to go' : '')); setT('drvAvg', kmh((a[shown.avg] || [])[shown.span]));
  if ($('avgPop').style.display === 'none') return;
  KMS.forEach(function (x) { setT('km_' + x[0], kmT(kmOf(x[0]))); });
  AVG.forEach(function (x) { var q = a[x[0]] || []; setT('avg_' + x[0], kmh(q[0])); setT('avg15_' + x[0], kmh(q[1])); });
}
function openAvg(on) {
  $('avgPop').style.display = on ? 'flex' : 'none'; $('drvBtn').classList.toggle('sel', on); if (!on) return;
  var cell = function (id, on, d) { return '<button class="avcell' + (on ? ' sel' : '') + '" ' + d + '><i id="' + id + '"></i></button>'; };
  $('avgPop').innerHTML = '<div class="avkm">' + KMS.map(function (x) { return '<button class="avcell km' + (x[0] === shown.km ? ' sel' : '') + '" data-km="' + x[0] + '"><small>' + x[1] + '</small><i id="km_' + x[0] + '"></i></button>'; }).join('') + '</div>' +
    '<div class="avhead"><b>Average speed</b><span>Drive</span><span>15 min</span></div>' + AVG.map(function (x) {
      return '<div class="avrow"><span class="tx"><b>' + x[1] + '</b><small>' + x[2] + '</small></span>' + cell('avg_' + x[0], x[0] === shown.avg && !shown.span, 'data-avg="' + x[0] + '" data-span="0"') + cell('avg15_' + x[0], x[0] === shown.avg && !!shown.span, 'data-avg="' + x[0] + '" data-span="1"') + '</div>'; }).join('') +
    '<div class="avage"><span><u style="background:#39FF6E"></u>Now</span>' + [[0, 'Today'], [1, 'Yesterday'], [3, '3 days'], [7, 'Week'], [14, '2 weeks'], [30, 'Month'], [90, 'Older']].map(function (x) { return '<span><u style="background:' + ageStyle(x[0]).color + '"></u>' + x[1] + '</span>'; }).join('') + '</div>';
  drawAvg(H.trip && H.trip.avgs || {}); fixGaps($('avgPop'));
}
$('avgPop').addEventListener('click', function (e) {
  var b = e.target.closest('button'); if (!b) return;
  if (b.hasAttribute('data-km')) shown.km = b.getAttribute('data-km'); else { shown.avg = b.getAttribute('data-avg'); shown.span = +b.getAttribute('data-span'); }
  try { localStorage.setItem('drvShown', JSON.stringify(shown)); } catch (x) {} openAvg(true);
});
$('drvBtn').addEventListener('click', function () { openAvg($('avgPop').style.display === 'none'); });

// ---------- Marks on the maps: plain and small (owner, 2026-12-22: "definitely not realistic icons") ----------
/** The car: a ring with a see-through middle and a small wedge showing where it's heading. */
function carMark(x, y, dir) {
  return '<g transform="translate(' + x.toFixed(1) + ' ' + y.toFixed(1) + ')">' + (dir == null ? '' : '<path transform="rotate(' + dir.toFixed(0) + ')" d="M0 -23l7 9q-7 -4 -14 0z" fill="#FFFFFF" stroke="#04060A" stroke-width="1.5"></path>') +
    '<circle r="11" fill="#2E8BFF" fill-opacity="0.28" stroke="#04060A" stroke-width="6"></circle><circle r="11" fill="none" stroke="#FFFFFF" stroke-width="3.5"></circle><circle r="2.5" fill="#FFFFFF"></circle></g>';
}
function startMark(x, y) { return '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="7" fill="#04060A" stroke="#E6ECF3" stroke-width="2.5"></circle>'; }
function destMark(x, y) { return '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="9" fill="#FF7A3D" stroke="#04060A" stroke-width="3"></circle>'; }
function svgLine(m, l) { return l.map(function (p, i) { var q = m.p(p[0], p[1]); return (i ? 'L' : 'M') + q[0].toFixed(1) + ' ' + q[1].toFixed(1); }).join(' '); }
/** What's left of the route, from the car on: cut where the car is beside it. Whole when the car is away from it. */
function routeLeft(line) {
  if (line.length < 2 || !H.pos) return line;
  var k = Math.cos(H.pos[0] * Math.PI / 180), best = 1e18, at = 0, foot = null;
  for (var i = 0; i < line.length - 1; i++) {
    var ax = (line[i][1] - H.pos[1]) * k, ay = line[i][0] - H.pos[0], dx = (line[i + 1][1] - line[i][1]) * k, dy = line[i + 1][0] - line[i][0], l2 = dx * dx + dy * dy;
    var u = l2 ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2)) : 0, d = Math.pow(ax + u * dx, 2) + Math.pow(ay + u * dy, 2);
    if (d < best) { best = d; at = i; foot = [line[i][0] + u * dy, line[i][1] + u * dx / k]; }
  }
  if (Math.sqrt(best) * 111320 > 250) return line;
  return [[H.pos[0], H.pos[1]], foot].concat(line.slice(at + 1));
}
/** The last bit from the road's end to the place itself: dotted, or the blue line seems to stop short. */
function lastBit(m, line, dest, w) {
  if (!dest || !line.length) return ''; var e = line[line.length - 1]; if (metres(e, [dest.lat, dest.lng]) < 12) return '';
  return '<path d="' + svgLine(m, [e, [dest.lat, dest.lng]]) + '" fill="none" stroke="#2E8BFF" stroke-width="' + w + '" stroke-linecap="round" stroke-dasharray="1 ' + (w * 2) + '"></path>';
}

/** What's hard with a caravan on our own navigation's route (nav.js); a hairpin is a dot from far away. */
function riskPaths(m) {
  if (!window.NavUI) return ''; // the first picture may come before nav.js
  return [false, true].map(function (red) {
    var d = NavUI.risks().filter(function (r) { return r.red === red; }).map(function (r) { return r.pts.map(function (p, i) { var q = m.p(p[0], p[1]); return (i ? 'L' : 'M') + q[0].toFixed(1) + ' ' + q[1].toFixed(1); }).join(''); }).join('');
    return d ? '<path d="' + d + '" fill="none" stroke="' + RISK[red ? 1 : 0] + '" stroke-width="11" stroke-linecap="round" stroke-linejoin="round"></path>' : '';
  }).join('');
}
function drawTravel(force) {
  var el = $('travelMap'); if (!el.clientWidth || !H.pos || S.page !== 0) return;
  loadDrives();
  // Redraw only when something moved (it's on screen all the time).
  var kz = LM || !travelView ? 17 : Math.min(17, travelView.z + 1); // half a pixel of the map as it's zoomed now
  var k = DRV.p + ':' + DRV.t + ':' + route.length + ':' + Math.round(lon2x(H.pos[1], kz)) + ':' + Math.round(lat2y(H.pos[0], kz)) + ':' + el.clientWidth + ':' + (H.height ? H.height.short : '') + ':' + (TV ? TV.z + ',' + Math.round(TV.cx) + ',' + Math.round(TV.cy) : '');
  if (LM && !window.Panels) return; // the first picture may come before panels.js
  if (!force && k === travelKey) return; travelKey = k;
  // Frame: this start's drive + the route left + the car.
  var pts = [[H.pos[0], H.pos[1]]].concat(route);
  DRV.boot.forEach(function (sg) { pts.push([sg.bb[0], sg.bb[2]], [sg.bb[1], sg.bb[3]]); });
  var minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
  pts.forEach(function (p) { minLa = Math.min(minLa, p[0]); maxLa = Math.max(maxLa, p[0]); minLo = Math.min(minLo, p[1]); maxLo = Math.max(maxLo, p[1]); });
  var z = pts.length > 1 ? 15 : 13;
  // Margins: the button with the numbers is at the bottom.
  while (z > 5 && (lon2x(maxLo, z) - lon2x(minLo, z) > el.clientWidth - 100 || lat2y(minLa, z) - lat2y(maxLa, z) > el.clientHeight - 130)) z--;
  var cx = (lon2x(minLo, z) + lon2x(maxLo, z)) / 2, cy = (lat2y(minLa, z) + lat2y(maxLa, z)) / 2 + 25;
  if (LM) {
    // Framed once (again only when the map's own size changes), then never moved.
    if (!LM.v || LM.w !== el.clientWidth) { LM.v = Panels.fitView(LM.line.length > 1 ? LM.line : [[H.pos[0], H.pos[1]]].concat(lmDest() ? [[lmDest().lat, lmDest().lng]] : []), el.clientWidth, el.clientHeight, 50, 80, 90, 17); LM.w = el.clientWidth; }
    z = LM.v.z; cx = LM.v.cx; cy = LM.v.cy;
  } else if (TV) { z = TV.z; cx = TV.cx; cy = TV.cy; }
  travelView = { z: z, cx: cx, cy: cy };
  var m = drawTiles(el, z, cx, cy), w = el.clientWidth, h = el.clientHeight;
  var ox = cx - w / 2, oy = cy - h / 2, n = Math.pow(2, z) * 256;
  m.ll = function (px, py) { var lo = (px + ox) / n * 360 - 180, yy = Math.PI - 2 * Math.PI * (py + oy) / n; return [180 / Math.PI * Math.atan(0.5 * (Math.exp(yy) - Math.exp(-yy))), lo]; };
  // History on a canvas under the svg.
  var cv = el.querySelector('canvas.trk');
  if (!cv) { cv = document.createElement('canvas'); cv.className = 'trk'; m.svg.parentNode.insertBefore(cv, m.svg); }
  // Only when the tiles were laid again or the history changed (the canvas stays aligned with the tiles).
  var ck = el.getAttribute('data-k') + '|' + DRV.p + ':' + DRV.t;
  if (cv.getAttribute('data-ck') !== ck) {
    cv.setAttribute('data-ck', ck);
    if (cv.width !== w || cv.height !== h) { cv.width = w; cv.height = h; }
    var ctx = cv.getContext('2d'); ctx.clearRect(0, 0, w, h);
    DRV.past.forEach(function (d) { var st = ageStyle(d.age); drawSegs(ctx, d.segs, m, w, h, st.color, st.width); }); // the oldest first, the newest on top
    var st0 = ageStyle(0); drawSegs(ctx, DRV.before, m, w, h, st0.color, st0.width);
    drawSegs(ctx, DRV.boot, m, w, h, '#39FF6E', 7);
    drawHikes(ctx, DRV.hikes, m, w, h, z);
  }
  if (LM) { lmDraw(el, m, z); return; }
  var c = m.p(H.pos[0], H.pos[1]);
  var lastBoot = DRV.boot.length ? DRV.boot[DRV.boot.length - 1].pts : null, tail = lastBoot ? m.p(lastBoot[lastBoot.length - 1][0], lastBoot[lastBoot.length - 1][1]) : null;
  var ahead = routeLeft(route), rd = ahead.length > 1 ? svgLine(m, ahead) : '', first = DRV.boot.length ? DRV.boot[0].pts[0] : route[0], fq = first && m.p(first[0], first[1]);
  var dest = H.trip && H.trip.dest, dq = dest ? m.p(dest.lat, dest.lng) : null;
  var hm = H.height && H.height.level === 2 ? m.p(H.height.lat, H.height.lng) : null;
  m.svg.innerHTML = (rd ? '<path d="' + rd + '" fill="none" stroke="#2E8BFF" stroke-width="6" stroke-linecap="round" stroke-linejoin="round" opacity="0.95"></path>' + lastBit(m, ahead, H.trip && H.trip.dest, 6) : '') + riskPaths(m) +
    // The last few seconds since the history was fetched: bright green up to the car.
    (tail && Math.abs(tail[0] - c[0]) + Math.abs(tail[1] - c[1]) < 400 ? '<path d="M' + tail[0].toFixed(1) + ' ' + tail[1].toFixed(1) + ' L' + c[0].toFixed(1) + ' ' + c[1].toFixed(1) + '" stroke="#39FF6E" stroke-width="7" stroke-linecap="round"></path>' : '') +
    (window.Marks ? Marks.svg(m, w, h) : '') + (fq ? startMark(fq[0], fq[1]) : '') + (dq ? destMark(dq[0], dq[1]) : '') +
    (hm ? heightMark(hm[0], hm[1], H.height) : '') +
    carMark(c[0], c[1], H.pos[2]);
}

// ---------- Sun page ----------
function drawSun() {
  var s = H.sun; if (!s) return;
  var X = function (t) { return Math.max(0, Math.min(600, (t - s.dayStart) / 86400000 * 600)); };
  var max = Math.max.apply(null, s.elev), min = Math.min.apply(null, s.elev);
  var Y = function (e) { return e >= 0 ? 150 - e / Math.max(max, 10) * 80 : 150 - e / Math.max(-min, 10) * 80; };
  var curve = s.elev.map(function (e, i) { return (i ? 'L' : 'M') + (i * 600 / 96).toFixed(1) + ' ' + Y(e).toFixed(1); }).join(' ');
  var now = Date.now(), nx = X(now);
  var ne = s.elev[Math.min(96, Math.round((now - s.dayStart) / 900000))];
  // With the tide under it the sun's chart is lower; both share the hours.
  var T = H.tide ? 56 : 0, B = H.tide ? 244 : 260;
  $('sunSvg').setAttribute('viewBox', '0 ' + T + ' 600 ' + (B - T));
  var h = '<rect width="600" height="260" fill="#09101A"></rect>';
  if (s.rise && s.set) h += '<rect x="' + X(s.rise) + '" y="0" width="' + (X(s.set) - X(s.rise)) + '" height="150" fill="rgba(242,196,107,0.08)"></rect>';
  h += '<path d="M0 150 H600" stroke="rgba(255,255,255,0.22)" stroke-width="2"></path><path d="M150 0 V260 M300 0 V260 M450 ' + T + ' V260" stroke="#152030" stroke-width="2"></path>';
  h += '<path d="' + curve + '" fill="none" stroke="#F2C46B" stroke-width="4" stroke-linecap="round"></path>';
  var ts = H.trip && H.trip.startedAt;
  if (ts && ts > s.dayStart) { var tx = X(ts); h += '<rect x="' + tx + '" y="0" width="' + Math.max(0, nx - tx) + '" height="260" fill="rgba(46,139,255,0.10)"></rect><path d="M' + tx + ' ' + T + ' V260" stroke="#9CC8FF" stroke-width="3"></path><path d="M' + (tx - 8) + ' ' + T + ' H' + (tx + 8) + ' L' + tx + ' ' + (T + 12) + 'Z" fill="#9CC8FF"></path>'; }
  var eta = H.trip && H.trip.eta;
  if (eta && eta > now && eta < s.dayStart + 86400000) { var ex = X(eta); h += '<rect x="' + nx + '" y="0" width="' + Math.max(0, ex - nx) + '" height="260" fill="rgba(46,139,255,0.10)"></rect><path d="M' + ex + ' ' + T + ' V260" stroke="#3DDC97" stroke-width="3"></path><path d="M' + (ex - 8) + ' ' + T + ' H' + (ex + 8) + ' L' + ex + ' ' + (T + 12) + 'Z" fill="#3DDC97"></path>'; }
  h += '<path d="M' + nx + ' ' + T + ' V260" stroke="rgba(230,236,243,0.6)" stroke-width="2" stroke-dasharray="6 6"></path><circle cx="' + nx + '" cy="' + Y(ne) + '" r="10" fill="#F2C46B" stroke="#04060A" stroke-width="3"></circle>';
  $('sunSvg').innerHTML = h;
  $('sRise').textContent = s.rise ? hhmm(s.rise) : (s.polar === 'day' ? 'Up all day' : '–');
  $('sSet').textContent = s.set ? hhmm(s.set) : (s.polar === 'night' ? 'Down all day' : '–');
  if (s.rise && s.set) { var mins = Math.round((s.set - s.rise) / 60000); $('sLight').textContent = Math.floor(mins / 60) + ' h ' + two(mins % 60); }
  $('sTrip').textContent = ts ? hhmm(ts) : '–';
  $('sEta').textContent = eta ? hhmm(eta) : '–';
  drawTide(X, nx, eta && eta > now && eta < s.dayStart + 86400000 ? X(eta) : null);
}

/** High and low tide today at the sea beach nearest to the destination (Tide.kt). Hidden when it's over 50 km away. */
function drawTide(X, nx, ex) {
  var t = H.tide; $('tideBox').style.display = t ? 'flex' : 'none'; if (!t) return;
  var now = Date.now(), max = Math.max.apply(null, t.lvl), min = Math.min.apply(null, t.lvl), mid = (max + min) / 2, half = Math.max((max - min) / 2, 0.3); // a small tide looks small
  var Y = function (m) { return 60 - (m - mid) / half * 42; };
  var curve = t.lvl.map(function (m, i) { return (i ? 'L' : 'M') + (i * 600 / 96).toFixed(1) + ' ' + Y(m).toFixed(1); }).join(' ');
  var h = '<rect width="600" height="120" fill="#09101A"></rect><path d="M150 0 V120 M300 0 V120 M450 0 V120" stroke="#152030" stroke-width="2"></path>' +
    '<path d="' + curve + ' L600 120 L0 120Z" fill="rgba(79,195,247,0.16)"></path><path d="' + curve + '" fill="none" stroke="#4FC3F7" stroke-width="4" stroke-linecap="round"></path>';
  if (ex !== null) h += '<path d="M' + ex + ' 0 V120" stroke="#3DDC97" stroke-width="3"></path>';
  h += '<path d="M' + nx + ' 0 V120" stroke="rgba(230,236,243,0.6)" stroke-width="2" stroke-dasharray="6 6"></path>';
  t.ext.forEach(function (e) {
    if (e[0] >= t.dayStart + 86400000) return;
    h += '<text x="' + Math.max(34, Math.min(566, X(e[0]))) + '" y="' + (Y(e[1]) + (e[2] ? 32 : -14)) + '" text-anchor="middle" font-size="22" font-weight="600" fill="#E6ECF3" stroke="#09101A" stroke-width="5" paint-order="stroke">' + hhmm(e[0]) + '</text>';
  });
  h += '<circle cx="' + nx + '" cy="' + Y(t.lvl[Math.max(0, Math.min(96, Math.round((now - t.dayStart) / 900000)))]) + '" r="9" fill="#4FC3F7" stroke="#04060A" stroke-width="3"></circle>';
  $('tideSvg').innerHTML = h;
  $('tideAt').textContent = t.beach || 'Nearest beach';
  $('tideKm').textContent = ', ' + (t.km < 10 ? t.km : Math.round(t.km)) + ' km';
  var next = t.ext.filter(function (e) { return e[0] > now; })[0];
  $('tideNext').textContent = next ? (next[2] ? 'High ' : 'Low ') + hhmm(next[0]) + ' · ' + (max - min).toFixed(1) + ' m' : '';
}

// ---------- Panels over the widget pages ----------
var PANELS = {}; // name → { title, tools(), render(body) } — Apps here; Bookmarks, Explore, Video, What's here in panels.js
function openPanel(name) {
  var p = PANELS[name];
  var prev = PANELS[S.panel];
  if (prev && S.panel !== name && prev.leave) prev.leave();
  S.rail = name; S.panel = name; buildRail();
  if (!p) { closePanel(); return; }
  if (p.enter) p.enter();
  $('panel').style.display = 'flex'; document.body.classList.add('haspanel');
  renderPanel();
}
function renderPanel() {
  var p = PANELS[S.panel]; if (!p) return;
  $('panelTitle').textContent = p.title || S.panel;
  $('panelTools').innerHTML = p.tools ? p.tools() : '';
  if ($('panelBody').getAttribute('data-for') !== S.panel) { $('panelBody').innerHTML = ''; $('panelBody').setAttribute('data-for', S.panel); }
  p.render($('panelBody'));
  fixGaps($('panel'));
}
function closePanel() {
  var p = PANELS[S.panel];
  if (p && p.leave) p.leave();
  S.panel = null; S.rail = 'Home'; buildRail(); $('panel').style.display = 'none'; document.body.classList.remove('haspanel');
}
$('panelClose').onclick = closePanel;
$('panelTools').addEventListener('click', function (e) { var p = PANELS[S.panel]; if (p && p.onTool) p.onTool(e); });
$('panelBody').addEventListener('click', function (e) { var p = PANELS[S.panel]; if (p && p.onClick) p.onClick(e); });
/** The car's home button (owner, 2026-12-26): every extra view closes — a place card, a panel, the Home menu, a map pin's
    card, a status page like Wi-Fi — and the second screen shows its map again. */
window.homeKey = function () {
  try { if (window.Panels && Panels.closePlace) Panels.closePlace(); } catch (e) {}
  try { if (window.HomeMenu && HomeMenu.open()) HomeMenu.close(); } catch (e) {}
  try { if (window.Marks && Marks.hide) Marks.hide(); } catch (e) {}
  pickRail('Home'); if (S.page !== 0) scrollToPage(0);
};
window.hostBack = function () { if (window.Panels && Panels.closePlace && Panels.closePlace()) return true; if (S.panel) closePanel(); else if (S.page) scrollToPage(S.back && S.back !== S.page ? S.back : 0); return true; };

// Apps: every app on the unit, with an edit mode to hide and reorder (SPEC §2, §4).
var apps = null, appsVer = -1, appOrder = [], appHidden = [];
try { var ao = JSON.parse(localStorage.getItem('apps') || '{}'); appOrder = ao.order || []; appHidden = ao.hidden || []; } catch (e) {}
function saveApps() { try { localStorage.setItem('apps', JSON.stringify({ order: appOrder, hidden: appHidden })); } catch (e) {} }
function appList() {
  if (!apps) {
    try { apps = Host ? JSON.parse(Host.apps()) : []; } catch (e) { apps = []; }
    // Settings is one of the apps (SPEC §2): all of Car home's settings live there.
    apps.unshift({ pkg: 'carhome', cls: 'settings', name: 'Car home settings', builtin: 'Settings' }, { pkg: 'carhome', cls: 'tests', name: 'Tests and tools', builtin: 'Tests' }, { pkg: 'carhome', cls: 'updates', name: 'Updates and restart', builtin: 'Updates' }, { pkg: 'carhome', cls: 'car', name: 'Car', builtin: 'Car' });
  }
  var byPkg = {}; apps.forEach(function (a) { byPkg[a.pkg + '/' + a.cls] = a; });
  var keys = appOrder.filter(function (k) { return byPkg[k]; });
  apps.forEach(function (a) { var k = a.pkg + '/' + a.cls; if (keys.indexOf(k) < 0) keys.push(k); });
  appOrder = keys;
  return keys.map(function (k) { return byPkg[k]; });
}
PANELS.Apps = {
  title: 'Apps',
  enter: function () { var v = Host && Host.appsVer ? Host.appsVer() : 0; if (v !== appsVer) { apps = null; appsVer = v; } },
  tools: function () { return '<button class="chip" data-t="dock">Old Dock</button><button class="chip" data-t="edit" style="border-color:' + (S.appsEdit ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">' + (S.appsEdit ? 'Done' : 'Edit') + '</button>'; },
  onTool: function (e) {
    var b = e.target.closest('[data-t]'); if (!b) return;
    if (b.getAttribute('data-t') === 'dock') { if (Host) Host.openDock(); return; }
    S.appsEdit = !S.appsEdit; renderPanel();
  },
  render: function (body) {
    var list = appList().filter(function (a) { return S.appsEdit || appHidden.indexOf(a.pkg + '/' + a.cls) < 0; });
    var pri = H.zone ? H.zone.pkg : '';
    body.innerHTML = '<div class="appgrid">' + list.map(function (a) {
      var k = a.pkg + '/' + a.cls, hid = appHidden.indexOf(k) >= 0;
      return '<div class="appt' + (a.pkg === pri ? ' pri' : '') + (hid ? ' hid' : '') + (a.frozen ? ' cold' : '') + (S.appsEdit ? ' edit' : '') + '" data-k="' + esc(k) + '">' +
        '<button class="open" data-a="open" aria-label="Open ' + esc(a.name) + '">' + (a.icon ? '<img alt="" src="' + a.icon + '">' : '<span class="mono96" style="width:56px;height:56px;border-radius:15px;font-size:28px;background:#8D9AAB">' + esc(a.name.charAt(0)) + '</span>') + '<span class="nm ell">' + (a.frozen ? '❄ ' : '') + esc(a.name) + '</span></button>' +
        (S.appsEdit ? '<div class="ed"><button data-a="left" aria-label="Move ' + esc(a.name) + ' earlier">◀</button><button class="h" data-a="hide">' + (hid ? 'Show' : 'Hide') + '</button><button data-a="right" aria-label="Move ' + esc(a.name) + ' later">▶</button></div>' : '') +
        '</div>';
    }).join('') + '</div>';
    if (!list.length) body.innerHTML = '<div class="empty">No apps found.</div>';
  },
  onClick: function (e) {
    var b = e.target.closest('[data-a]'); if (!b) return;
    var k = b.closest('[data-k]').getAttribute('data-k'), act = b.getAttribute('data-a');
    if (act === 'open') {
      if (S.appsEdit) return;
      var a = apps.filter(function (x) { return x.pkg + '/' + x.cls === k; })[0]; if (!a || !Host) return;
      openApp(a);
      return;
    }
    if (act === 'hide') { var i = appHidden.indexOf(k); if (i >= 0) appHidden.splice(i, 1); else appHidden.push(k); }
    if (act === 'left' || act === 'right') {
      var j = appOrder.indexOf(k), t = j + (act === 'left' ? -1 : 1);
      if (t >= 0 && t < appOrder.length) { appOrder[j] = appOrder[t]; appOrder[t] = k; }
    }
    saveApps(); renderPanel();
  }
};
/** Nav apps replace the primary app; YouTube opens Video; anything else opens normally. */
function openApp(a) {
  if (a.builtin) { openPanel(a.builtin); return; }
  if (a.nav) { setPrimary(a.pkg); closePanel(); return; }
  if (a.pkg === 'com.google.android.youtube' && PANELS.Video) { openPanel('Video'); return; }
  Host.openApp(a.pkg, a.cls);
}
function setPrimary(pkg) {
  var r = $('priHole').getBoundingClientRect();
  lastZone = '';
  if (Host) Host.setPrimary(pkg, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1);
}

// ---------- Wi-Fi icon and the "your phone is needed" pop-up (owner, 2026-12-26) ----------
var WFB = { phone: '!', joining: '…', fixing: 'BT', you: 'BT', paused: '❚❚', searching: '?' }, wfHideUntil = 0, wfYouSince = 0, wfLast = null;
function wifiLook(w) {
  var st = w.state || 'unknown', why = w.why || '';
  Array.prototype.forEach.call(document.querySelectorAll('.wifiIcon'), function (el) {
    el.classList.add('wf'); ['ok', 'issues', 'down', 'off', 'unknown'].forEach(function (k) { el.classList.toggle(k, k === st); });
    setBars(el, st === 'down' ? 1 : st === 'issues' ? 2 : st === 'ok' ? 3 : 0);
    if (st === 'down' || st === 'issues') { el.classList.remove('lit1', 'lit2'); el.classList.add('lit3'); } // every bar in the state's colour
  });
  var b = $('wifiBtn'); ['ok', 'issues', 'down', 'off', 'unknown'].forEach(function (k) { b.classList.toggle('st-' + k, k === st); });
  var badge = b.querySelector('.wfbadge'); if (!badge) { badge = document.createElement('span'); badge.className = 'wfbadge'; b.appendChild(badge); }
  var bt = st === 'down' ? WFB[why] || '' : ''; badge.style.display = bt ? 'block' : 'none';
  if (badge.textContent !== bt) badge.textContent = bt; badge.className = 'wfbadge ' + why;
  setA('wifiBtn', 'aria-label', 'Wi-Fi: ' + (w.text || w.label || '') + '. Tap for networks and fixing');
  // The pop-up: the phone has to be touched. Only while Wi-Fi is down, after 10 s of it, not again for 30 min after Hide.
  // The pop-up never opens by itself any more (owner, 2026-12-28): only when the Wi-Fi button is tapped while the phone
  // has to be touched. While it's open its text stays current; it closes when that's no longer needed.
  wfLast = w;
  var you = st === 'down' && why === 'you';
  var show = you && $('wfAlert').style.display === 'flex';
  if (show) setT('wfAlertWhy', w.text + (w.downS > 0 ? ' No internet for ' + (w.downS < 120 ? w.downS + ' s.' : Math.round(w.downS / 60) + ' min.') : ''));
  $('wfAlert').style.display = show ? 'flex' : 'none';
  if (show) popsOffHole();
}
$('wfAlertHide').onclick = function () { $('wfAlert').style.display = 'none'; };
$('wfAlertTry').onclick = function () { wfYouSince = Date.now(); $('wfAlert').style.display = 'none'; if (Host && Host.wifiDo) Host.wifiDo('kick'); };

// ---------- Live state from the app ----------
function setBars(el, n) { [1, 2, 3].forEach(function (k) { el.classList.toggle('lit' + k, k === n); }); }
window.onHost = function (json) {
  try { H = JSON.parse(json); } catch (e) { return; }
  if (H.path) path = H.path;
  if (H.route) { wazeRoute = [H.route, H.routeEnd || null]; if (!navLine) { route = H.route; routeEnd = wazeRoute[1]; travelKey = ''; }
    if (LM && LM.line.length < 2 && route.length > 1) { LM.line = lmLine(); LM.v = null; } } // Last 5 km opened before the route was there
  // Backup navigation: this map goes where that goes, not where Waze was going.
  var n = H.nav || {};
  if (n.on && n.line) { navLine = route = routeEnd = n.line; travelKey = ''; if (LM) LM.line = lmLine(); }
  else if (navLine && !n.on) { navLine = null; route = wazeRoute[0]; routeEnd = wazeRoute[1]; travelKey = ''; }
  if (navLine && H.trip) { H.trip.dest = { lat: n.dest[0], lng: n.dest[1], title: n.to }; if (n.left != null) { H.trip.leftKm = n.left / 1000; H.trip.eta = Date.now() + n.leftS * 1000; } }
  lmTick();
  var w = H.wifi || {}, g = H.gps || {};
  wifiLook(w);
  Array.prototype.forEach.call(document.querySelectorAll('.gpsIcon'), function (el) { setBars(el, g.bars || 0); });
  $('gpsBtn').classList.toggle('weak', (g.bars || 0) <= 1);
  setA('gpsBtn', 'aria-label', 'GPS: ' + (g.label || '') + '. Tap to open GPS and start fixing');
  setT('gpsWord', g.word || '–');
  if (S.page !== 6) setT('gpsDetail', g.detail || 'Reception as measured by Car home');
  var dock = H.dock || {};
  var noDock = !dock.reachable ? "Car home's background part isn't answering, so no reception data and no fixing. It is started again by itself." : (!dock.running ? 'The background part is starting, not ready yet.' : '');
  if (noDock) { setT('gpsFixHead', 'Not reachable'); setT('gpsFixText', noDock); } // else gps.js fills it
  var v = H.vol || { cur: 0, max: 1 };
  setT('volShort', v.cur); setT('volVal', v.cur + ' / ' + v.max); setS('volBar', 'width', Math.round(v.cur / v.max * 100) + '%');
  if (H.weather) {
    setT('wxShort', H.weather.short); setA('wxIcon', 'd', WX[H.weather.icon] || WX.cloud);
    setA($('wxIcon').parentNode, 'stroke', WXC[H.weather.icon] || '#B6C1CE');
    setA('wxBtn', 'aria-label', (H.weather.where === 'destination' ? 'Weather at the destination, from arrival: ' : 'Weather here, next 3 hours: ') + H.weather.note + '. Tap for the weather map');
  }
  var t = H.trip || {};
  drawAvg(t.avgs || {});
  // Long press on Home: blink while the primary app restarts.
  var rs = H.restart || {}, home = document.querySelector('[data-rail="Home"]');
  if (home) { home.classList.toggle('restart', !!rs.active); var lab = home.querySelector('span'); if (lab) setT(lab, rs.active ? 'Restart ' + rs.secs + 's' : 'Home'); }
  // Primary zone: see-through when the app's window is there, else a card to open it.
  var z = H.zone || {}, placed = (z.method || '').indexOf('freeform') === 0 || (z.method || '').indexOf('embedded') === 0;
  $('priCard').style.display = placed ? 'none' : 'flex';
  setT('priName', z.name || 'Waze');
  setT('priMono', (z.name || 'W').charAt(0));
  setT('priHow', z.method || '');
  if (!S.page) drawTravel();
  if (S.page === 6 && window.GpsUI) GpsUI.poll();
  if (window.ClockUI) ClockUI.onHost();
  if (S.page === 5 && window.WifiUI) WifiUI.poll();
  if (S.page === 4 && window.Wx) Wx.poll();
  if (window.Radio) Radio.onHost(H);
  if (window.SoundUI) SoundUI.onHost(H);
  // Much higher ground with worse weather ahead: on the pill, instead of the usual when there's no room for both.
  var hi = H.height, pill = $('wxBtn'), warn = !!hi && hi.level === 2, tight = 1784 - curW() < 800;
  pill.classList.toggle('warn', warn); pill.classList.toggle('tight', tight); document.querySelector('#second .statusbar').classList.toggle('tight', tight);
  $('wxPillHigh').style.display = warn ? 'flex' : 'none';
  if (warn) { var ht = '<svg width="28" height="28" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="' + PEAK + '"></path></svg>' + hi.short; if ($('wxPillHigh').getAttribute('data-t') !== ht) { setA('wxPillHigh', 'data-t', ht); $('wxPillHigh').innerHTML = ht; } }
  offlineAsk();
  if (window.NavUI) NavUI.onHost(H.nav);
  if (window.LoadUI) LoadUI.onHost(H.load);
  if (window.Panels) Panels.onHost(H);
};

// The offline map for here is missing and the car isn't on Starlink: ask once (an answer holds: yes 3 h, no a day).
var offHide = 0;
function offlineAsk() {
  var o = H.offline, el = $('offAsk'), on = !!o && o.act === 'ask' && Date.now() > offHide, k = on ? o.need.join() + o.needMb : '';
  if (el.getAttribute('data-k') === k) return; el.setAttribute('data-k', k); el.style.display = on ? 'flex' : 'none'; if (!on) return;
  el.innerHTML = '<span class="t">Download the offline map?</span><span class="i">' + esc(o.need.slice(0, 3).join(' + ') + (o.need.length > 3 ? ' + ' + (o.need.length - 3) + ' more' : '')) + ' · <b style="color:#F2C46B">' + o.needMb + ' MB of iPhone data</b>. The maps then work without signal. On Starlink it downloads by itself.</span><div class="b"><button class="chip" data-a="0">Wait for Starlink</button><button class="chip go" data-a="1">Download now</button></div>';
  fixGaps(el);
}
$('offAsk').addEventListener('click', function (e) { var b = e.target.closest('[data-a]'); if (!b) return; offHide = Date.now() + 20000; $('offAsk').style.display = 'none'; $('offAsk').setAttribute('data-k', ''); if (Host) Host.offlineAnswer(b.getAttribute('data-a') === '1'); });

function d0(j) { try { return JSON.parse(j); } catch (e) { return null; } }
// Dock data asked for with Host.dockLoad(name).
window.onDock = function (name, json) {
  if (name === 'ownApps') { UpdatesUI.onData(d0(json)); return; }
  if (name === 'tasks') { LoadUI.onTasks(json); return; }
  var d = null; try { d = JSON.parse(json); } catch (e) {}
  if (name === 'gps' && window.GpsUI) GpsUI.onData(d);
  if (name === 'wifi' && window.WifiUI) WifiUI.onData(d);
  if (name === 'packs' && window.Panels) Panels.onPacks(d);
};

// ---------- Start ----------
buildRail(); scrollToPage(0, true); tickClock(); fixGaps(); fit();
setTimeout(function () { layout(true); }, 300); // after fonts and the first real size
