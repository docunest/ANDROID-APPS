/* Which GPS Waze and the other apps get: a setting on the GPS page (owner, 2026-12-26), and beside it the comparison of both:
   paths on a map, scores. Numbers come with the Car app's (core/CarFeed.kt, PositionBackup.kt); rules: dock/docs/CAR-APP.md. */
'use strict';
var GpsPick = (function () {
  var G = null, raw = false, starts = [], was = '', timer = 0;
  var SRC = [['KSW', 'KSW only', 'Only what the unit’s GPS says. No help in tunnels.'], ['AUTO', 'Auto', 'The unit’s GPS. When it’s missing for 3 s or worse than 50 m: the BMW’s, through the whole tunnel. Else speed and route, up to 15 min.'], ['BMW', 'BMW', 'The car’s own GPS whenever it arrives, without pauses. Otherwise the unit’s.']];
  function n(x, d) { return x == null || isNaN(x) ? '–' : (+x).toFixed(d || 0); }
  function when(t) { var d = new Date(t); return d.getDate() + '.' + two(d.getMonth() + 1) + ' ' + hhmm(t); }
  function small(t) { return '<span class="upnote">' + t + '</span>'; }
  function open() { return S.panel === 'GpsCompare'; }
  function ask() { if (Host && Host.car) Host.car(!open() ? '' : !trk ? 'gps' : trk.live && trk.d ? 'trackLive ' + trk.d.unit.length + ' ' + trk.d.car.length : ''); }
  function act(o) { if (Host && Host.carDo) Host.carDo(JSON.stringify(o)); clearTimeout(timer); timer = setTimeout(ask, 400); }

  // ---- The setting on the GPS page ----
  function pick() {
    var el = $('gpsPick'), src = G && G.source, h;
    if (!G) h = '<span class="fixhead">GPS for all apps</span><span class="fixtext">The background part isn’t answering.</span>';
    else h = '<span class="fixhead">GPS for all apps</span><div class="hg8">' + SRC.map(function (s) { return '<button class="chip' + (s[0] === src ? ' sel' : '') + '" data-src="' + s[0] + '" aria-pressed="' + (s[0] === src) + '">' + s[1] + '</button>'; }).join('') + '<button class="chip" data-cmp="1">Compare</button></div>' +
      '<span class="fixtext">' + SRC.filter(function (s) { return s[0] === src; })[0][2] + '</span><span class="fixtext">Now: <b style="color:' + (src === 'BMW' ? G.state === 'CAR' : G.state === 'REAL') + '">' + esc(G.rec ? 'the unit’s, while recording' : G.why) + '</b>' + (G.problem ? '. ' + esc(G.problem) : '') + '</span>';
    h = h.replace('color:true', 'color:#3DDC97').replace('color:false', 'color:#F2C46B');
    if (el.getAttribute('data-h') === h) return; el.setAttribute('data-h', h); el.innerHTML = h; fixGaps(el);
  }
  $('gpsPick').addEventListener('click', function (e) {
    var b = e.target.closest('button'); if (!b) return;
    if (b.getAttribute('data-cmp')) { openPanel('GpsCompare'); return; }
    G.source = b.getAttribute('data-src'); act({ do: 'source', source: G.source }); pick();
  });

  // ---- Both GPS paths on a map: raw dots, nothing snapped or smoothed (owner, 2026-12-26) ----
  var tracks = [], trk = null, delArm = '', UCOL = '#4DA3FF', CCOL = '#FF9F45';
  function trackList() {
    var r = G && G.rec;
    return '<div class="uprow"><div class="uphead"><div class="upall"><b class="upst">' + (r ? 'Recording ' + Math.floor(r.s / 60) + ':' + two(r.s % 60) : 'Compare both on a map') + '</b>' + small(r ? r.unit + ' unit dots, ' + r.car + ' car dots' + (r.car ? '' : '. ' + noCar()) : 'Records what each GPS really says: no route, no smoothing. The backup is off meanwhile. Stops by itself after 90 min.') + '</div>' +
      '<button class="chip ' + (r ? 'sure' : 'go') + '" data-rec="' + (r ? 'stop">Stop' : 'start">Record') + '</button>' + (r ? '<button class="chip" data-live="1">Live map</button>' : '') + '</div>' +
      tracks.map(function (t) { return '<div class="uphead caTrk"><b>' + when(t.id) + ' · ' + n(t.min) + ' min</b><span class="upst">' + t.unit + ' / ' + t.car + ' dots</span><button class="chip" data-trk="' + t.id + '">Map</button><button class="chip' + (delArm === String(t.id) ? ' sure' : '') + '" data-tdel="' + t.id + '">' + (delArm === String(t.id) ? 'Tap again' : 'Delete') + '</button></div>'; }).join('') + '</div>';
  }
  /** Seconds from power-on, newest first: did the early start help, and what did it cost? */
  function startList() {
    if (!starts.length) return '';
    function s(x) { return x == null ? '–' : n(x) + ' s'; }
    return '<div class="uprow"><b class="cah">After power-on</b>' + starts.map(function (x) { return '<div class="camode"><b>' + when(x.at) + '</b><span style="color:' + UCOL + '">unit ' + s(x.unit) + '</span><span style="color:' + CCOL + '">BMW ' + s(x.bmw) + '</span><span>' + (x.apart == null ? '' : n(x.apart) + ' m apart') + '</span><span>raw data ' + s(x.raw) + '</span><span>buttons paused ' + s(x.ksw) + '</span></div>'; }).join('') +
      small('First position of each GPS. The BMW’s may have been ready earlier: we only see it once the raw data runs.') + '</div>';
  }
  /** Why there's no BMW position. */
  function noCar() { return raw ? 'Waiting for the BMW’s first position.' : 'The BMW’s GPS isn’t arriving yet: it starts by itself after power-on, or once the car stands with the handbrake on for a few seconds.'; }
  /** The recording that runs, dot by dot; it follows the car until the map is moved. */
  function goLive() { trk = { live: true, follow: true, id: 0, sel: null, v: null, d: { id: 0, unit: [], car: [] } }; }
  function trackHtml() {
    return '<div class="catrk"><div id="trkMap" class="osm"></div><div class="trkback hg8"><button class="chip" data-t="back">◀ Back</button>' + (trk.live ? '<button class="chip" data-t="follow">Follow</button><button class="chip sure" data-rec="stop">Stop</button>' : '') + '</div><div id="trkInfo" class="trkinfo"></div></div>';
  }
  function ll(p) { return [p[1] / 1e6, p[2] / 1e6]; }
  function trackFit() {
    var el = $('trkMap'); if (!el || !trk.d || trk.live && trk.v) { if (el && trk.v) trackDraw(); trackInfo(); return; } var a = trk.d.unit.concat(trk.d.car).map(ll);
    if (a.length) { trk.v = Panels.fitView(a, el.clientWidth, el.clientHeight, 40, 70, 110, 18); trackDraw(); } trackInfo();
  }
  function trackReady() {
    mapGestures($('trkMap'), function () { return trk && trk.v; }, function (v) { trk.v = v; trk.follow = false; trackDraw(); }, 5, 21, { free: true, tap: function (x, y) {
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
  function liveOn(t) {
    var d = trk.d; if (d.id !== t.id) { if (d.id || t.u || t.c) { trk.d = { id: t.id, unit: [], car: [] }; if (t.u || t.c) return; } trk.d.id = trk.id = t.id; d = trk.d; }
    if (t.u !== d.unit.length || t.c !== d.car.length) return; // an answer that was overtaken by the next
    d.unit = d.unit.concat(t.unit); d.car = d.car.concat(t.car);
    var u = d.unit[d.unit.length - 1], c = d.car[d.car.length - 1], p = u && c ? (u[0] >= c[0] - 3 ? u : c) : u || c, el = $('trkMap'); if (!p || !el) { trackInfo(); return; }
    if (trk.follow || !trk.v) { var z = trk.v ? trk.v.z : 18; trk.v = { z: z, cx: lon2x(p[2] / 1e6, z), cy: lat2y(p[1] / 1e6, z) }; }
    trackDraw(); if (!trk.sel) trackInfo();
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
    else if (trk.live && !trk.sel) { var lu = d.unit[d.unit.length - 1], lc = d.car[d.car.length - 1]; h = '<span><b style="color:' + UCOL + '">● Unit ' + d.unit.length + '</b> &nbsp; <b style="color:' + CCOL + '">● BMW ' + d.car.length + '</b>' + (lu && lc && Math.abs(lu[0] - lc[0]) < 3 ? ' &nbsp; now <b>' + n(metres(ll(lu), ll(lc)), 1) + ' m</b> apart' : '') + '</span><span>' + (d.car.length ? 'Live. Tap a dot to compare that second.' : noCar()) + '</span>'; }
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
    if (k === 'follow') { trk.follow = true; trk.sel = null; if (trk.v) trk.v.z = 18; ask(); trackInfo(); return; }
    if (k === 'back') { trk = null; draw(true); ask(); return; }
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
      small('Lower is better. “Behind the car” matters most at speed: 1 s is 28 m at 100 km/h. “Beside the route” only means something while you follow the route.' + (scores.car && scores.car.fixes ? '' : ' ' + noCar())) + '</div>';
  }

  function html() {
    if (trk) return trackHtml();
    if (!G) return '<div class="empty">The background part isn’t answering.</div>';
    return '<div class="vg10">' + trackList() + startList() + scoreTable() + '</div>';
  }
  function draw(force) { if (!open()) return; var h = html(); if (h === was && !force) return; was = h; var b = $('panelBody'), y = b.scrollTop; b.innerHTML = h; fixGaps(b); b.scrollTop = y; if (trk) trackReady(); }
  function poll() { if (!open()) return; ask(); setTimeout(poll, 1000); }

  PANELS.GpsCompare = {
    title: 'Compare GPS',
    enter: function () { was = ''; trk = null; setTimeout(poll, 0); },
    leave: function () { trk = null; delArm = ''; },
    render: function () { draw(true); },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b) return; var g = function (k) { return b.getAttribute('data-' + k); };
      if (g('rec')) { act({ do: 'track', what: g('rec') }); if (g('rec') === 'start') goLive(); else { if (trk) trk = null; } }
      else if (g('live')) goLive();
      else if (g('trk')) { trk = { id: +g('trk'), sel: null, v: null }; if (Host) Host.car('track ' + g('trk')); }
      else if (g('tdel')) { if (delArm === g('tdel')) { act({ do: 'track', what: 'delete', id: +delArm }); delArm = ''; } else delArm = g('tdel'); }
      else if (g('t')) { trackDo(g('t')); return; }
      draw(true);
    }
  };
  pick();
  return {
    ask: ask,
    /** Another position than the unit's is given right now: opening the page mustn't start the GPS doctor, which would take it away. */
    holds: function () { return !!G && G.state !== 'REAL'; },
    on: function (d) {
      G = d.gps || G; raw = !!d.raw; if (d.starts) starts = d.starts; if (d.trackNew && trk && trk.live) liveOn(d.trackNew); if (d.scores) scores = d.scores; if (d.tracks) tracks = d.tracks;
      if (d.track && trk && d.track.id === trk.id) { trk.d = d.track; trackFit(); }
      pick(); draw();
    }
  };
})();
