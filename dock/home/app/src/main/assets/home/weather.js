/* Weather page: a real forecast map (Open-Meteo, hour by hour, 7 days) here or at the destination.
   Layers: Rain (mm/h), Wind (km/h, arrows show where it blows), Clouds (with temperatures), and the
   live Radar (RainViewer). The forecast grid follows the visible map: zooming fetches it again, and
   it is drawn as smooth shading (a small canvas stretched over the map). */
'use strict';
var Wx = (function () {
  var where = 'here', layer = 'rain', day = 0, hour = 0, D = null, asked = '', Z = 7, radar = { url: null, at: 0 }, failed = false;
  var DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
  var LAYERS = [['rain', 'Rain'], ['wind', 'Wind'], ['cloud', 'Clouds'], ['radar', 'Radar']];

  var own = null; // the owner's dragged centre [lat, lng], until Here / Destination is tapped
  function center() {
    if (own) return own;
    var d = H.trip && H.trip.dest;
    if (where === 'dest' && d) return [d.lat, d.lng];
    return H.pos ? [H.pos[0], H.pos[1]] : null;
  }
  function view() {
    var c = center(), el = $('wxMap'); if (!c || !el.clientWidth) return null;
    var n = Math.pow(2, Z) * 256, spanLon = el.clientWidth / n * 360, y = lat2y(c[0], Z);
    var y2lat = function (py) { var m = Math.PI - 2 * Math.PI * py / n; return 180 / Math.PI * Math.atan(0.5 * (Math.exp(m) - Math.exp(-m))); };
    return { c: c, spanLon: spanLon, spanLat: y2lat(y - el.clientHeight / 2) - y2lat(y + el.clientHeight / 2),
      cols: Math.max(6, Math.min(24, Math.round(el.clientWidth / 60))), rows: Math.max(4, Math.min(16, Math.round(el.clientHeight / 60))) };
  }
  var failedAt = 0;
  function ask() {
    var v = view(); if (!v || !Host || layer === 'radar') return;
    if (failed && Date.now() - failedAt < 30000) return; // no signal: try again in 30 s, not every second
    var key = v.c[0].toFixed(3) + ',' + v.c[1].toFixed(3) + ',' + Z + ',' + day + ',' + v.cols + 'x' + v.rows;
    if (key === asked) return;
    asked = key; failed = false;
    Host.weatherLoad(v.c[0], v.c[1], v.spanLat, v.spanLon, v.cols, v.rows, day);
  }
  function nowHour() { return new Date().getHours(); }

  function chips() {
    var dest = H.trip && H.trip.dest, on = function (x) { return 'style="border-color:' + (x ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '"'; };
    $('wxWhere').innerHTML = '<button class="chip" data-w="here" ' + on(where === 'here') + '>Here</button>' + (dest ? '<button class="chip" data-w="dest" ' + on(where === 'dest') + '>Destination</button>' : '');
    $('wxLayers').innerHTML = LAYERS.map(function (l) { return '<button class="chip" data-l="' + l[0] + '" ' + on(layer === l[0]) + '>' + l[1] + '</button>'; }).join('');
  }
  $('wxWhere').addEventListener('click', function (e) { var b = e.target.closest('[data-w]'); if (!b) return; where = b.getAttribute('data-w'); own = null; if (where === 'dest') toArrival(); chips(); draw(); ask(); });
  $('wxLayers').addEventListener('click', function (e) { var b = e.target.closest('[data-l]'); if (!b) return; layer = b.getAttribute('data-l'); chips(); draw(); ask(); });
  $('wxIn').onclick = function () { Z = Math.min(10, Z + 1); draw(); ask(); };
  $('wxOut').onclick = function () { Z = Math.max(4, Z - 1); draw(); ask(); };
  // Drag and pinch the map (owner, 2026-12-21); the forecast grid follows the new view.
  mapGestures($('wxMap'), function () { var c = center(); return c ? { z: Z, cx: lon2x(c[1], Z), cy: lat2y(c[0], Z) } : null; },
    function (v) { Z = v.z; own = worldToLatLng(v.cx, v.cy, v.z); draw(); ask(); }, 4, 10);
  function step(d) {
    hour += d;
    if (hour < 0) { if (day === 0) { hour = 0; return draw(); } day--; hour = 23; }
    if (hour > 23) { if (day === 6) { hour = 23; return draw(); } day++; hour = 0; }
    draw(); ask();
  }
  $('wxPrev').onclick = function () { step(-1); };
  $('wxNext').onclick = function () { step(1); };
  $('wxDays').addEventListener('click', function (e) { var b = e.target.closest('[data-d]'); if (!b) return; day = +b.getAttribute('data-d'); hour = day === 0 ? nowHour() : 12; draw(); ask(); });
  function toArrival() {
    var e = H.trip && H.trip.eta; if (!e) return;
    var d0 = new Date(); d0.setHours(0, 0, 0, 0);
    var dd = Math.floor((e - d0.getTime()) / 86400000); if (dd < 0 || dd > 6) return;
    day = dd; hour = new Date(e).getHours();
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
    var h = layer === 'rain' ? sw(mix(RAIN, 0.3), 'light') + sw(mix(RAIN, 1.5), 'rain') + sw(mix(RAIN, 5), 'heavy') + sw(mix(RAIN, 15), 'storm') + '<span>mm/h</span>'
      : layer === 'wind' ? sw(mix(WIND, 10), '<15') + sw(mix(WIND, 30), '30') + sw(mix(WIND, 50), '50') + sw(mix(WIND, 75), '75+') + '<span>km/h · arrows blow this way</span>'
      : layer === 'cloud' ? sw(cloudRGBA(0), 'sunny') + sw(cloudRGBA(55), 'cloudy') + sw(cloudRGBA(100), 'overcast')
      : '<span>Live rain radar, last 10 min</span>';
    $('wxLegend').innerHTML = h; fixGaps($('wxLegend'));
  }

  function draw() {
    // Wide secondary zone: day cards go into a column on the passenger side and the map gets the height.
    $('wxPage').classList.toggle('wide', $('wxPage').clientWidth > 1000);
    var el = $('wxMap'), c = center();
    if (!c) { el.innerHTML = '<div class="empty">Waiting for the car\'s position…</div>'; return; }
    if (layer === 'radar' && Date.now() - radar.at > 10 * 60000) {
      radar.at = Date.now();
      fetch('https://api.rainviewer.com/public/weather-maps.json').then(function (r) { return r.json(); }).then(function (j) {
        var f = j.radar.past[j.radar.past.length - 1];
        radar.url = j.host + f.path + '/256/{z}/{x}/{y}/2/1_1.png'; draw();
      }).catch(function () { radar.at = Date.now() - 9 * 60000; });
    }
    var m = drawTiles(el, Z, lon2x(c[1], Z), lat2y(c[0], Z), layer === 'radar' ? (radar.url || '') : '');
    var old = el.querySelector('canvas'); if (old) old.parentNode.removeChild(old);
    // Only a grid made for this view: after a zoom or a new place the old one would sit in the wrong spot.
    var v = view(), fits = D && v && Math.abs(D.spanLon - v.spanLon) < v.spanLon * 0.05 && Math.abs(D.lat - v.c[0]) < 0.01 && Math.abs(D.lon - v.c[1]) < 0.01;
    var svg = '', ok = fits && layer !== 'radar' && D.day === day && D.cells && D.cells.length === D.cols * D.rows;
    if (ok) {
      var cv = document.createElement('canvas'); cv.className = 'wxcanvas'; cv.width = D.cols; cv.height = D.rows;
      var ctx = cv.getContext('2d'), img = ctx.createImageData(D.cols, D.rows);
      D.cells.forEach(function (cell, i) {
        var rgba = layer === 'rain' ? mix(RAIN, cell.rain[hour] || 0) : layer === 'wind' ? mix(WIND, cell.wind[hour] || 0) : cloudRGBA(cell.cloud[hour] || 0);
        img.data[i * 4] = rgba[0]; img.data[i * 4 + 1] = rgba[1]; img.data[i * 4 + 2] = rgba[2]; img.data[i * 4 + 3] = Math.round(rgba[3] * 255);
      });
      ctx.putImageData(img, 0, 0);
      el.querySelector('svg').parentNode.insertBefore(cv, el.querySelector('svg'));
      var cw = el.clientWidth / D.cols, ch = el.clientHeight / D.rows;
      D.cells.forEach(function (cell, i) {
        var col = i % D.cols, row = Math.floor(i / D.cols), x = (col + 0.5) * cw, y = (row + 0.5) * ch;
        if (layer === 'wind') {
          var sp = cell.wind[hour] || 0, to = ((cell.dir[hour] || 0) + 180) * Math.PI / 180, len = Math.min(cw, ch) * 0.35 + Math.min(18, sp * 0.4);
          var dx = Math.sin(to) * len / 2, dy = -Math.cos(to) * len / 2, ax = x + dx, ay = y + dy, hx = Math.sin(to), hy = -Math.cos(to);
          svg += '<path d="M' + (x - dx).toFixed(1) + ' ' + (y - dy).toFixed(1) + ' L' + ax.toFixed(1) + ' ' + ay.toFixed(1) +
            ' M' + (ax - 8 * hx + 6 * hy).toFixed(1) + ' ' + (ay - 8 * hy - 6 * hx).toFixed(1) + ' L' + ax.toFixed(1) + ' ' + ay.toFixed(1) + ' L' + (ax - 8 * hx - 6 * hy).toFixed(1) + ' ' + (ay - 8 * hy + 6 * hx).toFixed(1) +
            '" fill="none" stroke="#E6ECF3" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" opacity="0.9"></path>';
          if ((row + col) % 3 === 0) svg += '<text x="' + x.toFixed(1) + '" y="' + (y + ch * 0.42).toFixed(1) + '" fill="#E6ECF3" font-size="18" text-anchor="middle" stroke="#04060A" stroke-width="3" paint-order="stroke">' + Math.round(sp) + '</text>';
        } else if (layer === 'cloud' && (row + col) % 2 === 0) {
          svg += '<text x="' + x.toFixed(1) + '" y="' + (y + 7).toFixed(1) + '" fill="#E6ECF3" font-size="20" font-weight="600" text-anchor="middle" stroke="#04060A" stroke-width="3" paint-order="stroke">' + Math.round(cell.temp[hour]) + '°</text>';
        } else if (layer === 'rain' && (cell.rain[hour] || 0) >= 0.5 && (row + col) % 2 === 0) {
          svg += '<text x="' + x.toFixed(1) + '" y="' + (y + 7).toFixed(1) + '" fill="#E6ECF3" font-size="18" text-anchor="middle" stroke="#04060A" stroke-width="3" paint-order="stroke">' + (cell.rain[hour]).toFixed(1) + '</text>';
        }
      });
    }
    if (H.pos) { var p = m.p(H.pos[0], H.pos[1]); svg += '<path d="M' + p[0] + ' ' + (p[1] - 12) + ' L' + (p[0] + 10) + ' ' + (p[1] + 12) + ' L' + p[0] + ' ' + (p[1] + 6) + ' L' + (p[0] - 10) + ' ' + (p[1] + 12) + 'Z" fill="#FFFFFF" stroke="#04060A" stroke-width="2"></path>'; }
    var dest = H.trip && H.trip.dest;
    if (dest) { var q = m.p(dest.lat, dest.lng); svg += '<circle cx="' + q[0] + '" cy="' + q[1] + '" r="10" fill="#04060A" stroke="#E6ECF3" stroke-width="4"></circle>'; }
    m.svg.innerHTML = svg;
    legend();
    // Time and days
    var d0 = new Date(); d0.setHours(0, 0, 0, 0);
    var t = new Date(d0.getTime() + day * 86400000 + hour * 3600000), e = H.trip && H.trip.eta;
    var arrival = e && Math.abs(e - t.getTime() - 1800000) <= 1800000;
    $('wxWhen').textContent = layer === 'radar' ? 'Radar · last 10 minutes' : (day === 0 ? 'Today' : DAYS[t.getDay()]) + ' ' + two(hour) + ':00' +
      (day === 0 && hour === nowHour() ? ' · now' : '') + (arrival ? ' · arrival' : '') + (failed ? ' · no forecast (no signal?)' : (!ok ? ' · loading…' : ''));
    $('wxBar').firstChild.style.width = Math.round((day * 24 + hour) / (7 * 24 - 1) * 100) + '%';
    var dl = D && D.daily;
    $('wxDays').innerHTML = dl ? (dl.time || []).map(function (ds, i) {
      var dt = new Date(ds * 1000), code = dl.weather_code[i];
      var icon = code >= 95 ? WX.warn : (code >= 51 && code < 90) ? WX.rain : code <= 2 ? WX.sun : WX.cloud;
      return '<button class="day' + (i === day ? ' on' : '') + '" data-d="' + i + '"><b>' + (i === 0 ? 'Today' : DAYS[dt.getDay()]) + '</b>' + svgIcon(icon, 26, 'fill="none" stroke="' + (code >= 51 ? '#9CC8FF' : code <= 2 ? '#FFB27F' : '#B6C1CE') + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') +
        '<span>' + Math.round(dl.temperature_2m_max[i]) + '° ' + Math.round(dl.temperature_2m_min[i]) + '°</span><span>' + (dl.precipitation_probability_max[i] || 0) + '% · ' + Math.round(dl.wind_speed_10m_max[i] || 0) + '</span></button>';
    }).join('') : '';
    fixGaps($('wxPage'));
  }

  return {
    open: function () {
      if (!D && !asked) { where = H.weather && H.weather.where === 'destination' ? 'dest' : 'here'; hour = nowHour(); if (where === 'dest') toArrival(); }
      chips(); draw(); ask();
    },
    onData: function (json) {
      var d = null; try { d = JSON.parse(json); } catch (e) {}
      if (!d) { failed = true; failedAt = Date.now(); asked = ''; } else D = d;
      if (S.page === 4) draw();
    }
  };
})();
