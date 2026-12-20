/* Weather page: rain or sun map hour by hour for 7 days, here or at the destination (Open-Meteo
   grid from the app), and the live rain radar (RainViewer). */
'use strict';
var Wx = (function () {
  var where = 'here', layer = 'rain', hour = 0, D = null, asked = '', radar = { url: null, at: 0 };
  var Z = 7;
  var DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];

  function center() {
    var d = H.trip && H.trip.dest;
    if (where === 'dest' && d) return [d.lat, d.lng];
    return H.pos ? [H.pos[0], H.pos[1]] : null;
  }
  function ask() {
    var c = center(), el = $('wxMap'); if (!c || !el.clientWidth || !Host) return;
    var n = Math.pow(2, Z) * 256, spanLon = el.clientWidth / n * 360;
    var y = lat2y(c[0], Z), top = y - el.clientHeight / 2, bot = y + el.clientHeight / 2;
    var y2lat = function (py) { var m = Math.PI - 2 * Math.PI * py / n; return 180 / Math.PI * Math.atan(0.5 * (Math.exp(m) - Math.exp(-m))); };
    var spanLat = y2lat(top) - y2lat(bot);
    var key = c[0].toFixed(2) + ',' + c[1].toFixed(2) + ',' + Math.round(spanLon * 10);
    if (key === asked && D) return;
    asked = key; Host.weatherLoad(c[0], c[1], spanLat, spanLon);
  }
  function nowIdx() { if (!D) return 0; var t = Date.now() / 1000, i = 0; while (i < D.times.length - 1 && D.times[i + 1] <= t) i++; return i; }
  function etaIdx() { var e = H.trip && H.trip.eta; if (!D || !e) return null; var i = 0; while (i < D.times.length - 1 && D.times[i + 1] * 1000 <= e) i++; return i; }

  function chips() {
    var dest = H.trip && H.trip.dest;
    $('wxWhere').innerHTML = '<button class="chip" data-w="here" style="border-color:' + (where === 'here' ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">Here</button>' +
      (dest ? '<button class="chip" data-w="dest" style="border-color:' + (where === 'dest' ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">Destination</button>' : '');
    $('wxLayers').innerHTML = [['rain', 'Rain'], ['sun', 'Sun'], ['radar', 'Radar now']].map(function (l) {
      return '<button class="chip" data-l="' + l[0] + '" style="border-color:' + (layer === l[0] ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">' + l[1] + '</button>';
    }).join('');
  }
  $('wxWhere').addEventListener('click', function (e) { var b = e.target.closest('[data-w]'); if (!b) return; where = b.getAttribute('data-w'); D = null; asked = ''; chips(); draw(); ask(); });
  $('wxLayers').addEventListener('click', function (e) { var b = e.target.closest('[data-l]'); if (!b) return; layer = b.getAttribute('data-l'); chips(); draw(); });
  $('wxPrev').onclick = function () { hour = Math.max(0, hour - 1); draw(); };
  $('wxNext').onclick = function () { if (D) hour = Math.min(D.times.length - 1, hour + 1); draw(); };
  $('wxDays').addEventListener('click', function (e) {
    var b = e.target.closest('[data-d]'); if (!b || !D) return;
    var day = +b.getAttribute('data-d'), start = D.daily.time[day];
    if (day === 0) hour = nowIdx(); else { hour = 0; while (hour < D.times.length - 1 && D.times[hour] < start + 12 * 3600) hour++; }
    draw();
  });

  function color(v) {
    if (layer === 'rain') {
      if (v < 0.1) return null;
      return v < 0.5 ? 'rgba(46,139,255,0.30)' : v < 2 ? 'rgba(46,139,255,0.55)' : v < 5 ? 'rgba(30,64,255,0.7)' : 'rgba(242,196,107,0.8)';
    }
    return v < 25 ? 'rgba(242,196,107,0.45)' : v < 60 ? 'rgba(242,196,107,0.18)' : v < 85 ? 'rgba(141,154,171,0.30)' : 'rgba(141,154,171,0.50)';
  }
  function dayIcon(code) { return code >= 95 ? WX.warn : (code >= 51 && code < 90) ? WX.rain : code <= 2 ? WX.sun : WX.cloud; }

  function draw() {
    var el = $('wxMap'); var c = center();
    if (!c) { el.innerHTML = '<div class="empty">Waiting for the car\'s position…</div>'; return; }
    if (layer === 'radar' && Date.now() - radar.at > 10 * 60000) {
      radar.at = Date.now();
      fetch('https://api.rainviewer.com/public/weather-maps.json').then(function (r) { return r.json(); }).then(function (j) {
        var f = (j.radar.nowcast && j.radar.nowcast.length ? j.radar.nowcast : j.radar.past); f = f[f.length - 1];
        radar.url = j.host + f.path + '/256/{z}/{x}/{y}/2/1_1.png'; draw();
      }).catch(function () { radar.at = Date.now() - 9 * 60000; });
    }
    var m = drawTiles(el, Z, lon2x(c[1], Z), lat2y(c[0], Z), layer === 'radar' ? (radar.url || '') : '');
    var svg = '';
    if (D && layer !== 'radar') {
      var cw = el.clientWidth / D.cols, ch = el.clientHeight / D.rows;
      D.cells.forEach(function (cell, i) {
        var col = i % D.cols, row = Math.floor(i / D.cols);
        var v = layer === 'rain' ? cell.rain[hour] : cell.cloud[hour], fill = color(v || 0);
        if (fill) svg += '<rect x="' + (col * cw).toFixed(1) + '" y="' + (row * ch).toFixed(1) + '" width="' + (cw + 0.5).toFixed(1) + '" height="' + (ch + 0.5).toFixed(1) + '" fill="' + fill + '"></rect>';
        if (layer === 'sun' && (row + col) % 2 === 0) svg += '<text x="' + ((col + 0.5) * cw).toFixed(1) + '" y="' + ((row + 0.5) * ch + 7).toFixed(1) + '" fill="#E6ECF3" font-size="20" font-weight="600" text-anchor="middle" stroke="#04060A" stroke-width="3" paint-order="stroke">' + Math.round(cell.temp[hour]) + '°</text>';
      });
    }
    if (H.pos) { var p = m.p(H.pos[0], H.pos[1]); svg += '<path d="M' + p[0] + ' ' + (p[1] - 12) + ' L' + (p[0] + 10) + ' ' + (p[1] + 12) + ' L' + p[0] + ' ' + (p[1] + 6) + ' L' + (p[0] - 10) + ' ' + (p[1] + 12) + 'Z" fill="#FFFFFF" stroke="#04060A" stroke-width="2"></path>'; }
    var dest = H.trip && H.trip.dest;
    if (dest) { var q = m.p(dest.lat, dest.lng); svg += '<circle cx="' + q[0] + '" cy="' + q[1] + '" r="10" fill="#04060A" stroke="#E6ECF3" stroke-width="4"></circle>'; }
    m.svg.innerHTML = svg;
    // Time and days
    if (D && D.times.length) {
      var t = new Date(D.times[hour] * 1000), ei = etaIdx();
      $('wxWhen').textContent = (layer === 'radar' ? 'Radar now · ' : '') + DAYS[t.getDay()] + ' ' + two(t.getHours()) + ':00' + (hour === nowIdx() ? ' · now' : '') + (ei === hour ? ' · arrival' : '');
      $('wxBar').firstChild.style.width = Math.round(hour / (D.times.length - 1) * 100) + '%';
      var dl = D.daily, cur = new Date(D.times[hour] * 1000).toDateString();
      $('wxDays').innerHTML = (dl.time || []).map(function (ds, i) {
        var d = new Date(ds * 1000);
        return '<button class="day' + (d.toDateString() === cur ? ' on' : '') + '" data-d="' + i + '"><b>' + (i === 0 ? 'Today' : DAYS[d.getDay()]) + '</b>' + svgIcon(dayIcon(dl.weather_code[i]), 26, 'fill="none" stroke="' + (dl.weather_code[i] >= 51 ? '#9CC8FF' : dl.weather_code[i] <= 2 ? '#FFB27F' : '#B6C1CE') + '" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"') +
          '<span>' + Math.round(dl.temperature_2m_max[i]) + '° ' + Math.round(dl.temperature_2m_min[i]) + '°</span><span>' + (dl.precipitation_probability_max[i] || 0) + '%</span></button>';
      }).join('');
    } else { $('wxWhen').textContent = D === false ? 'No forecast (no signal?)' : 'Loading the forecast…'; $('wxDays').innerHTML = ''; }
    fixGaps($('wxPage'));
  }

  return {
    open: function () {
      // Opened from the pill: the same place the pill is about.
      if (!D && !asked) where = H.weather && H.weather.where === 'destination' ? 'dest' : 'here';
      chips(); draw(); ask();
    },
    onData: function (json) {
      try { D = JSON.parse(json); } catch (e) { D = null; }
      if (!D) { D = false; asked = ''; draw(); D = null; return; }
      var ei = etaIdx(); hour = where === 'dest' && ei != null ? ei : nowIdx();
      if (S.page === 4) draw();
    }
  };
})();
