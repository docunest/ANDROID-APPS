/* "Car" app (owner, 2026-12-26): warm-up and heat, cool-down before switching off, charts, driving score, refuels, GPS backup,
   what keeps the car awake. Numbers: core/CarFeed.kt; what's measured and what's estimated: dock/docs/CAR-APP.md. */
'use strict';
var CarApp = (function () {
  var TABS = ['Engine', 'Charts', 'Fuel test', 'Refuels', 'GPS', 'Awake'], tab = 'Engine', D = null, timer = 0, range = 30, was = '', form = null, hideUntil = 0, armed = 0;
  var RANGES = [[30, '30 min'], [120, '2 h'], [480, '8 h'], [1440, '24 h'], [10080, '7 days']];
  function n(x, d) { return x == null || isNaN(x) ? '–' : (+x).toFixed(d || 0); }
  function money(x) { return x == null ? '–' : (+x).toFixed(2) + ' €'; }
  function when(t) { var d = new Date(t); return d.getDate() + '.' + two(d.getMonth() + 1) + ' ' + hhmm(t); }
  function small(t) { return '<span class="upnote">' + t + '</span>'; }
  function stat(l, v, c) { return '<div class="stat"><span>' + l + '</span><b' + (c ? ' style="color:' + c + '"' : '') + '>' + v + '</b></div>'; }
  function open() { return S.panel === 'Car'; }
  function want() { return !open() || trk ? '' : tab === 'Charts' ? 'chart ' + range : tab === 'Refuels' ? 'fuel' : tab === 'Fuel test' ? 'burn' : tab === 'Awake' ? 'awake' : tab === 'GPS' ? 'gps' : ''; }
  function poll() {
    clearTimeout(timer);
    if (Host && Host.car) { Host.car(want()); if (open() && tab === 'Charts') Host.car('modes'); }
    timer = setTimeout(poll, open() ? (tab === 'Charts' ? 5000 : 1000) : 5000);
  }
  function act(o) { if (Host && Host.carDo) Host.carDo(JSON.stringify(o)); clearTimeout(timer); timer = setTimeout(poll, 400); }

  // ---- Engine ----
  function gauge(label, t, readyAt, hot) {
    var c = hot === 'STOP' ? '#FF6B6B' : hot === 'WARM' ? '#F2C46B' : t >= readyAt ? '#3DDC97' : t >= readyAt - 25 ? '#F2C46B' : '#9CC8FF', p = Math.max(2, Math.min(100, (t + 10) / 1.5));
    return '<div class="cagauge"><div class="caline"><span>' + label + '</span><b style="color:' + c + '">' + (D.measured ? '' : '~') + n(t) + '°</b></div><div class="cabar"><i style="width:' + p + '%;background:' + c + '"></i><u style="left:' + (readyAt + 10) / 1.5 + '%"></u></div></div>';
  }
  /** One sentence for the driver: the worst thing first. */
  function advice() {
    if (D.hot === 'STOP') return ['bad', 'Too hot. Stop somewhere safe', 'Let it idle a minute, then switch off. Don’t open the coolant cap.'];
    if (D.hot === 'WARM') return ['new', 'Getting hot. Ease off', 'Lower gear, less throttle, heating on full helps.'];
    if (D.late) return ['bad', 'Car readings are late', 'The raw recorder is still catching up. Don’t rely on them, or on the reversing camera.'];
    if (!D.live) return ['', 'No car data', 'The car is asleep or the ignition is off.'];
    if (D.rpm > 300 && D.speed < 3 && D.cooldown) return ['new', 'Let it idle ' + D.cooldown + ' s', 'The turbo is still hot. Then switch off.'];
    if (D.rpm > 300 && !D.ready) return ['', 'Warming up', 'Keep it under 2,500 rpm for now.'];
    if (D.rpm > 300) return ['ok', 'Warm. Full power is fine', ''];
    return ['', 'Engine off', ''];
  }
  function engine() {
    var a = advice();
    return '<div class="uprow"><div class="upall"><b class="upst cahead ' + a[0] + '">' + a[1] + '</b>' + (a[2] ? small(a[2]) : '') + '</div></div>' +
      '<div class="uprow">' + gauge('Oil', D.oil, 70, D.hot) + gauge('Coolant', D.coolant, 70, D.hot) +
      small(D.measured ? 'Measured by the car.' : 'Estimated from fuel use and outside temperature. An estimate can’t see overheating: watch the car’s own warning.') + '</div>' +
      '<div class="uprow"><div class="castats">' + stat('Load', '~' + n(D.load) + '%') + stat('Fuel now', '~' + n(D.lph, 1) + ' l/h') +
      stat('Per 100 km', D.speed > 10 ? '~' + n(D.lph / D.speed * 100, 1) + ' l' : '–') + stat('Speed', n(D.speed)) + stat('Rpm', n(D.rpm)) +
      stat('Tank', n(D.fuelL) + ' l') + stat('Range', n(D.range) + ' km') + stat('Outside', n(D.outside, 1) + '°') + '</div></div>' +
      '<div class="uprow"><div class="castats">' + stat('Driving score', n(D.score), D.score > 80 ? '#3DDC97' : D.score > 55 ? '#F2C46B' : '#FF6B6B') + stat('This trip', n(D.trip)) + '</div>' +
      small('BMW driving mode (tap when you change it, so the charts can compare)') + '<div class="hg8 upbtns">' +
      (D.modeList || []).map(function (m) { return '<button class="chip' + (m === D.mode ? ' sel' : '') + '" data-mode="' + esc(m) + '">' + esc(m) + '</button>'; }).join('') + '</div></div>';
  }

  // ---- Charts: one time axis, one strip per value ----
  var STRIPS = [['Oil / coolant', '°', ['oil', 'coolant'], ['#F2C46B', '#9CC8FF'], 0, 100], ['Speed', ' km/h', ['speed'], ['#E6ECF3'], 0, 60], ['Engine load', '%', ['load'], ['#FFB27F'], 0, 100], ['Fuel use', ' l/h', ['lph'], ['#FF8FA3'], 0, 5], ['Score', '', ['score'], ['#3DDC97'], 0, 100]];
  function strip(c, s, w) {
    var h = 92, t = c.t, t0 = t[0], t1 = t[t.length - 1], hi = s[5], lines = '';
    s[2].forEach(function (k) { c[k].forEach(function (v) { if (v != null && v > hi) hi = v; }); });
    s[2].forEach(function (k, i) {
      var p = '', pen = false;
      c[k].forEach(function (v, j) { if (v == null) { pen = false; return; } p += (pen ? 'L' : 'M') + ((t[j] - t0) / Math.max(1, t1 - t0) * w).toFixed(1) + ' ' + (h - 4 - (v - s[4]) / (hi - s[4]) * (h - 10)).toFixed(1); pen = true; });
      lines += '<path d="' + p + '" fill="none" stroke="' + s[3][i] + '" stroke-width="2.5" stroke-linejoin="round"' + (k !== 'speed' && !(c.measured && s[2].length > 1) ? ' stroke-dasharray="7 4"' : '') + '></path>';
    });
    var last = s[2].map(function (k) { var a = c[k].filter(function (v) { return v != null; }); return n(a[a.length - 1], k === 'lph' ? 1 : 0); }).join(' / ');
    return '<div class="castrip"><div class="caline"><span>' + s[0] + '</span><span>' + last + s[1] + ' · top ' + n(hi) + '</span></div><svg width="' + w + '" height="' + h + '" viewBox="0 0 ' + w + ' ' + h + '" aria-hidden="true"><path d="M0 ' + (h - 4) + 'H' + w + '" stroke="rgba(255,255,255,0.15)"></path>' + lines + '</svg></div>';
  }
  var chart = null, modes = [];
  function charts() {
    var h = '<div class="hg8 upbtns">' + RANGES.map(function (r) { return '<button class="chip' + (r[0] === range ? ' sel' : '') + '" data-range="' + r[0] + '">' + r[1] + '</button>'; }).join('') + '</div>';
    if (!chart || !chart.t || chart.t.length < 2) h += '<div class="empty">Nothing recorded in this time. It records while the engine runs.</div>';
    else h += '<div class="uprow">' + STRIPS.map(function (s) { return strip(chart, s, Math.max(200, $('panelBody').clientWidth - 40)); }).join('') +
      '<div class="caline"><span>' + when(chart.t[0]) + '</span><span>' + when(chart.t[chart.t.length - 1]) + '</span></div>' + small('Dashed = estimated.') + '</div>';
    if (modes.length) h += '<div class="uprow"><b class="cah">Driving modes, last 30 days</b>' + modes.map(function (m) {
      return '<div class="camode"><b>' + esc(m.mode) + '</b><span>~' + n(m.per100, 1) + ' l/100 km</span><span>score ' + n(m.score) + '</span><span>load ' + n(m.load) + '%</span><span>' + n(m.kmh) + ' km/h avg</span><span>' + n(m.km) + ' km</span></div>'; }).join('') +
      small('Different roads change this as much as the mode does. Compare over long distances.') + '</div>';
    return h;
  }

  // ---- Fuel ----
  function solve(f) {
    var l = parseFloat(f.litres) || 0, p = parseFloat(f.price) || 0, t = parseFloat(f.total) || 0, g = f.gauge;
    if (l && p) return { total: l * p }; if (l && t) return { price: t / l }; if (p && t) return { litres: t / p };
    if (!l && g && p) return { litres: g, total: g * p, rough: 1 }; if (!l && g && t) return { litres: g, price: t / g, rough: 1 }; return {};
  }
  function fillForm() {
    var s = solve(form), F = [['litres', 'Litres', 2], ['price', '€ per litre', 3], ['total', 'Total €', 2]];
    return '<div class="uprow"><div class="uphead"><b>Refuelled about ' + n(form.gauge) + ' l</b><button class="chip" data-f="close">Cancel</button></div>' + small('Enter any two and the third is worked out. One is enough: then the gauge’s litres are used (~).') +
      '<div class="cafill"><div class="cafields">' + F.map(function (f) { var v = form[f[0]], c = s[f[0]];
        return '<button class="cafield' + (form.at === f[0] ? ' on' : '') + '" data-f="at:' + f[0] + '"><span>' + f[1] + '</span><b' + (v ? '' : ' class="calc"') + '>' + (v ? esc(v) : c ? (s.rough ? '~' : '= ') + c.toFixed(f[2]) : '–') + '</b></button>'; }).join('') +
      '<button class="chip go casave" data-f="save">Save</button></div><div class="cakeys">' + ['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0', '⌫'].map(function (k) { return '<button data-f="k:' + k + '">' + k + '</button>'; }).join('') + '</div></div></div>';
  }
  var fuel = [];
  function fuelTab() {
    var h = form ? fillForm() : '';
    if (!fuel.length) return h + '<div class="empty">No refuel noticed yet. After the next one Car home asks for the price by itself.</div>';
    return h + fuel.map(function (e) {
      var open = e.state !== 'done', r = e.guessed ? '~' : '';
      return '<div class="uprow"><div class="uphead"><b>' + when(e.at) + '</b><span class="upst' + (open ? ' new' : '') + '">' + (open ? '~' + n(e.gaugeL) + ' l, no price yet' : r + n(e.litres, 1) + ' l · ' + r + n(e.price, 3) + ' €/l · ' + r + money(e.total)) + '</span>' +
        '<button class="chip' + (open ? ' go' : '') + '" data-edit="' + e.id + '">' + (open ? 'Add price' : 'Change') + '</button>' + (open ? '<button class="chip" data-no="' + e.id + '">Not a refuel</button>' : '') + '</div>' +
        (e.per100 ? small('Before it: ' + n(e.km) + ' km on about ' + n(e.usedL) + ' l = ' + n(e.per100, 1) + ' l/100 km') : '') + '</div>';
    }).join('');
  }
  function edit(e) { form = { id: e.id, gauge: e.gaugeL, at: 'price', litres: e.state === 'done' && !e.guessed && e.litres ? String(+(+e.litres).toFixed(2)) : '', price: e.price && e.state === 'done' ? String(+(+e.price).toFixed(3)) : '', total: '' }; }
  function key(k) {
    var v = form[form.at] || '';
    v = k === '⌫' ? v.slice(0, -1) : k === '.' ? (v.indexOf('.') < 0 ? (v || '0') + '.' : v) : v.length < 7 ? v + k : v;
    form[form.at] = v;
    // Two are given: the third is worked out, so the one not being typed gives way (the total first).
    if (form.litres && form.price && form.total) form[form.at === 'total' ? 'litres' : 'total'] = '';
  }

  // ---- Fuel test: total and average from Start to Stop, to compare modes ----
  var burn = null;
  function modeChips() { return '<div class="hg8 upbtns">' + (D.modeList || []).map(function (m) { return '<button class="chip' + (m === D.mode ? ' sel' : '') + '" data-mode="' + esc(m) + '">' + esc(m) + '</button>'; }).join('') + '</div>'; }
  function burnChart(p, w) {
    var h = 200, t1 = p[p.length - 1][0] || 1, hi = 1, y = function (v) { return (h - 6 - v / hi * (h - 16)).toFixed(1); }, x = function (v) { return (v / t1 * w).toFixed(1); };
    p.forEach(function (q) { hi = Math.max(hi, q[1], q[2]); }); hi = Math.ceil(hi);
    var est = p.map(function (q, i) { return (i ? 'L' : 'M') + x(q[0]) + ' ' + y(q[1]); }).join(''), tank = p.map(function (q, i) { return (i ? 'H' + x(q[0]) + 'V' : 'M' + x(q[0]) + ' ') + y(q[2]); }).join('');
    return '<svg width="' + w + '" height="' + h + '" viewBox="0 0 ' + w + ' ' + h + '" role="img" aria-label="Fuel used since the start"><path d="M0 ' + (h - 6) + 'H' + w + '" stroke="rgba(255,255,255,0.15)"></path><path d="' + tank + '" fill="none" stroke="#F2C46B" stroke-width="4"></path><path d="' + est + '" fill="none" stroke="#FF8FA3" stroke-width="2.5" stroke-dasharray="7 4"></path></svg>' +
      '<div class="caline"><span>0</span><span><b style="color:#F2C46B">Tank</b> · <b style="color:#FF8FA3">estimate</b> · top ' + hi + ' l</span><span>' + n(t1) + ' min</span></div>';
  }
  function burnTab() {
    var b = burn || {}, r = b.now, runs = b.runs || [], h;
    if (r) {
      h = '<div class="uprow"><div class="uphead"><b>' + esc(r.mode) + ' · ' + n(r.min) + ' min · ' + n(r.km, 1) + ' km</b><button class="chip go" data-burn="stop">Stop and keep</button><button class="chip" data-burn="drop">Discard</button></div>' +
        '<div class="castats">' + stat('Tank drop', n(r.gauge.litres, 1) + ' l', '#F2C46B') + stat('Per minute', n(r.gauge.mlMin) + ' ml') + stat('Per 100 km', n(r.gauge.per100, 1) + ' l') + stat('Car says', r.carAvg ? n(r.carAvg, 1) + ' l' : '–') +
        stat('Estimate', '~' + n(r.est.litres, 1) + ' l', '#FF8FA3') + stat('Per minute', '~' + n(r.est.mlMin) + ' ml') + stat('Per 100 km', '~' + n(r.est.per100, 1) + ' l') + stat('Speed', n(r.kmh) + ' km/h') + '</div>' +
        (r.points && r.points.length > 1 ? burnChart(r.points, Math.max(200, $('panelBody').clientWidth - 40)) : '') + small(r.gauge.ok ? 'The tank has dropped enough to compare.' : 'Keep going: the tank gauge moves in whole litres, so it needs a drop of 5 l or more to mean much.') + '</div>';
    } else h = '<div class="uprow"><div class="uphead"><b>Test one mode</b><button class="chip go" data-burn="start">Start</button></div>' + modeChips() +
      small('Pick the mode, set the cruise control, reset the average consumption in the car, then press Start. Drive the same road at the same speed for each mode, both ways if you can: wind and hills matter more than the mode.') + '</div>';
    if (runs.length) h += '<div class="uprow"><b class="cah">Kept runs</b>' + runs.map(function (x) {
      return '<div class="camode"><b>' + esc(x.mode) + '</b><span>car ' + (x.carAvg ? n(x.carAvg, 1) : '–') + ' l/100</span><span>tank ' + (x.gauge.ok ? '' : '~') + n(x.gauge.per100, 1) + ' l/100</span><span>' + n(x.gauge.mlMin) + ' ml/min</span><span>' + n(x.kmh) + ' km/h</span><span>' + n(x.km) + ' km</span><span>' + (x.climb == null ? '' : (x.climb > 0 ? '+' : '') + n(x.climb) + ' m') + '</span><span>' + when(x.at) + '</span></div>'; }).join('') +
      small('The estimate isn’t listed: it’s worked out from speed, rpm and slope, so it can’t see what a mode changes inside the engine.') + '</div>';
    return h;
  }

  // ---- Both GPS paths on a map: raw dots, nothing snapped or smoothed (owner, 2026-12-26) ----
  var tracks = [], trk = null, delArm = '', UCOL = '#4DA3FF', CCOL = '#FF9F45';
  function trackList() {
    var r = D.gps && D.gps.rec;
    return '<div class="uprow"><div class="uphead"><div class="upall"><b class="upst">' + (r ? 'Recording ' + Math.floor(r.s / 60) + ':' + two(r.s % 60) : 'Compare both on a map') + '</b>' + small(r ? r.unit + ' unit dots, ' + r.car + ' car dots' + (r.car ? '' : '. The car’s GPS isn’t arriving on time, so only the unit’s path is recorded.') : 'Records what each GPS really says: no route, no smoothing. The backup is off meanwhile. Stops by itself after 90 min.') + '</div>' +
      '<button class="chip ' + (r ? 'sure' : 'go') + '" data-rec="' + (r ? 'stop">Stop' : 'start">Record') + '</button></div>' +
      tracks.map(function (t) { return '<div class="uphead caTrk"><b>' + when(t.id) + ' · ' + n(t.min) + ' min</b><span class="upst">' + t.unit + ' / ' + t.car + ' dots</span><button class="chip" data-trk="' + t.id + '">Map</button><button class="chip' + (delArm === String(t.id) ? ' sure' : '') + '" data-tdel="' + t.id + '">' + (delArm === String(t.id) ? 'Tap again' : 'Delete') + '</button></div>'; }).join('') + '</div>';
  }
  function trackHtml() {
    return '<div class="catrk"><div id="trkMap" class="osm"></div><button class="chip trkback" data-t="back">◀ Back</button><div id="trkInfo" class="trkinfo"></div></div>';
  }
  function ll(p) { return [p[1] / 1e6, p[2] / 1e6]; }
  function trackFit() {
    var el = $('trkMap'); if (!el || !trk.d) return; var a = trk.d.unit.concat(trk.d.car).map(ll);
    if (a.length) { trk.v = Panels.fitView(a, el.clientWidth, el.clientHeight, 40, 70, 110, 18); trackDraw(); } trackInfo();
  }
  function trackReady() {
    mapGestures($('trkMap'), function () { return trk && trk.v; }, function (v) { trk.v = v; trackDraw(); }, 5, 21, { free: true, tap: function (x, y) {
      var best = null, bd = 32; (trk.on || []).forEach(function (k) { var d = Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)); if (d < bd) { bd = d; best = k; } });
      trk.sel = best && { who: best.who, i: best.i }; trackDraw(); trackInfo(); } });
    trackFit();
  }
  /** Where the other GPS was in that second: its newest dot up to then (a dot is only kept when the position changed). */
  function sibling() {
    var s = trk.sel; if (!s) return null; var o = s.who === 'unit' ? 'car' : 'unit', l = trk.d[o], t = trk.d[s.who][s.i][0], k = -1;
    for (var i = 0; i < l.length && l[i][0] <= t + 0.5; i++) k = i;
    return k < 0 ? null : { who: o, i: k };
  }
  function trackDraw() {
    var el = $('trkMap'); if (!el || !trk.v || !trk.d) return;
    var m = drawTiles(el, trk.v.z, trk.v.cx, trk.v.cy), w = el.clientWidth, h = el.clientHeight, s = '', on = trk.on = [], sib = sibling();
    [['unit', UCOL], ['car', CCOL]].forEach(function (g) {
      var px = -99, py = -99;
      trk.d[g[0]].forEach(function (p, i) {
        var q = m.p(p[1] / 1e6, p[2] / 1e6); if (q[0] < -10 || q[1] < -10 || q[0] > w + 10 || q[1] > h + 10) return;
        // Zoomed out, dots on top of each other are drawn once; zoom in and every one is there.
        if (Math.abs(q[0] - px) + Math.abs(q[1] - py) < 4) return; px = q[0]; py = q[1];
        on.push({ who: g[0], i: i, x: q[0], y: q[1] });
        s += '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="' + (g[0] === 'unit' ? 8 : 4.5) + '" fill="' + g[1] + '" stroke="#04060A" stroke-width="1.5"></circle>';
      });
    });
    var a = trk.sel, at = function (k) { var p = trk.d[k.who][k.i]; return m.p(p[1] / 1e6, p[2] / 1e6); }, ring = function (k, r) { var q = at(k); return '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="' + r + '" fill="' + (k.who === 'unit' ? UCOL : CCOL) + '" stroke="#FFFFFF" stroke-width="4"></circle>'; };
    if (a && sib) { var x = at(a), y = at(sib); s += '<path d="M' + x[0].toFixed(1) + ' ' + x[1].toFixed(1) + 'L' + y[0].toFixed(1) + ' ' + y[1].toFixed(1) + '" stroke="#FFFFFF" stroke-width="3"></path>' + ring(sib, 11); }
    if (a) s += ring(a, 13);
    m.svg.innerHTML = s;
  }
  function trackInfo() {
    var el = $('trkInfo'), d = trk && trk.d, h; if (!el) return;
    if (!d) h = 'Loading…';
    else if (!d.unit.length && !d.car.length) h = 'No positions in this recording.';
    else if (!trk.sel) h = '<span><b style="color:' + UCOL + '">● Unit ' + d.unit.length + '</b> &nbsp; <b style="color:' + CCOL + '">● Car ' + d.car.length + '</b></span><span>' + (d.car.length ? 'Tap a dot to see where the other one was in that second.' : 'The car’s GPS didn’t arrive on time. Tap a dot for its time.') + '</span>';
    else {
      var s = trk.sel, p = d[s.who][s.i], b = sibling(), q = b && d[b.who][b.i], prev = d[s.who][s.i - 1], old = q ? p[0] - q[0] : 0;
      h = '<span><b style="color:' + (s.who === 'unit' ? UCOL : CCOL) + '">' + (s.who === 'unit' ? 'Unit' : 'Car') + '</b> ' + new Date(d.id + p[0] * 1000).toLocaleTimeString('en-GB') + (p[3] > 0 ? ' · ±' + p[3] + ' m' : '') + (prev ? ' · ' + n(metres(ll(prev), ll(p))) + ' m in ' + n(p[0] - prev[0], 1) + ' s since its last dot' : '') + '</span>' +
        '<span>' + (q ? '<b>' + n(metres(ll(p), ll(q)), 1) + ' m apart</b> from the ' + (b.who === 'unit' ? 'unit' : 'car') + (old > 1.5 ? ', which hadn’t moved for ' + n(old, 1) + ' s' : '') : 'No position from the other one then') + '</span><div class="hg8"><button class="chip" data-t="prev">◀</button><button class="chip" data-t="next">▶</button></div>';
    }
    el.innerHTML = h; fixGaps(el);
  }
  function trackDo(k) {
    if (k === 'back') { trk = null; draw(true); poll(); return; }
    var s = trk.sel, l = s && trk.d[s.who]; if (!l) return;
    s.i = Math.max(0, Math.min(l.length - 1, s.i + (k === 'next' ? 1 : -1)));
    // Keep it in sight.
    var c = [lon2x(l[s.i][2] / 1e6, trk.v.z), lat2y(l[s.i][1] / 1e6, trk.v.z)], el = $('trkMap');
    if (Math.abs(c[0] - trk.v.cx) > el.clientWidth * 0.4 || Math.abs(c[1] - trk.v.cy) > el.clientHeight * 0.3) { trk.v.cx = c[0]; trk.v.cy = c[1]; }
    trackDraw(); trackInfo();
  }

  // ---- Which GPS is better: [name, key, unit, decimals, good enough up to] ----
  var scores = null, SCORE = [['First position after power-on', 'lockS', ' s', 0, 45], ['No position while driving', 'gapPct', ' %', 1, 2], ['Off the car’s speed', 'speed', ' km/h', 1, 3], ['Behind the car', 'lag', ' s', 1, 1], ['Beside the route', 'road', ' m', 0, 10], ['Jitter, driving', 'side', ' m', 1, 3], ['Jitter, parked', 'rest', ' m', 1, 5]];
  function scoreTable() {
    if (!scores) return '';
    function cell(s, r) { var v = s && s[r[1]]; return '<b style="color:' + (v == null ? '#8D9AAB' : v <= r[4] ? '#3DDC97' : v <= r[4] * 2 ? '#F2C46B' : '#FF6B6B') + '">' + (v == null ? '–' : n(v, r[3]) + r[2]) + '</b>'; }
    return '<div class="uprow"><b class="cah">Which GPS is better?</b><div class="cascore"><i>Since power-on</i><i>Unit</i><i>Car</i><i>Good</i>' + SCORE.map(function (r) { return '<span>' + r[0] + '</span>' + cell(scores.unit, r) + cell(scores.car, r) + '<i>≤ ' + r[4] + r[2] + '</i>'; }).join('') + '</div>' +
      small('Lower is better. “Behind the car” matters most at speed: 1 s is 28 m at 100 km/h. “Beside the route” only means something while you follow the route.' + (scores.car && scores.car.fixes ? '' : ' The car’s column fills once its GPS arrives without delay.')) + '</div>';
  }

  // ---- GPS backup, awake ----
  function gps() {
    var g = D.gps || {}, c = g.state === 'REAL' && (g.source !== 'BMW' || g.car) || g.source === 'BMW' && g.state === 'CAR' ? 'ok' : 'new';
    var src = g.source || 'AUTO', rec = g.rec, SRC = [['KSW', 'KSW only', 'Only what the unit’s GPS says. No help in tunnels.'], ['AUTO', 'Auto', 'The unit’s GPS, and help when it’s missing or worse than 50 m. Then it pauses every 20 s for 5 s to look for the unit’s GPS again.'], ['BMW', 'BMW', 'The car’s own GPS whenever it arrives, without pauses. Otherwise the unit’s.']];
    return '<div class="uprow"><b class="cah">GPS for Waze and all apps</b><div class="hg8 upbtns">' + SRC.map(function (s) { return '<button class="chip' + (s[0] === src ? ' sel' : '') + '" data-src="' + s[0] + '">' + s[1] + '</button>'; }).join('') + '</div>' +
      small(SRC.filter(function (s) { return s[0] === src; })[0][2]) + '<div class="camode on"><b>Now</b><span class="upst ' + c + '">' + esc(g.why || '–') + '</span></div>' +
      small('Unit’s GPS: ' + (g.age == null ? 'no fix yet' : '±' + n(g.acc) + ' m, ' + g.age + ' s ago') + ' · BMW’s GPS: ' + (g.car ? 'arriving' : 'not arriving, needs a live raw feed')) + (rec ? small('While recording, apps get the unit’s GPS.') : '') + (g.problem ? small(esc(g.problem)) : '') + '</div>' + trackList() +
      (src === 'AUTO' ? '<div class="uprow"><b class="cah">Auto takes the first that works</b>' + [['REAL', 'The unit’s GPS', '50 m or better'], ['CAR', 'The BMW’s GPS', g.car ? 'arriving' : 'not arriving'], ['TUNNEL', 'From speed and route', 'tunnels, up to 15 min'], ['', 'Last saved position', 'only after a start without GPS']].map(function (r, i) {
        return '<div class="camode' + (g.state === r[0] ? ' on' : '') + '"><b>' + (i + 1) + '. ' + r[1] + '</b><span>' + r[2] + '</span></div>'; }).join('') + '</div>' : '') + scoreTable();
  }
  var awake = null;
  function awakeTab() {
    var a = awake || {}, l = a.last, sure = Date.now() - armed < 5000;
    var h = '<div class="uprow"><div class="uphead"><div class="upall"><b class="upst">' + (a.phase ? esc(a.phase) + ' ' + (a.frames || 0) + ' messages' : 'Which modules are awake?') + '</b>' + small('Park, engine off, handbrake on. Lock the car, wait 20 minutes, then check: whatever is still listed may be draining the battery. Only works while this screen has power.') + '</div>' +
      (a.phase ? '' : '<button class="chip ' + (sure ? 'sure' : 'go') + '" data-awake="1">' + (sure ? 'Parked? Tap again' : 'Check now') + '</button>') + '</div>' + (a.problem || a.blocked ? '<span class="upst new">' + esc(a.problem || a.blocked) + '</span>' : '') +
      small('Afterwards the car’s readings and wheel buttons can be late for several minutes, maybe the reversing camera too. Don’t drive off until this page stops counting.') + '</div>';
    if (l) h += '<div class="uprow"><b class="cah">' + when(l.at) + ' · ' + l.modules.length + ' awake</b>' + (l.modules.map(function (m) { return '<div class="camode"><b>' + esc(m.name) + '</b><span>module ' + esc(m.id) + '</span><span>' + m.n + ' messages</span></div>'; }).join('') || small('None said it was awake.')) + small('Best estimate of what these messages mean.') + '</div>';
    return h;
  }

  function html() {
    if (trk) return trackHtml();
    if (!D) return '<div class="empty">The background part isn’t answering.</div>';
    return '<div class="vg10"><div class="hg8 upbtns">' + TABS.map(function (t) { return '<button class="sect' + (t === tab ? ' on' : '') + '" data-tab="' + t + '">' + t + '</button>'; }).join('') + '</div>' +
      (tab === 'Engine' ? engine() : tab === 'Charts' ? charts() : tab === 'Fuel test' ? burnTab() : tab === 'Refuels' ? fuelTab() : tab === 'GPS' ? gps() : awakeTab()) + '</div>';
  }
  function draw(force) { if (!open()) return; var h = html(); if (h === was && !force) return; was = h; var b = $('panelBody'), y = b.scrollTop; b.innerHTML = h; fixGaps(b); b.scrollTop = y; if (trk) trackReady(); }

  PANELS.Car = {
    title: 'Car',
    enter: function () { was = ''; setTimeout(poll, 0); },
    leave: function () { form = null; trk = null; },
    render: function () { draw(true); },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b) return; var g = function (k) { return b.getAttribute('data-' + k); }, f = g('f');
      if (g('tab')) { tab = g('tab'); form = null; $('panelBody').scrollTop = 0; poll(); }
      else if (g('range')) { range = +g('range'); poll(); }
      else if (g('mode')) { D.mode = g('mode'); act({ do: 'mode', mode: D.mode }); }
      else if (g('src')) { D.gps.source = g('src'); act({ do: 'source', source: g('src') }); }
      else if (g('awake')) { if (Date.now() - armed < 5000) { armed = 0; act({ do: 'awake' }); } else armed = Date.now(); }
      else if (g('edit')) { fuel.forEach(function (x) { if (String(x.id) === g('edit')) edit(x); }); $('panelBody').scrollTop = 0; }
      else if (g('no')) act({ do: 'answer', id: +g('no'), what: 'no' });
      else if (g('rec')) act({ do: 'track', what: g('rec') });
      else if (g('trk')) { trk = { id: +g('trk'), sel: null, v: null }; if (Host) Host.car('track ' + g('trk')); }
      else if (g('tdel')) { if (delArm === g('tdel')) { act({ do: 'track', what: 'delete', id: +delArm }); delArm = ''; } else delArm = g('tdel'); }
      else if (g('t')) { trackDo(g('t')); return; }
      else if (g('burn')) act({ do: 'burn', what: g('burn') });
      else if (f === 'close') form = null;
      else if (f === 'save') { if (form.litres || form.price || form.total) { act({ do: 'fill', id: form.id, litres: parseFloat(form.litres) || undefined, price: parseFloat(form.price) || undefined, total: parseFloat(form.total) || undefined }); form = null; } }
      else if (f && f.indexOf('at:') === 0) form.at = f.slice(3);
      else if (f && f.indexOf('k:') === 0) key(f.slice(2));
      draw(true);
    }
  };

  // ---- Over any page: too hot, turbo cool-down, a refuel without a price. Questions only while standing. ----
  function card() {
    var el = $('carAsk'), k = '', h = '', still = D && !(D.speed > 5), q = D && D.ask;
    if (D && (D.hot === 'STOP' || D.hot === 'WARM')) { var a = advice(); k = 'hot' + D.hot; h = '<span class="t">' + a[1] + '</span><span class="i">' + a[2] + '</span><div class="b"><button class="chip" data-c="hide">OK</button></div>'; }
    else if (D && D.live && still && D.rpm > 300 && D.gear === 'P' && D.cooldown && !open()) { k = 'cool' + D.cooldown; h = '<span class="t">Let it idle ' + D.cooldown + ' s</span><span class="i">The turbo is still hot. Then switch off.</span><div class="b"><button class="chip" data-c="hide">Hide</button></div>'; }
    else if (q && still && !(open() && tab === 'Refuels')) { k = 'ask' + q.id + n(q.gaugeL); h = '<span class="t">Refuelled about ' + n(q.gaugeL) + ' l?</span><span class="i">Add litres, price per litre or the total. Any two are enough.</span><div class="b"><button class="chip" data-c="no">No</button><button class="chip" data-c="later">Later</button><button class="chip go" data-c="add">Add price</button></div>'; }
    if (Date.now() < hideUntil && k.indexOf('ask')) k = '';
    if (el.getAttribute('data-k') === k) return; el.setAttribute('data-k', k); el.style.display = k ? 'flex' : 'none'; if (!k) return;
    el.innerHTML = h; fixGaps(el);
  }
  $('carAsk').addEventListener('click', function (e) {
    var b = e.target.closest('[data-c]'); if (!b) return; var c = b.getAttribute('data-c'), q = D && D.ask;
    if (c === 'hide') hideUntil = Date.now() + 5 * 60000;
    else if (q && (c === 'no' || c === 'later')) { act({ do: 'answer', id: q.id, what: c }); D.ask = null; }
    else if (q && c === 'add') { tab = 'Refuels'; edit(q); var f = form; openPanel('Car'); form = f; draw(true); }
    card();
  });
  timer = setTimeout(poll, 8000);
  return {
    on: function (json) {
      var d = d0(json); if (!d) { if (open()) { D = null; draw(); } return; }
      D = d; if (d.chart) chart = d.chart; if (d.modes) modes = d.modes; if (d.fuel) fuel = d.fuel; if (d.awake) awake = d.awake; if (d.burn) burn = d.burn; if (d.scores) scores = d.scores; if (d.tracks) tracks = d.tracks; if (d.track && trk && d.track.id === trk.id) { trk.d = d.track; trackFit(); was = ''; }
      card(); draw();
    }
  };
})();
