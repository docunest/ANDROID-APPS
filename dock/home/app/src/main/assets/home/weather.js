/* Weather page (owner, 2026-12-22): the map fills the page. 500 km across with the route on it; a tap on the
   car or the destination goes there, 50 km across, another tap back. The next 5 hours play in a loop. The ticks are
   24 hours: drag the white one to any hour, at the end they move on (14 days); holding play and sliding picks a day. Layers: Rain (mm/h), Wind (km/h, arrows blow
   that way), Clouds (with temperatures), live Radar (RainViewer). Ticks and layer buttons are dim and pulse until
   their forecast is there; what's loaded keeps showing meanwhile. "3 days" = the chart over the map: temperature,
   rain and wind for the destination, the car, or a pin (hold the map to drop one, then drag it), with five weather
   services against each other. Map: Open-Meteo, a grid a bit larger than the view with each point's height. */
'use strict';
var Wx = (function () {
  var layer = 'rain', D = null, asked = '', askedAt = 0, waitTo = 0, why = '', radar = { url: null, at: 0, t: 0 };
  var V = null, focus = '';                       // the view {z, lat, lon}; what it's focused on: here | dest | high
  var T = 0, start = 0, playing = true, rest = 0; // hours since today's midnight: shown, where the loop starts
  var m = null, cv = null, pos = [], marks = [], drawn = '';
  var DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'], LAST = 14 * 24 - 1, LOOP = 6, TICKS = 24;
  var W0 = 0, slid = null; // the hour of the first tick; the finger on the ticks
  var LAYERS = [
    ['rain', 'Rain', 'M12 3c4 5 6 8 6 11a6 6 0 0 1-12 0c0-3 2-6 6-11z'],
    ['wind', 'Wind', 'M3 9h11a3 3 0 1 0-3-3 M3 14h15a3 3 0 1 1-3 3 M3 19h7'],
    ['cloud', 'Clouds', 'M7 18a4 4 0 1 1 .9-7.9A6 6 0 0 1 19 11a3.5 3.5 0 0 1 0 7H7'],
    ['radar', 'Radar', 'M12 12l6-6 M12 3a9 9 0 1 0 9 9 M12 7.5a4.500 4.500 0 1 0 4.500 4.500']
  ];
  var TEXTP = 'M4 4v16h16 M7 14l4-5 4 3 5-7';
  var card12 = true, tab = 'd3', sel = '', P = null, X = {}, xAsked = '', xAt = 0; // the chart: open, which span; chosen place; the pin; forecasts by place
  var XS = {}, sAsked = '', sAt = 0, src = 0; // the services compared, by place; the one shown (0 = ours)
  try { var kept = JSON.parse(localStorage.getItem('wx') || '{}'); if (kept.card === false) card12 = false; if (/^(h12|d3|d7|d14)$/.test(kept.tab)) tab = kept.tab; } catch (e) {}
  var TABS = [['h12', '12 h'], ['d3', '3 days'], ['d7', '7 days'], ['d14', '14 days']];
  var PLAYP = 'M7 4v16l13-8z', PAUSEP = 'M6 5h4v14H6z M14 5h4v14h-4z';

  // ---- Where ----
  function zoomFor(km, lat) { return Math.log(156543.03 * Math.cos(lat * Math.PI / 180) * $('wxMap').clientWidth / (km * 1000)) / Math.LN2; }
  function dest() { return H.trip && H.trip.dest; }
  function kmTo(a, b) { var x = (b[1] - a[1]) * Math.cos((a[0] + b[0]) * Math.PI / 360), y = b[0] - a[0]; return Math.sqrt(x * x + y * y) * 111.2; }
  /** 500 km across: the car, and the destination too if it fits; else the car with more room on the way there. */
  function overview() {
    if (!H.pos) return;
    var c = [H.pos[0], H.pos[1]], d = dest();
    if (d) { var km = kmTo(c, [d.lat, d.lng]), f = km < 260 ? 0.5 : 130 / km; c = [c[0] + (d.lat - c[0]) * f, c[1] + (d.lng - c[1]) * f]; }
    V = { z: zoomFor(500, c[0]), lat: c[0], lon: c[1] }; focus = '';
  }
  function goTo(what) {
    var d = dest(), p = what === 'here' ? H.pos : what === 'dest' ? d && [d.lat, d.lng] : H.height && [H.height.lat, H.height.lng];
    if (!p) return;
    if (what !== 'high') sel = what;
    if (card12) { place(); askText(); return; } // with the card open a tap chooses its place, the map stays
    if (focus === what) overview(); else { V = { z: zoomFor(50, p[0]), lat: p[0], lon: p[1] }; focus = what; }
    place(); ask();
  }
  function span() {
    var el = $('wxMap'), n = Math.pow(2, V.z) * 256, y = lat2y(V.lat, V.z), h = el.clientHeight;
    var la = function (py) { return worldToLatLng(0, py, V.z)[0]; };
    var top = la(y - h / 2), bot = la(y + h / 2);
    return { lat: (top + bot) / 2, spanLat: top - bot, spanLon: el.clientWidth / n * 360, // Every point counts against Open-Meteo's free limits (600 a minute): ~90 are plenty for smooth shading.
      cols: Math.max(6, Math.min(14, Math.round(el.clientWidth / 78))), rows: Math.max(4, Math.min(10, Math.round(h / 78))) };
  }

  // ---- The forecast ----
  function idx() { return D ? T + Math.round((midnight() - D.mid) / 3600000) : -1; }
  /** The hour [t] is loaded, for the place the map shows. */
  function loaded(t) {
    var i = D ? t + Math.round((midnight() - D.mid) / 3600000) : -1;
    return !!D && !!V && i >= 0 && i < D.hours && Math.abs(V.lat - D.lat) < D.spanLat / 2 && Math.abs(V.lon - D.lon) < D.spanLon / 2;
  }
  function has() { return loaded(T); }
  /** Still good for this view: a small move or zoom doesn't ask again (the free limit counts every point). */
  function covers(s) {
    if (!D || Date.now() - D.got > 3600000 || D.mid !== midnight()) return false;
    var ew = s.spanLon * 0.06, eh = s.spanLat * 0.06, near = function (c, span, dc, dspan, e) { return c - span / 2 >= dc - dspan / 2 - e && c + span / 2 <= dc + dspan / 2 + e; };
    return near(s.lat, s.spanLat, D.lat, D.spanLat, eh) && near(V.lon, s.spanLon, D.lon, D.spanLon, ew) && D.spanLon < s.spanLon * 2.4;
  }
  function ask() {
    if (!V || !Host || layer === 'radar' || !$('wxMap').clientWidth || Date.now() < waitTo) return;
    var s = span(), days = T >= 60 || (hold && hold.open) ? 14 : 3; // three days are here sooner; the rest when it's looked at
    if (covers(s) && D.hours >= days * 24 - 1) return;
    var key = s.lat.toFixed(3) + ',' + V.lon.toFixed(3) + ',' + V.z.toFixed(2) + ',' + days + ',' + s.cols + 'x' + s.rows;
    if (key === asked && Date.now() - askedAt < 40000) return;
    asked = key; askedAt = Date.now(); why = '';
    Host.weatherLoad(s.lat, V.lon, s.spanLat * 1.25, s.spanLon * 1.25, s.cols, s.rows, days, key);
    clock();
  }
  function askSoon() { clearTimeout(askT); askT = setTimeout(ask, 400); }
  function wait(ms) { return ms >= 90000 ? Math.round(ms / 60000) + ' min' : Math.max(1, Math.round(ms / 1000)) + ' s'; }

  // ---- Colours ----
  function mix(stops, v) { // stops: [[value, r, g, b, a], …]
    if (v <= stops[0][0]) return stops[0].slice(1);
    for (var i = 1; i < stops.length; i++) if (v <= stops[i][0]) {
      var a = stops[i - 1], b = stops[i], t = (v - a[0]) / (b[0] - a[0]);
      return [0, 1, 2, 3].map(function (k) { return a[k + 1] + (b[k + 1] - a[k + 1]) * t; });
    }
    return stops[stops.length - 1].slice(1);
  }
  var RAIN = [[0.05, 80, 160, 255, 0], [0.2, 90, 170, 255, 0.35], [1, 46, 139, 255, 0.55], [3, 30, 80, 235, 0.7], [8, 170, 70, 225, 0.75], [20, 242, 80, 80, 0.8]];
  var WIND = [[0, 61, 220, 151, 0.05], [15, 61, 220, 151, 0.2], [30, 242, 196, 107, 0.35], [50, 255, 138, 61, 0.45], [75, 255, 80, 80, 0.55]];
  function cloudRGBA(c) { // clear = soft sun, overcast = grey
    return c < 30 ? [242, 196, 107, 0.28 * (1 - c / 30)] : [150, 162, 178, 0.12 + (c - 30) / 70 * 0.48];
  }
  function legend() {
    var sw = function (rgba, label) { return '<span><i class="sw" style="background:rgba(' + rgba.slice(0, 3).map(Math.round).join(',') + ',' + Math.max(0.35, rgba[3]) + ')"></i>' + label + '</span>'; };
    $('wxLegend').innerHTML = layer === 'rain' ? sw(mix(RAIN, 0.3), 'light') + sw(mix(RAIN, 1.5), 'rain') + sw(mix(RAIN, 5), 'heavy') + sw(mix(RAIN, 15), 'storm')
      : layer === 'wind' ? sw(mix(WIND, 10), '<15') + sw(mix(WIND, 30), '30') + sw(mix(WIND, 50), '50') + sw(mix(WIND, 75), '75+ km/h')
      : layer === 'cloud' ? sw(cloudRGBA(0), 'sunny') + sw(cloudRGBA(55), 'cloudy') + sw(cloudRGBA(100), 'overcast')
      : '<span>Rain now, seen by radar</span>';
    fixGaps($('wxLegend'));
  }

  // ---- Drawing: place() when the view or the data changes, frame() for every hour ----
  function outline(s) { return ' stroke="#04060A" stroke-width="' + s + '" paint-order="stroke"'; }
  function place() {
    var el = $('wxMap'); $('wxPage').classList.toggle('small', el.clientWidth < 760);
    if (!V) { el.innerHTML = '<div class="empty">Waiting for the car\'s position…</div>'; el.removeAttribute('data-k'); return; }
    if (layer === 'radar' && Date.now() - radar.at > 5 * 60000) {
      radar.at = Date.now();
      fetch('https://api.rainviewer.com/public/weather-maps.json').then(function (r) { return r.json(); }).then(function (j) {
        var f = j.radar.past[j.radar.past.length - 1]; radar.t = f.time * 1000;
        radar.url = j.host + f.path + '/256/{z}/{x}/{y}/2/1_1.png'; place();
      }).catch(function () { radar.at = Date.now() - 4 * 60000; });
    }
    var w = el.clientWidth, h = el.clientHeight;
    m = drawTiles(el, V.z, lon2x(V.lon, V.z), lat2y(V.lat, V.z), layer === 'radar' && radar.url ? radar.url : '');
    // Route, places and heights: they stay while the hours play.
    var s = '', path = '';
    if (route.length > 1 && dest()) {
      var lx = -1e9, ly = -1e9;
      route.forEach(function (p, i) { var q = m.p(p[0], p[1]); if (i && i < route.length - 1 && Math.abs(q[0] - lx) + Math.abs(q[1] - ly) < 3) return; path += (path ? 'L' : 'M') + q[0].toFixed(1) + ' ' + q[1].toFixed(1); lx = q[0]; ly = q[1]; });
      s += '<path d="' + path + '" fill="none" stroke="#04060A" stroke-width="9" stroke-linejoin="round" opacity="0.5"></path><path d="' + path + '" fill="none" stroke="#2E8BFF" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"></path>';
    }
    marks = [];
    var d = dest(), hi = H.height;
    // Zoomed out it would sit on the car or the destination: the card above says it already.
    var near = function (p, q) { return !!q && Math.abs(p[0] - q[0]) < 110 && Math.abs(p[1] - 30 - q[1]) < 60; };
    if (hi) { var hp = m.p(hi.lat, hi.lng); if (!near(hp, H.pos && m.p(H.pos[0], H.pos[1])) && !near(hp, d && m.p(d.lat, d.lng)) && hp[0] > 0 && hp[0] < w && hp[1] > 130 && hp[1] < h) { s += heightMark(hp[0], hp[1], hi); marks.push({ x: hp[0], y: hp[1] - 25, what: 'high' }); } }
    if (d) s += mark(m.p(d.lat, d.lng), 'dest', w, h);
    if (H.pos) s += mark(m.p(H.pos[0], H.pos[1]), 'here', w, h);
    if (P) { var pp = m.p(P[0], P[1]); s += pinSvg(pp[0], pp[1]); marks.push({ x: pp[0], y: pp[1] - 35, what: 'pin' }); }
    m.svg.innerHTML = '<g class="hours"></g><g>' + s + '</g>';
    // The grid sits where it was asked for, also under a moved or zoomed map until the new one arrives.
    cv = null; pos = [];
    if (D && D.cells) {
      var a = m.p(D.lat + D.spanLat / 2, D.lon - D.spanLon / 2), b = m.p(D.lat - D.spanLat / 2, D.lon + D.spanLon / 2);
      cv = el.querySelector('canvas');
      if (!cv) { cv = document.createElement('canvas'); cv.className = 'wxcanvas'; m.svg.parentNode.insertBefore(cv, m.svg); }
      cv.width = D.cols; cv.height = D.rows;
      cv.style.left = a[0] + 'px'; cv.style.top = a[1] + 'px'; cv.style.width = (b[0] - a[0]) + 'px'; cv.style.height = (b[1] - a[1]) + 'px';
      var cw = (b[0] - a[0]) / D.cols, ch = (b[1] - a[1]) / D.rows;
      D.cells.forEach(function (c, i) { var col = i % D.cols, row = Math.floor(i / D.cols); pos.push([a[0] + (col + 0.5) * cw, a[1] + (row + 0.5) * ch, col, row]); });
      D.cw = cw; D.ch = ch;
      var es = D.cells.map(function (c) { return c.elev || 0; });
      D.hilly = D.spanLon * 111 * Math.cos(D.lat * Math.PI / 180) < 160 && Math.max.apply(null, es) - Math.min.apply(null, es) >= 300;
    } else { var old = el.querySelector('canvas'); if (old) old.parentNode.removeChild(old); }
    card(); frame();
  }
  /** The car or the destination, both to tap; at the edge with an arrow when it's outside. */
  function mark(p, what, w, h) {
    var top = 40, bot = h - foot(), x = Math.max(36, Math.min(w - 36, p[0])), y = Math.max(top, Math.min(bot, p[1]));
    var out = p[0] < 0 || p[0] > w || p[1] < 0 || p[1] > h, s = '';
    if (out && x > w - 110 && y < 250) y = 250; // not under Close and + −
    if (out && x < w - 110 && y < 110 && H.height) y = 110; // nor under the height card
    if (!out) { x = p[0]; y = p[1]; }
    if (out) { var ang = Math.atan2(p[1] - y, p[0] - x) * 180 / Math.PI; s += '<path transform="translate(' + x + ' ' + y + ') rotate(' + ang.toFixed(0) + ')" d="M20 -9l13 9l-13 9z" fill="#E6ECF3"></path>'; }
    marks.push({ x: x, y: y, what: what });
    if (what === 'here') s += '<circle cx="' + x + '" cy="' + y + '" r="19" fill="#2E8BFF" opacity="0.3"></circle><circle cx="' + x + '" cy="' + y + '" r="10" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="5"></circle>';
    else s += '<circle cx="' + x + '" cy="' + y + '" r="11" fill="#04060A" stroke="#3DDC97" stroke-width="5"></circle>';
    if (card12 && where() === what) s += '<circle cx="' + x + '" cy="' + y + '" r="27" fill="none" stroke="#FFFFFF" stroke-width="4"></circle>';
    if (focus !== what) s += '<text x="' + Math.max(60, Math.min(w - 60, x)) + '" y="' + (y + 36) + '" fill="' + (what === 'here' ? '#9CC8FF' : '#3DDC97') + '" font-size="20" font-weight="700" text-anchor="middle"' + outline(4) + '>' + (what === 'here' ? 'Here' : 'Destination') + '</text>';
    return s;
  }
  function pinSvg(x, y) {
    return '<g class="pin" transform="translate(' + x.toFixed(1) + ' ' + y.toFixed(1) + ')"><path d="M0 0c-15 -19 -22 -29 -22 -40a22 22 0 0 1 44 0c0 11 -7 21 -22 40z" fill="#B57BFF" stroke="#FFFFFF" stroke-width="' + (card12 && where() === 'pin' ? 5 : 2.5) + '"></path><circle cy="-40" r="8" fill="#FFFFFF"></circle></g>';
  }
  /** How much of the map's bottom is covered by the bar, the legend or the text card. */
  function foot() { return document.querySelector('#wxPage .wxfoot').offsetHeight + 60; }
  function toLL(x, y) { var el = $('wxMap'); return worldToLatLng(lon2x(V.lon, V.z) - el.clientWidth / 2 + x, lat2y(V.lat, V.z) - el.clientHeight / 2 + y, V.z); }
  /** The finger has the pin: its tip stays a little above the finger, so it can be seen. */
  function dragPin(dx, dy) {
    var moved = false;
    return {
      move: function (x, y) { moved = true; P = toLL(x + dx, y + dy); var g = m.svg.querySelector('.pin'); if (g) g.setAttribute('transform', 'translate(' + (x + dx) + ' ' + (y + dy) + ')'); },
      end: function () { sel = 'pin'; if (!card12) toggleText(); else { place(); askText(); } }
    };
  }

  // ---- The chart ----
  /** What the chart is about: what was chosen, else the destination, else the car. */
  function where() { return sel === 'pin' && P ? 'pin' : sel === 'here' ? 'here' : dest() ? 'dest' : 'here'; }
  function spot() { var w = where(), d = dest(); return w === 'pin' ? P : w === 'dest' ? [d.lat, d.lng] : H.pos; }
  function spotKey() { var p = spot(); return p ? p[0].toFixed(2) + ',' + p[1].toFixed(2) : ''; }
  function askText() {
    if (!card12) return;
    var k = spotKey(), p = spot(), now = Date.now(), o = X[k], c = XS[k]; if (!k || !Host || !Host.weatherText) return;
    if (!(o && o.h12 && now - o.got < 20 * 60000) && !(o && now < o.again) && !(xAsked === k && now - xAt < 40000)) { xAsked = k; xAt = now; Host.weatherText(p[0], p[1], k); }
    // The other services once the forecast itself is there.
    if (o && o.h12 && !(c && c.models && samePart(c.got)) && !(c && now < c.again) && !(sAsked === k && now - sAt < 40000)) { sAsked = k; sAt = now; Host.weatherSources(p[0], p[1], k); }
  }
  /** Columns are six-hour parts: a comparison from an earlier part doesn't line up any more. */
  function samePart(t) { return Math.floor((t - midnight()) / 21600000) === Math.floor((Date.now() - midnight()) / 21600000); }
  function toggleText() { card12 = !card12; keep(); showCard(); layers(); if (card12) inSight(); place(); ask(); askText(); }
  function showCard() { $('wxPage').classList.toggle('texted', card12); $('wxText').style.display = card12 ? 'flex' : 'none'; if (card12) text(); }
  function keep() { try { localStorage.setItem('wx', JSON.stringify({ card: card12, tab: tab })); } catch (e) {} }
  /** The chosen place goes into the free part of the map if the card would cover it. */
  function inSight() {
    var p = spot(); if (!p || !V) return;
    var h = $('wxMap').clientHeight, y = lat2y(p[0], V.z) - lat2y(V.lat, V.z) + h / 2, free = h - foot() + 30;
    if (y > 40 && y < free - 40) return;
    var c = worldToLatLng(lon2x(V.lon, V.z), lat2y(p[0], V.z) - free * 0.55 + h / 2, V.z); V = { z: V.z, lat: c[0], lon: V.lon }; focus = '';
  }
  var SNOW = 'M12 3v18 M4.200 7.500l15.600 9 M19.800 7.500l-15.600 9', FOG = 'M4 8h16 M6 12h12 M4 16h16', STORM = 'M7 14a4 4 0 1 1 .9-7.900A6 6 0 0 1 19 8a3.500 3.500 0 0 1 0 6 M13 11l-3 5h4l-3 5';
  function sign(c) {
    return c >= 95 ? [STORM, '#F2C46B'] : (c >= 71 && c <= 77) || c === 85 || c === 86 ? [SNOW, '#E6ECF3'] : c >= 51 ? [WX.rain, '#6DB1FF'] : c >= 45 ? [FOG, '#B6C1CE'] : c <= 1 ? [WX.sun, '#FFB27F'] : [WX.cloud, '#B6C1CE'];
  }
  // Heights are fixed, whatever the span shows: the card must not jump (owner).
  var CH = { h: 246, sign: 44, t0: 100, t1: 146, r0: 196, r1: 222, w: 240 };
  function size() { var g = $('wxPage').classList.contains('small') ? 0 : 22; CH = { h: 246 + g, sign: 44, t0: 100, t1: 146 + g, r0: 196 + g, r1: 222 + g, w: 240 + g }; }
  var DAYC = '#DB7638', NIGHTC = '#6F8BF2';
  /** Sunrise and sunset (ms) at a place on the local day that holds [ms]; a minute or two off is fine here. */
  function sun(p, ms) {
    var R = Math.PI / 180, noonUtc = Math.floor((ms + p[1] / 15 * 3600000) / 86400000) * 86400000 + 43200000 - p[1] / 15 * 3600000;
    var n = (noonUtc - Date.UTC(new Date(noonUtc).getUTCFullYear(), 0, 0)) / 86400000, b = 2 * Math.PI * (n - 81) / 365;
    var eq = 9.87 * Math.sin(2 * b) - 7.53 * Math.cos(b) - 1.5 * Math.sin(b), dec = -23.44 * Math.cos(2 * Math.PI * (n + 10) / 365) * R;
    var c = (Math.sin(-0.833 * R) - Math.sin(p[0] * R) * Math.sin(dec)) / (Math.cos(p[0] * R) * Math.cos(dec)), h = Math.acos(Math.max(-1, Math.min(1, c))) / Math.PI * 43200000;
    return { rise: noonUtc - eq * 60000 - h, set: noonUtc - eq * 60000 + h };
  }
  function isDay(p, t) { var u = sun(p, t); return t >= u.rise && t < u.set; }
  /** One calendar day: {hi: warmest in daylight, eve: 1 h before sunset, nhi, nlo: the night after it}; null = not known. */
  function dayNight(p, x, t0, temp) {
    var u = sun(p, (x.at + x.to) / 2), next = sun(p, (x.at + x.to) / 2 + 86400000).rise;
    var at = function (t) { var f = (t - t0) / 3600000, i = Math.floor(f); return temp[i] == null || temp[i + 1] == null ? null : temp[i] + (temp[i + 1] - temp[i]) * (f - i); };
    var pick = function (a, b) { var l = []; for (var i = Math.max(0, Math.ceil((a - t0) / 3600000)); i < temp.length && t0 + i * 3600000 <= b; i++) if (temp[i] != null) l.push(temp[i]); return l; };
    var d = pick(u.rise, u.set), n = pick(u.set, next);
    return { hi: d.length ? Math.max.apply(null, d) : null, eve: at(u.set - 3600000), nhi: n.length > 3 ? Math.max.apply(null, n) : null, nlo: n.length > 3 ? Math.min.apply(null, n) : null };
  }
  var cols = [], cw = 54, avg = null;
  /** The columns with the chosen service's temperature and rain in place of ours; null = it doesn't reach that far. */
  function columns(o, c) {
    var m = src && c && c.models ? c.models[src - 1] : null;
    return o[tab].map(function (x) {
      if (!m) return x;
      var a = Math.round((x.at - c.t0) / 3600000), b = Math.round((x.to - c.t0) / 3600000), t = m.temp.slice(Math.max(0, a), b), r = m.rain.slice(Math.max(0, a), b), y = {};
      for (var k in x) y[k] = x[k];
      if (b > m.temp.length || !t.length) { y.hi = y.lo = y.mm = null; return y; }
      y.hi = Math.round(Math.max.apply(null, t)); y.lo = Math.round(Math.min.apply(null, t)); y.mm = Math.round(r.reduce(function (p, q) { return p + q; }, 0) * 10) / 10;
      return y;
    });
  }
  /** Where a time sits: columns may stand for different lengths (the current part is shorter). */
  function xAt2(t) { for (var i = 0; i < cols.length; i++) if (t >= cols[i].at && t < cols[i].to) return (i + (tab === 'h12' ? 0.5 : (t - cols[i].at) / (cols[i].to - cols[i].at))) * cw; return -1; }
  /** Hour by hour: orange in daylight, blue at night. */
  function curve(p, t0, temp, y) {
    var out = '', s = '', was = null, last = '', end = cols[cols.length - 1].to;
    var put = function () { if (s) out += '<path d="' + s + '" fill="none" stroke="' + (was ? DAYC : NIGHTC) + '" stroke-width="4" stroke-linejoin="round" stroke-linecap="round"></path>'; };
    for (var i = 0; i < temp.length; i++) {
      var t = t0 + i * 3600000; if (t < cols[0].at || t >= end || temp[i] == null) continue;
      var q = xAt2(t).toFixed(1) + ' ' + y(temp[i]).toFixed(1), d = isDay(p, t);
      if (d !== was) { put(); s = last ? 'M' + last + 'L' + q : 'M' + q; was = d; } else s += 'L' + q;
      last = q;
    }
    put(); return out;
  }
  /** Days: a band between two lines, for daylight (warmest, 1 h before sunset) and for the night (warmest, coldest). */
  function bands(l, a, b, col, y) {
    var up = '', down = '', lo = '';
    l.forEach(function (v, i) { if (v[a] == null || v[b] == null) return; var x = ((i + 0.5) * cw).toFixed(1); up += (up ? 'L' : 'M') + x + ' ' + y(v[a]).toFixed(1); lo += (lo ? 'L' : 'M') + x + ' ' + y(v[b]).toFixed(1); down = 'L' + x + ' ' + y(v[b]).toFixed(1) + down; });
    return up ? '<path d="' + up + down + 'z" fill="' + col + '" opacity="0.22"></path><path d="' + up + lo + '" fill="none" stroke="' + col + '" stroke-width="3" stroke-linejoin="round" stroke-linecap="round"></path>' : '';
  }
  function chart(o, c, width, p) {
    cols = columns(o, c); cw = Math.max(54, width / cols.length);
    var W = cw * cols.length, m = src && c && c.models ? c.models[src - 1] : null, diff = c && c.diff && c.diff[tab] && samePart(c.got) ? c.diff[tab] : [];
    var his = cols.filter(function (x) { return x.hi != null; }), hi = Math.max.apply(null, his.map(function (x) { return x.hi; })), lo = Math.min.apply(null, his.map(function (x) { return x.lo; }));
    var t0 = m ? c.t0 : o.t0, temp = m ? m.temp : o.temp, days = tab === 'd7' || tab === 'd14' ? cols.map(function (x) { return dayNight(p, x, t0, temp); }) : null;
    var all = temp.filter(function (v, i) { var t = t0 + i * 3600000; return v != null && t >= cols[0].at && t < cols[cols.length - 1].to; });
    avg = all.length ? all.reduce(function (a, b) { return a + b; }, 0) / all.length : null;
    var mid = (hi + lo) / 2, half = Math.max(4, (hi - lo) / 2), y = function (t) { return CH.t1 - (t - mid + half) / (2 * half) * (CH.t1 - CH.t0); };
    var most = Math.max(tab === 'h12' ? 3 : tab === 'd3' ? 8 : 15, Math.max.apply(null, cols.map(function (x) { return x.mm || 0; }))); // drizzle stays low
    var s = '', tx = function (x, yy, size, fill, str, bold) { return '<text x="' + x.toFixed(1) + '" y="' + yy.toFixed(1) + '" font-size="' + size + '" fill="' + fill + '" text-anchor="middle"' + (bold ? ' font-weight="600"' : '') + '>' + str + '</text>'; };
    s += '<rect id="wxCol" y="0" width="' + cw.toFixed(1) + '" height="' + CH.h + '" rx="10" fill="#2E8BFF" opacity="0.18" x="-999"></rect>';
    s += '<path d="M0 ' + CH.r1 + '.5H' + W + '" stroke="#FFFFFF" opacity="0.16"></path>';
    var mx = '';
    cols.forEach(function (x, i) {
      var cx = (i + 0.5) * cw, g = sign(x.code), hard = x.gust >= 50, wet = x.mm >= 0.1, dim = m ? ' opacity="0.35"' : '', q = i < diff.length && diff[i];
      if (i && x.sub && (tab === 'h12' || tab === 'd3')) s += '<path d="M' + (i * cw).toFixed(1) + ' 0V' + CH.h + '" stroke="#FFFFFF" stroke-width="2" opacity="0.18"></path>';
      s += tx(cx, 18, 20, '#E6ECF3', x.label, 1) + tx(cx, 36, 16, '#8D9AAB', x.sub);
      s += '<g' + dim + ' transform="translate(' + (cx - 14).toFixed(1) + ' ' + (CH.sign - 3) + ') scale(1.17)"><path d="' + g[0] + '" fill="none" stroke="' + g[1] + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"></path></g>';
      // The services disagree here: a warning triangle, not only a colour.
      if (q) s += '<path d="M' + (cx + 20).toFixed(1) + ' 24l8 14h-16z" fill="#F2C46B"></path><path d="M' + (cx + 20).toFixed(1) + ' 29v4M' + (cx + 20).toFixed(1) + ' 35.500v.5" stroke="#04060A" stroke-width="2"></path>';
      if (x.hi == null) { s += tx(cx, CH.t1 - 14, 22, '#5E6B7A', '–'); }
      else {
        // One number where one is meant: a day part's high, a night part's low. Whole days have both.
        var dn = days && days[i], top = dn ? dn.hi : tab === 'h12' || isDay(p, (x.at + x.to) / 2) ? x.hi : null, low = dn ? dn.nlo : top == null ? x.lo : null;
        if (top != null) mx += tx(cx, y(top) - 10, 25, '#FFFFFF', Math.round(top) + '°', 1);
        if (low != null) mx += tx(cx, y(low) + 23, dn ? 20 : 25, dn ? '#C9D4FF' : '#FFFFFF', Math.round(low) + '°', 1);
        var bh = wet ? Math.max(3, x.mm / most * (CH.r1 - CH.r0)) : 0, bw = Math.min(30, cw * 0.5);
        if (wet) s += '<path d="M' + (cx - bw / 2).toFixed(1) + ' ' + CH.r1 + 'v' + (-bh + 3).toFixed(1) + 'q0 -3 3 -3h' + (bw - 6).toFixed(1) + 'q3 0 3 3v' + (bh - 3).toFixed(1) + 'z" fill="#4E9DF5"></path>' + tx(cx, CH.r1 - bh - 5, 18, '#E6ECF3', x.mm < 10 ? x.mm.toFixed(1) : Math.round(x.mm), 1);
        else if (x.pct >= 20 && !m) s += tx(cx, CH.r1 - 5, 16, '#8D9AAB', x.pct + '%');
      }
      s += '<g' + dim + '><path transform="translate(' + (cx - 15).toFixed(1) + ' ' + (CH.w - 5) + ') rotate(' + (x.dir + 180) + ')" d="M0 -7l5 12l-5 -3l-5 3z" fill="' + (hard ? '#F2C46B' : '#B6C1CE') + '"></path>' + tx(cx + 8, CH.w + 2, 19, hard ? '#F2C46B' : '#B6C1CE', hard ? x.gust : x.wind, hard) + '</g>';
    });
    // The services' range of temperatures behind our line.
    if (c && c.models && !days) {
      var up = '', down = '', n0 = 0;
      for (var t = cols[0].at; t < cols[cols.length - 1].to; t += 3600000) {
        var k = Math.round((t - c.t0) / 3600000), v = c.models.map(function (q) { return q.temp[k]; }).filter(function (q) { return q != null; });
        if (v.length < 2) break;
        var px = xAt2(t).toFixed(1), top = Math.max(76, y(Math.max.apply(null, v))), bot = Math.min(CH.t1 + 22, y(Math.min.apply(null, v)));
        up += (n0++ ? 'L' : 'M') + px + ' ' + top.toFixed(1); down = 'L' + px + ' ' + bot.toFixed(1) + down;
      }
      if (n0 > 1) s += '<path d="' + up + down + 'z" fill="#B6C1CE" opacity="0.2"></path>';
    }
    if (avg != null) s += '<path d="M0 ' + y(avg).toFixed(1) + 'H' + W + '" stroke="#FFFFFF" stroke-width="2" stroke-dasharray="2 7" stroke-linecap="round" opacity="0.6"></path>';
    s += days ? bands(days, 'nhi', 'nlo', NIGHTC, y) + bands(days, 'hi', 'eve', DAYC, y) : curve(p, t0, temp, y);
    s += '<g stroke="#060A10" stroke-width="4" paint-order="stroke" stroke-linejoin="round">' + mx + '</g><path id="wxNow" d="M0 42V' + CH.h + '" stroke="#FFFFFF" stroke-width="2" opacity="0.7"></path>';
    return '<svg width="' + W.toFixed(0) + '" height="' + CH.h + '" role="img" aria-label="Temperature, rain and wind">' + s + '</svg>';
  }
  function says(c) {
    var now = Date.now();
    if (src && c && c.models) return 'Only its temperature and rain';
    if (!c || !c.models) return c && c.again > now ? 'Other sources again in ' + wait(c.again - now) : 'Comparing sources…';
    return c.first && samePart(c.got) ? '<b class="warn">▲ ' + c.n + ' sources differ</b> ' + esc(c.first) : c.n + ' sources agree';
  }
  function text() {
    var w = where(), p = spot(), k = spotKey(), o = X[k], c = XS[k], el = $('wxText'), d = dest(), ok = o && o[tab] && o[tab].length;
    if (!c || !c.models || src > c.models.length) src = 0;
    var name = w === 'dest' ? esc(d.title || 'Destination') : w === 'here' ? 'Here' : 'Pin' + (H.pos ? ' · ' + Math.round(kmTo(H.pos, p)) + ' km away' : '');
    var old = el.querySelector('.wxcols'), left = old && old.getAttribute('data-t') === tab + k ? old.scrollLeft : 0;
    var body = ok ? '' : !p ? 'Waiting for the car\'s position…' : o && o.again > Date.now() ? (o.busy ? 'Too many forecast requests' : 'No forecast (no signal?)') + ', again in ' + wait(o.again - Date.now()) : 'Loading the forecast…';
    size(); el.innerHTML = '<div class="wxthead"><span class="wxtname ell">' + name + (ok ? ' <small>' + o.elev + ' m</small> <small class="u"><i class="ln" style="background:' + DAYC + '"></i>day <i class="ln" style="background:' + NIGHTC + '"></i>night <i class="ln dot"></i>average <b id="wxAvg"></b></small>' : '') + '</span><div class="wxtabs">' +
      TABS.map(function (t) { return '<button data-tab="' + t[0] + '"' + (t[0] === tab ? ' class="on"' : '') + '>' + t[1] + '</button>'; }).join('') + (w === 'pin' ? '<button data-nopin="1" aria-label="Remove the pin">✕</button>' : '') + '</div></div>' +
      '<div class="wxcols" data-t="' + tab + k + '" style="height:' + CH.h + 'px">' + (ok ? '' : '<span class="fixtext wxwait">' + body + '</span>') + '</div>' +
      '<div class="wxsrc"><button data-src="1">' + (src ? esc(c.models[src - 1].name) : 'Auto' + (ok ? ' · ' + esc(o.src || 'Open-Meteo') : '')) + ' ⟳</button><span class="ell">' + (ok ? says(c) : '') + '</span></div>';
    var box = el.querySelector('.wxcols');
    if (ok) { box.innerHTML = chart(o, c, box.clientWidth, p); $('wxAvg').textContent = avg == null ? '' : Math.round(avg) + '°'; if (left) box.scrollLeft = left; }
    fixGaps(el); nowLine();
  }
  /** The hour the map shows, on the chart. */
  function nowLine() {
    var g = $('wxCol'), l = $('wxNow'); if (!g || !l || !cols.length) return;
    var t = midnight() + T * 3600000, i = -1; cols.forEach(function (x, n) { if (t >= x.at && t < x.to) i = n; });
    g.setAttribute('x', i < 0 ? -999 : (i * cw).toFixed(1)); l.setAttribute('transform', 'translate(' + (i < 0 ? -999 : xAt2(t).toFixed(1)) + ' 0)');
  }
  $('wxText').addEventListener('click', function (e) {
    if (e.target.closest('[data-nopin]')) { P = null; sel = ''; text(); inSight(); place(); askText(); return; }
    var b = e.target.closest('[data-tab]'); if (b) { tab = b.getAttribute('data-tab'); keep(); text(); layers(); return; }
    if (e.target.closest('[data-src]')) { var c = XS[spotKey()]; src = c && c.models ? (src + 1) % (c.models.length + 1) : 0; text(); return; }
    // A tap on the chart shows that hour on the map.
    var g = e.target.closest('.wxcols svg'); if (!g) return;
    var x = (e.clientX - g.getBoundingClientRect().left) / scale / cw, i = Math.floor(x), q = cols[i]; if (!q) return;
    playing = false; T = start = Math.max(new Date().getHours(), Math.min(LAST, Math.floor((q.at + (x - i) * (q.to - q.at) - midnight()) / 3600000))); window24(); frame(); askSoon();
  });

  function frame() {
    if (!m || !V) return;
    var svg = '', i = idx(), ok = has() && layer !== 'radar';
    if (cv) cv.style.display = ok ? '' : 'none';
    if (ok) {
      var ctx = cv.getContext('2d'), img = ctx.createImageData(D.cols, D.rows), cw = D.cw, ch = D.ch;
      D.cells.forEach(function (c, k) {
        var a = layer === 'rain' ? mix(RAIN, c.rain[i] || 0) : layer === 'wind' ? mix(WIND, c.wind[i] || 0) : cloudRGBA(c.cloud[i] || 0);
        img.data[k * 4] = a[0]; img.data[k * 4 + 1] = a[1]; img.data[k * 4 + 2] = a[2]; img.data[k * 4 + 3] = Math.round(a[3] * 255);
        var x = pos[k][0], y = pos[k][1], alt = pos[k][2] + pos[k][3];
        if (layer === 'wind') {
          var sp = c.wind[i] || 0, to = ((c.dir[i] || 0) + 180) * Math.PI / 180, len = Math.min(cw, ch) * 0.35 + Math.min(18, sp * 0.4);
          var hx = Math.sin(to), hy = -Math.cos(to), dx = hx * len / 2, dy = hy * len / 2, ax = x + dx, ay = y + dy;
          svg += '<path d="M' + (x - dx).toFixed(1) + ' ' + (y - dy).toFixed(1) + ' L' + ax.toFixed(1) + ' ' + ay.toFixed(1) +
            ' M' + (ax - 8 * hx + 6 * hy).toFixed(1) + ' ' + (ay - 8 * hy - 6 * hx).toFixed(1) + ' L' + ax.toFixed(1) + ' ' + ay.toFixed(1) + ' L' + (ax - 8 * hx - 6 * hy).toFixed(1) + ' ' + (ay - 8 * hy + 6 * hx).toFixed(1) +
            '" fill="none" stroke="#E6ECF3" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" opacity="0.9"></path>';
          if (alt % 3 === 0) svg += '<text x="' + x.toFixed(1) + '" y="' + (y + ch * 0.42).toFixed(1) + '" fill="#E6ECF3" font-size="18" text-anchor="middle"' + outline(3) + '>' + Math.round(sp) + '</text>';
        } else if (layer === 'cloud' || D.hilly) {
          // Among hills the temperature shows on every layer, with the height: that's where 10 km make the difference.
          if (alt % 2 === 0 && c.temp[i] != null) svg += '<text x="' + x.toFixed(1) + '" y="' + (y + 4).toFixed(1) + '" fill="#E6ECF3" font-size="22" font-weight="700" text-anchor="middle"' + outline(4) + '>' + Math.round(c.temp[i]) + '°</text>' +
            (D.hilly && c.elev > 5 ? '<text x="' + x.toFixed(1) + '" y="' + (y + 24).toFixed(1) + '" fill="#D8C7A3" font-size="17" text-anchor="middle"' + outline(4) + '>' + c.elev + ' m</text>' : '');
        } else if ((c.rain[i] || 0) >= 0.5 && alt % 2 === 0) {
          svg += '<text x="' + x.toFixed(1) + '" y="' + (y + 7).toFixed(1) + '" fill="#E6ECF3" font-size="19" text-anchor="middle"' + outline(3) + '>' + c.rain[i].toFixed(1) + '</text>';
        }
      });
      ctx.putImageData(img, 0, 0);
    }
    m.svg.querySelector('.hours').innerHTML = svg;
    clock();
  }
  function label(t) { var d = Math.floor(t / 24); return (d ? DAYS[new Date(midnight() + d * 86400000 + 43200000).getDay()] + ' ' : '') + two(t % 24) + ':00'; }
  function midnight() { var d = new Date(); d.setHours(0, 0, 0, 0); return d.getTime(); }
  function clock() {
    var eta = H.trip && H.trip.eta, arr = eta && Math.floor((eta - midnight()) / 3600000) === T;
    $('wxWhen').textContent = layer === 'radar' ? (radar.t ? 'Live ' + hhmm(radar.t) : 'Live') : T === new Date().getHours() ? 'Now' : label(T);
    $('wxWhen').style.opacity = has() || layer === 'radar' ? 1 : 0.55; // dimmed until its forecast is there
    $('wxWhen').style.color = arr ? '#3DDC97' : '';
    $('wxPlayPath').setAttribute('d', playing && layer !== 'radar' ? PAUSEP : PLAYP);
    var n = T - new Date().getHours(), dn = Math.floor(n / 24);
    $('wxIn3').textContent = layer !== 'radar' && !has() ? (why && waitTo > Date.now() ? why + ' ' + wait(waitTo - Date.now()) : 'loading…') : layer === 'radar' || !n ? '' : n < 0 ? -n + ' h ago' : 'in ' + (dn ? dn + ' d ' : '') + (n % 24 || !dn ? n % 24 + ' h' : '');
    ticks();
    if (card12) nowLine();
    $('wxPage').classList.toggle('loading', layer === 'radar' ? !radar.url : !has());
  }
  /** The 24 hours the ticks stand for: from now, or further on so that the hour shown is among them. */
  function window24() { var n = new Date().getHours(); W0 = T >= n && T < n + TICKS ? n : T < n ? T : T >= W0 && T < W0 + TICKS ? W0 : Math.min(T, LAST - TICKS + 1); }
  /** Bright up to the hour shown: three bright ones after the first = in 3 hours. The hours that play are a bit lighter. */
  function ticks() {
    if (T >= W0 + TICKS) W0 = T - TICKS + 1; if (T < W0) W0 = T;
    var el = $('wxTicks'), at = T - W0; el.style.display = layer === 'radar' ? 'none' : 'flex';
    if (el.children.length !== TICKS) { var s = ''; for (var i = 0; i < TICKS; i++) s += '<i></i>'; el.innerHTML = s; }
    Array.prototype.forEach.call(el.children, function (c, i) { c.className = (loaded(W0 + i) ? '' : 'no ') + (i <= at && i ? 'on ' : W0 + i >= start && W0 + i < start + LOOP ? 'lp ' : '') + (i === at ? 'at ' : '') + (i && i % 6 === 0 ? 'g ' : '') + ((W0 + i) % 24 === 0 ? 'd' : ''); });
  }
  function card() {
    var hi = H.height, el = $('wxHigh');
    el.style.display = hi ? 'flex' : 'none'; if (!hi) return;
    el.classList.toggle('warn', hi.level === 2);
    var t = '<svg width="34" height="34" viewBox="0 0 24 24" fill="currentColor" style="flex:none" aria-hidden="true"><path d="' + PEAK + '"></path></svg><span>' + esc(hi.note) + '</span>';
    if (el.getAttribute('data-t') !== t) { el.setAttribute('data-t', t); el.innerHTML = t; fixGaps(el); }
  }
  function layers() {
    $('wxLayers').innerHTML = LAYERS.map(function (l) { return '<button class="wxl' + (layer === l[0] ? ' on' : '') + '" data-l="' + l[0] + '" aria-label="' + l[1] + '">' + svgIcon(l[2], 30, 'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') + '<span>' + l[1] + '</span></button>'; }).join('') +
      '<button class="wxl' + (card12 ? ' on' : '') + '" data-l="text" aria-label="Forecast chart">' + svgIcon(TEXTP, 30, 'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') + '<span>' + TABS.filter(function (t) { return t[0] === tab; })[0][1] + '</span></button>';
    legend(); fixGaps($('wxPage'));
  }

  // ---- Playing, and picking a time ----
  setInterval(function () {
    if (S.page !== 4 || S.panel || document.hidden || !playing || hold || slid || layer === 'radar' || !has()) return;
    if (rest > 0) { rest--; return; }
    if (T >= Math.min(start + LOOP - 1, LAST) || !loaded(T + 1)) T = start; else T++; // only what's loaded
    if (T === Math.min(start + LOOP - 1, LAST)) rest = 2; // a short stop at the end
    frame();
  }, 550);
  function toggle() { if (layer === 'radar') return; playing = !playing; rest = 0; clock(); }

  var hold = null, askT = 0;
  function slide(show) {
    $('wxSlide').style.display = show ? 'flex' : 'none'; $('wxPlay').classList.toggle('held', show);
    if (!show) return;
    var mid = D && D.cells[Math.floor(D.rows / 2) * D.cols + Math.floor(D.cols / 2)];
    $('wxSDays').innerHTML = [0, 1, 2, 3, 4, 5, 6].map(function (i) {
      var t = mid && D.mid === midnight() ? mid.temp.slice(i * 24, i * 24 + 24) : [], ok = t.length > 22, wet = ok && mid.rain.slice(i * 24, i * 24 + 24).reduce(function (a, b) { return a + b; }, 0) >= 1;
      return '<div class="day" data-d="' + i + '"><b>' + (i ? DAYS[new Date(midnight() + i * 86400000 + 43200000).getDay()] : 'Today') + '</b>' +
        (ok ? svgIcon(wet ? WX.rain : WX.sun, 24, 'fill="none" stroke="' + (wet ? '#9CC8FF' : '#FFB27F') + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') + '<span>' + Math.round(Math.max.apply(null, t)) + '° ' + Math.round(Math.min.apply(null, t)) + '°</span>' : '<span>…</span>') + '</div>';
    }).join('');
    fixGaps($('wxSlide')); knob();
  }
  function knob() {
    var day = Math.floor(T / 24), h = T % 24, s = '';
    Array.prototype.forEach.call($('wxSDays').children, function (c, i) { c.classList.toggle('on', i === day); });
    // Rain through that day in the middle of the map, once it's loaded.
    var o = D && D.mid === midnight() ? day * 24 : -1, c = o >= 0 && o < D.hours ? D.cells[Math.floor(D.rows / 2) * D.cols + Math.floor(D.cols / 2)] : null;
    for (var i = 0; i < 24; i++) {
      if (c && c.rain[o + i] > 0.05) s += '<u style="left:' + ((i + 0.1) / 24 * 100) + '%;height:' + Math.min(44, 6 + c.rain[o + i] * 12) + 'px"></u>';
      if (i % 3 === 0 && i) s += '<i style="left:' + (i / 24 * 100) + '%">' + two(i) + '</i>';
    }
    $('wxSHours').innerHTML = s + '<b style="left:' + ((h + 0.5) / 24 * 100) + '%"></b>';
  }
  function pick(e) {
    var dr = $('wxSDays').getBoundingClientRect(), hr = $('wxSHours').getBoundingClientRect();
    var f = Math.max(0, Math.min(0.9999, (e.clientX - hr.left) / hr.width)), day = Math.floor(T / 24), h = T % 24;
    if (e.clientY < dr.bottom + 4) day = Math.floor(f * 7); else h = Math.floor(f * 24);
    if (day * 24 + h === T) return;
    T = start = day * 24 + h; window24(); knob(); frame();
    askSoon(); // later days are fetched when the finger rests
  }
  function openSlide() { if (!hold || hold.open || layer === 'radar') return; hold.open = true; playing = false; slide(true); ask(); }
  $('wxPlay').addEventListener('pointerdown', function (e) {
    try { this.setPointerCapture(e.pointerId); } catch (x) {}
    hold = { x: e.clientX, y: e.clientY, open: false, t: setTimeout(openSlide, 280) };
  });
  $('wxPlay').addEventListener('pointermove', function (e) {
    if (!hold) return;
    if (!hold.open && Math.abs(e.clientX - hold.x) + Math.abs(e.clientY - hold.y) > 16) openSlide();
    if (hold.open) pick(e);
  });
  function lift(e) {
    if (!hold) return; clearTimeout(hold.t); var was = hold.open; hold = null;
    if (was) { slide(false); clock(); ask(); } else if (e.type === 'pointerup') toggle();
  }
  $('wxPlay').addEventListener('pointerup', lift); $('wxPlay').addEventListener('pointercancel', lift);
  // The white tick under the finger: any hour. At either end the hours move on by themselves while the finger stays.
  function tickAt(x) { var r = $('wxTicks').getBoundingClientRect(); return Math.floor((x - r.left) / r.width * TICKS); }
  function slideTo(t) {
    t = Math.max(new Date().getHours(), Math.min(LAST, t)); if (t === T) return;
    T = start = t; frame(); askSoon();
  }
  $('wxTicks').addEventListener('pointerdown', function (e) {
    try { this.setPointerCapture(e.pointerId); } catch (x) {}
    playing = false; this.classList.add('held');
    slid = { x: e.clientX, t: setInterval(function () {
      var i = tickAt(slid.x), n = new Date().getHours();
      if (i >= TICKS - 1 && W0 + TICKS <= LAST) { W0++; slideTo(W0 + TICKS - 1); } else if (i <= 0 && W0 > n) { W0--; slideTo(W0); }
    }, 160) };
    slideTo(W0 + Math.max(0, Math.min(TICKS - 1, tickAt(e.clientX)))); clock();
  });
  $('wxTicks').addEventListener('pointermove', function (e) { if (!slid) return; slid.x = e.clientX; slideTo(W0 + Math.max(0, Math.min(TICKS - 1, tickAt(e.clientX)))); });
  function slidEnd() { if (!slid) return; clearInterval(slid.t); slid = null; $('wxTicks').classList.remove('held'); clock(); ask(); }
  $('wxTicks').addEventListener('pointerup', slidEnd); $('wxTicks').addEventListener('pointercancel', slidEnd);
  $('wxPlay').addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); toggle(); } });

  $('wxLayers').addEventListener('click', function (e) { var b = e.target.closest('[data-l]'); if (!b) return; if (b.getAttribute('data-l') === 'text') { toggleText(); return; } layer = b.getAttribute('data-l'); layers(); place(); ask(); });
  function zoom(d) { if (!V) return; V.z = Math.max(4, Math.min(13, V.z + d)); place(); askSoon(); }
  $('wxIn').onclick = function () { zoom(1); };
  $('wxOut').onclick = function () { zoom(-1); };
  $('wxHigh').onclick = function () { goTo('high'); };
  // Drag and pinch; the forecast follows. A tap on the car, the destination or a height goes there, or back.
  mapGestures($('wxMap'), function () { return V ? { z: V.z, cx: lon2x(V.lon, V.z), cy: lat2y(V.lat, V.z) } : null; },
    function (v) { var p = worldToLatLng(v.cx, v.cy, v.z); V = { z: v.z, lat: p[0], lon: p[1] }; focus = ''; place(); askSoon(); }, 4, 13,
    { free: true,
      grab: function (x, y) { if (!P || !m) return null; var q = m.p(P[0], P[1]); return Math.abs(x - q[0]) < 42 && y > q[1] - 85 && y < q[1] + 30 ? dragPin(q[0] - x, q[1] - y) : null; },
      hold: function (x, y) { if (!V || !m) return null; P = toLL(x, y - 30); place(); return dragPin(0, -30); },
      tap: function (x, y) {
      var best = null, bd = 60; marks.forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)); if (d < bd) { bd = d; best = k; } });
      if (best) goTo(best.what);
    } });

  /** A reply from Dock's side: the new forecast, or the old one kept, and when to ask again. */
  function took(json, old, need, again) {
    var o = null; try { o = JSON.parse(json); } catch (e) {}
    if (o && o[need]) { o.got = Date.now(); return o; }
    var k = old || {}; k.busy = !!(o && o.busy); k.again = Date.now() + (k.busy ? o.busy : again || 30) * 1000; return k;
  }

  return {
    open: function () {
      T = start = W0 = new Date().getHours(); playing = true; rest = 0; V = null; src = 0;
      overview(); showCard(); layers(); if (card12) inSight(); place(); ask(); askText();
    },
    resize: function () { if (S.page === 4) { if (card12) text(); place(); ask(); } },
    /** Once a second while the page is open: the car moved, a first position, a new height warning. */
    poll: function () {
      if (!V && H.pos) { overview(); place(); }
      var k = (H.pos ? H.pos[0].toFixed(3) + H.pos[1].toFixed(3) : '') + route.length + (H.height ? H.height.note : '');
      if (V && k !== drawn) { drawn = k; place(); }
      ask(); askText(); clock();
      if (card12 && (!(X[spotKey()] || {}).h12 || !(XS[spotKey()] || {}).models)) text(); // counts down to the next try
    },
    onText: function (key, json) { X[key] = took(json, X[key], 'h12'); if (key === xAsked) xAsked = ''; if (card12 && S.page === 4) { text(); askText(); } },
    onSources: function (key, json) { XS[key] = took(json, XS[key], 'models', 300); if (key === sAsked) sAsked = ''; if (card12 && S.page === 4) text(); },
    onData: function (key, json) {
      var d = null; try { d = JSON.parse(json); } catch (e) {}
      if (d && d.cells) { if (key === asked || !D) { D = d; D.got = Date.now(); D.mid = midnight(); } waitTo = 0; why = ''; } // what an older view asked for isn't wanted any more
      else if (key === asked) { waitTo = Date.now() + (d && d.busy ? d.busy : 30) * 1000; why = d && d.busy ? 'limit,' : 'no signal,'; }
      if (key === asked) asked = '';
      if (S.page === 4) { place(); if (hold && hold.open) slide(true); }
    }
  };
})();
