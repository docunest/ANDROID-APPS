/* Weather page (owner, 2026-12-22): the map fills the page. 500 km across with the route on it; a tap on the
   car or the destination goes there, 50 km across, another tap back. The next 5 hours play in a loop. The ticks are
   24 hours: drag the white one to any hour, at the end they move on (14 days); holding play and sliding picks a day. Layers: Rain (mm/h), Wind (km/h, arrows blow
   that way), Clouds (with temperatures), live Radar (RainViewer). Text = the forecast in numbers, over the map, for the
   destination, the car, or a pin (hold the map to drop one, then drag it). Forecast: Open-Meteo, a grid over the visible
   map with each point's height, two days at a time. */
'use strict';
var Wx = (function () {
  var layer = 'rain', D = null, asked = '', failed = false, failedAt = 0, busy = false, radar = { url: null, at: 0, t: 0 };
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
  var TEXTP = 'M5 5h14v14H5z M5 10h14 M10 10v9';
  var card12 = false, tab = 'h12', sel = '', P = null, X = {}, xAsked = '', xAt = 0; // the text card: open, which span; chosen place; the pin; forecasts by place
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
  function base() { return Math.min(13, Math.floor(start / 24)); }
  function idx() { return D ? T - D.day * 24 : -1; }
  function has() { var i = idx(); return !!D && i >= 0 && i < 48 && D.cells && D.cells.length === D.cols * D.rows; }
  function ask() {
    if (!V || !Host || layer === 'radar' || !$('wxMap').clientWidth) return;
    if (failed && Date.now() - failedAt < 30000) return; // no signal: try again in 30 s, not every second
    var s = span(), key = s.lat.toFixed(3) + ',' + V.lon.toFixed(3) + ',' + V.z.toFixed(2) + ',' + base() + ',' + s.cols + 'x' + s.rows;
    if (key === asked) return;
    asked = key; failed = false;
    Host.weatherLoad(s.lat, V.lon, s.spanLat, s.spanLon, s.cols, s.rows, base());
  }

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

  // ---- The forecast in numbers ----
  /** What the card is about: what was chosen, else the destination, else the car. */
  function where() { return sel === 'pin' && P ? 'pin' : sel === 'here' ? 'here' : dest() ? 'dest' : 'here'; }
  function spot() { var w = where(), d = dest(); return w === 'pin' ? P : w === 'dest' ? [d.lat, d.lng] : H.pos; }
  function spotKey() { var p = spot(); return p ? p[0].toFixed(2) + ',' + p[1].toFixed(2) : ''; }
  function askText() {
    if (!card12) return;
    var k = spotKey(); text(); if (!k || !Host || !Host.weatherText) return;
    var o = X[k], now = Date.now();
    if (o && o.h12 && now - o.got < 20 * 60000) return;
    if (xAsked === k && now - xAt < 15000) return; // asked already, or failed just now
    xAsked = k; xAt = now;
    var p = spot(); Host.weatherText(p[0], p[1], k);
  }
  function toggleText() {
    card12 = !card12;
    $('wxPage').classList.toggle('texted', card12); $('wxText').style.display = card12 ? 'flex' : 'none';
    if (card12) { $('wxText').innerHTML = ''; text(); }
    layers(); if (card12) inSight(); place(); ask(); askText();
  }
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
  function text() {
    var w = where(), p = spot(), o = X[spotKey()], el = $('wxText'), d = dest();
    var name = w === 'dest' ? esc(d.title || 'Destination') : w === 'here' ? 'Here' : 'Pin' + (H.pos ? ' · ' + Math.round(kmTo(H.pos, p)) + ' km away' : '');
    var old = el.querySelector('.wxcols'), left = old && old.getAttribute('data-t') === tab ? old.scrollLeft : 0, cols = o && o[tab];
    var now = midnight() + T * 3600000;
    el.innerHTML = '<div class="wxthead"><span class="wxtname ell">' + name + (o && o.h12 ? ' <small>' + o.elev + ' m</small> <small class="u">rain mm · wind km/h' + (P ? '' : ' · hold the map for a pin') + '</small>' : '') + '</span><div class="wxtabs">' +
      TABS.map(function (t) { return '<button data-tab="' + t[0] + '"' + (t[0] === tab ? ' class="on"' : '') + '>' + t[1] + '</button>'; }).join('') + (w === 'pin' ? '<button data-nopin="1" aria-label="Remove the pin">✕</button>' : '') + '</div></div>' +
      (!cols ? '<span class="fixtext" style="padding:20px 6px">' + (!p ? 'Waiting for the car\'s position…' : o && o.bad && !o.busy ? 'No forecast (no signal?)' : 'Loading…') + '</span>'
        : '<div class="wxcols' + (cols.some(function (c) { return c.sub; }) ? '' : ' nosub') + '" data-t="' + tab + '">' + cols.map(function (c, i) {
          var s = sign(c.code), hard = c.gust >= 50, wet = c.mm >= 0.1, len = tab === 'h12' ? 3600000 : tab === 'd3' ? 21600000 : 86400000;
          return '<div class="wxcol' + (now >= c.at && now < c.at + len ? ' on' : '') + (i && c.sub && (tab === 'h12' || tab === 'd3') ? ' nd' : '') + '"><span class="l">' + c.label + '</span><span class="s">' + c.sub + '</span>' +
            svgIcon(s[0], 30, 'fill="none" stroke="' + s[1] + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') +
            '<span class="t">' + c.hi + '°</span>' + (c.lo != null ? '<span class="lo">' + c.lo + '°</span>' : '') +
            '<span class="r' + (wet ? ' wet' : '') + '">' + (wet ? (c.mm < 10 ? c.mm.toFixed(1) : Math.round(c.mm)) : '–') + '</span><span class="p">' + c.pct + '%</span>' +
            '<span class="w' + (hard ? ' hard' : '') + '"><svg width="16" height="16" viewBox="-8 -8 16 16" aria-hidden="true"><path transform="rotate(' + (c.dir + 180) + ')" d="M0 -7l5 12l-5 -3l-5 3z" fill="currentColor"></path></svg>' + (hard ? c.gust : c.wind) + '</span></div>';
        }).join('') + '</div>');
    if (left) el.querySelector('.wxcols').scrollLeft = left;
    fixGaps(el);
  }
  $('wxText').addEventListener('click', function (e) {
    if (e.target.closest('[data-nopin]')) { P = null; sel = ''; text(); inSight(); place(); askText(); return; }
    var b = e.target.closest('[data-tab]'); if (b) { tab = b.getAttribute('data-tab'); text(); inSight(); place(); ask(); }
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
    $('wxWhen').textContent = layer === 'radar' ? (radar.t ? 'Live ' + hhmm(radar.t) : 'Live') : !has() && failed && !busy ? 'No signal' : T === new Date().getHours() ? 'Now' : label(T);
    $('wxWhen').style.opacity = has() || layer === 'radar' ? 1 : 0.45; // dimmed until its forecast is there
    $('wxWhen').style.color = arr ? '#3DDC97' : '';
    $('wxPlayPath').setAttribute('d', playing && layer !== 'radar' ? PAUSEP : PLAYP);
    var n = T - new Date().getHours(), dn = Math.floor(n / 24);
    $('wxIn3').textContent = layer === 'radar' || !n ? '' : n < 0 ? -n + ' h ago' : 'in ' + (dn ? dn + ' d ' : '') + (n % 24 || !dn ? n % 24 + ' h' : '');
    ticks();
    if (card12) Array.prototype.forEach.call($('wxText').querySelectorAll('.wxcol'), function (c, i) {
      var o = X[spotKey()], a = o && o[tab] && o[tab][i], t = midnight() + T * 3600000, len = tab === 'h12' ? 3600000 : tab === 'd3' ? 21600000 : 86400000;
      c.classList.toggle('on', !!a && t >= a.at && t < a.at + len);
    });
  }
  /** The 24 hours the ticks stand for: from now, or further on so that the hour shown is among them. */
  function window24() { var n = new Date().getHours(); W0 = T >= n && T < n + TICKS ? n : T < n ? T : T >= W0 && T < W0 + TICKS ? W0 : Math.min(T, LAST - TICKS + 1); }
  /** Bright up to the hour shown: three bright ones after the first = in 3 hours. The hours that play are a bit lighter. */
  function ticks() {
    if (T >= W0 + TICKS) W0 = T - TICKS + 1; if (T < W0) W0 = T;
    var el = $('wxTicks'), at = T - W0; el.style.display = layer === 'radar' ? 'none' : 'flex';
    if (el.children.length !== TICKS) { var s = ''; for (var i = 0; i < TICKS; i++) s += '<i></i>'; el.innerHTML = s; }
    Array.prototype.forEach.call(el.children, function (c, i) { c.className = (i <= at && i ? 'on ' : W0 + i >= start && W0 + i < start + LOOP ? 'lp ' : '') + (i === at ? 'at ' : '') + (i && i % 6 === 0 ? 'g ' : '') + ((W0 + i) % 24 === 0 ? 'd' : ''); });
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
      '<button class="wxl' + (card12 ? ' on' : '') + '" data-l="text" aria-label="Forecast in numbers">' + svgIcon(TEXTP, 30, 'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') + '<span>Text</span></button>';
    legend(); fixGaps($('wxPage'));
  }

  // ---- Playing, and picking a time ----
  setInterval(function () {
    if (S.page !== 4 || S.panel || document.hidden || !playing || hold || slid || layer === 'radar' || !has()) return;
    if (rest > 0) { rest--; return; }
    if (T >= Math.min(start + LOOP - 1, LAST)) T = start; else T++;
    if (T === Math.min(start + LOOP - 1, LAST)) rest = 2; // a short stop at the end
    frame();
  }, 550);
  function toggle() { if (layer === 'radar') return; playing = !playing; rest = 0; clock(); }

  var hold = null, askT = 0;
  function slide(show) {
    $('wxSlide').style.display = show ? 'flex' : 'none'; $('wxPlay').classList.toggle('held', show);
    if (!show) return;
    var dl = D && D.daily;
    $('wxSDays').innerHTML = [0, 1, 2, 3, 4, 5, 6].map(function (i) {
      var code = dl ? dl.weather_code[i] : 0, ic = code >= 95 ? WX.warn : (code >= 51 && code < 90) ? WX.rain : code <= 2 ? WX.sun : WX.cloud;
      return '<div class="day" data-d="' + i + '"><b>' + (i ? DAYS[new Date(midnight() + i * 86400000 + 43200000).getDay()] : 'Today') + '</b>' +
        (dl ? svgIcon(ic, 24, 'fill="none" stroke="' + (code >= 51 ? '#9CC8FF' : code <= 2 ? '#FFB27F' : '#B6C1CE') + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') + '<span>' + Math.round(dl.temperature_2m_max[i]) + '° ' + Math.round(dl.temperature_2m_min[i]) + '°</span>' : '') + '</div>';
    }).join('');
    fixGaps($('wxSlide')); knob();
  }
  function knob() {
    var day = Math.floor(T / 24), h = T % 24, s = '';
    Array.prototype.forEach.call($('wxSDays').children, function (c, i) { c.classList.toggle('on', i === day); });
    // Rain through that day in the middle of the map, once it's loaded.
    var o = D && D.cells ? (day - D.day) * 24 : -1, c = o >= 0 && o < 48 ? D.cells[Math.floor(D.rows / 2) * D.cols + Math.floor(D.cols / 2)] : null;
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
    clearTimeout(askT); askT = setTimeout(ask, 350); // another day is fetched when the finger rests
  }
  function openSlide() { if (!hold || hold.open || layer === 'radar') return; hold.open = true; playing = false; slide(true); }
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
    T = start = t; frame(); clearTimeout(askT); askT = setTimeout(ask, 350);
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
  function zoom(d) { if (!V) return; V.z = Math.max(4, Math.min(13, V.z + d)); place(); ask(); }
  $('wxIn').onclick = function () { zoom(1); };
  $('wxOut').onclick = function () { zoom(-1); };
  $('wxHigh').onclick = function () { goTo('high'); };
  // Drag and pinch; the forecast follows. A tap on the car, the destination or a height goes there, or back.
  mapGestures($('wxMap'), function () { return V ? { z: V.z, cx: lon2x(V.lon, V.z), cy: lat2y(V.lat, V.z) } : null; },
    function (v) { var p = worldToLatLng(v.cx, v.cy, v.z); V = { z: v.z, lat: p[0], lon: p[1] }; focus = ''; place(); ask(); }, 4, 13,
    { free: true,
      grab: function (x, y) { if (!P || !m) return null; var q = m.p(P[0], P[1]); return Math.abs(x - q[0]) < 42 && y > q[1] - 85 && y < q[1] + 30 ? dragPin(q[0] - x, q[1] - y) : null; },
      hold: function (x, y) { if (!V || !m) return null; P = toLL(x, y - 30); place(); return dragPin(0, -30); },
      tap: function (x, y) {
      var best = null, bd = 60; marks.forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)); if (d < bd) { bd = d; best = k; } });
      if (best) goTo(best.what);
    } });

  return {
    open: function () {
      T = start = W0 = new Date().getHours(); playing = true; rest = 0; V = null;
      overview(); layers(); if (card12) inSight(); place(); ask(); askText();
    },
    resize: function () { if (S.page === 4) { place(); ask(); } },
    /** Once a second while the page is open: the car moved, a first position, a new height warning. */
    poll: function () {
      if (!V && H.pos) { overview(); place(); }
      var k = (H.pos ? H.pos[0].toFixed(3) + H.pos[1].toFixed(3) : '') + route.length + (H.height ? H.height.note : '');
      if (V && k !== drawn) { drawn = k; place(); }
      ask(); if (card12 && !(X[spotKey()] || {}).h12) askText();
    },
    onText: function (key, json) {
      var o = null; try { o = JSON.parse(json); } catch (e) {}
      if (o && o.h12) o.got = Date.now(); else o = X[key] && X[key].h12 ? X[key] : { bad: true, busy: !!(o && o.busy) };
      X[key] = o; if (card12 && S.page === 4) { text(); inSight(); place(); ask(); } // the card is taller now
    },
    onData: function (json) {
      var d = null; try { d = JSON.parse(json); } catch (e) {}
      busy = !!d && !!d.busy; // the free service's limit after much zooming: again in 15 s
      if (!d || busy) { failed = true; failedAt = Date.now() - (busy ? 15000 : 0); asked = ''; } else { failed = false; D = d; }
      if (S.page === 4) { place(); if (hold && hold.open) knob(); }
    }
  };
})();
