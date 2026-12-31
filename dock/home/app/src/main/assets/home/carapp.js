/* "Car" app (owner, 2026-12-26): warm-up and heat, cool-down before switching off, charts, driving score, refuels,
   what keeps the car awake. Numbers: core/CarFeed.kt; what's measured and what's estimated: dock/docs/CAR-APP.md. */
'use strict';
var CarApp = (function () {
  var TABS = ['Engine', 'Trip cost', 'Drives', 'G-force', 'Sensors', 'Charts', 'Fuel test', 'Refuels', 'Awake', 'Teach'], tab = 'Engine', D = null, timer = 0, range = 30, was = '', form = null, hideUntil = 0, armed = 0;
  var RANGES = [[30, '30 min'], [120, '2 h'], [480, '8 h'], [1440, '24 h'], [10080, '7 days']];
  function n(x, d) { return x == null || isNaN(x) ? '–' : (+x).toFixed(d || 0); }
  function money(x) { return x == null ? '–' : (+x).toFixed(2) + ' €'; }
  function when(t) { var d = new Date(t); return d.getDate() + '.' + two(d.getMonth() + 1) + ' ' + hhmm(t); }
  function small(t) { return '<span class="upnote">' + t + '</span>'; }
  function stat(l, v, c) { return '<div class="stat"><span>' + l + '</span><b' + (c ? ' style="color:' + c + '"' : '') + '>' + v + '</b></div>'; }
  function open() { return S.panel === 'Car'; }
  function want() { return !open() ? '' : tab === 'Charts' ? 'chart ' + range : tab === 'Refuels' ? 'fuel' : tab === 'Fuel test' ? 'burn' : tab === 'Awake' ? 'awake' : tab === 'Teach' ? 'teach' : tab === 'Drives' ? (rep ? (rep.d ? '' : 'replay ' + rep.from + ' ' + rep.to) : 'drives') : tab === 'G-force' ? 'sprint' : tab === 'Sensors' ? 'sensors' : tab === 'Trip cost' ? planAsk() : ''; }
  function poll() {
    clearTimeout(timer);
    if (Host && Host.car) { Host.car(want()); if (open() && tab === 'Charts') Host.car('modes'); }
    timer = setTimeout(poll, open() ? (tab === 'Charts' || tab === 'Trip cost' ? 5000 : 1000) : D && D.live ? 1500 : 5000);
  }
  function act(o) { if (Host && Host.carDo) Host.carDo(JSON.stringify(o)); clearTimeout(timer); timer = setTimeout(poll, 400); }

  // ---- G-force: the dot goes where you are pushed. Asked eight times a second, only while the page is open. ----
  var G = { x: 0, y: 0, at: 0, kw: 0, up: 0, down: 0, left: 0, right: 0, trail: [] }, gTimer = 0, R = 150, FULL = 0.8;
  function gAsk() { clearTimeout(gTimer); if (!open() || tab !== 'G-force') return; if (Host && Host.car) Host.car('g'); gTimer = setTimeout(gAsk, 125); }
  function gOn(d) {
    G.kw = d.kw || 0; G.rpm = d.rpm || 0; G.gear = d.gear; G.kmh = d.kmh || 0;
    if (d.g) {
      var f = d.g[0], s = d.g[1]; G.at = Date.now(); G.x += (s - G.x) * 0.5; G.y += (f - G.y) * 0.5;
      G.up = Math.max(G.up, -G.y); G.down = Math.max(G.down, G.y); G.right = Math.max(G.right, G.x); G.left = Math.max(G.left, -G.x);
      G.trail.push([G.x, G.y]); if (G.trail.length > 24) G.trail.shift();
    }
    gDraw();
  }
  function gPos(x, y) { var l = Math.sqrt(x * x + y * y), k = l > FULL ? FULL / l : 1; return [(180 + x * k / FULL * R).toFixed(1), (180 + y * k / FULL * R).toFixed(1)]; }
  function gDraw() {
    var dot = $('gDot'); if (!dot) return; var p = gPos(G.x, G.y), live = Date.now() - G.at < 2000, t = Math.sqrt(G.x * G.x + G.y * G.y);
    dot.setAttribute('transform', 'translate(' + p[0] + ' ' + p[1] + ')'); dot.setAttribute('opacity', live ? 1 : 0.25);
    $('gTrail').setAttribute('points', G.trail.map(function (q) { return gPos(q[0], q[1]).join(','); }).join(' '));
    $('gNow').textContent = live ? t.toFixed(2) + ' g' : '–'; $('gKw').textContent = n(G.kw) + ' kW';
    var rp = G.rpm || 0, c = rp > 4200 ? '#FF6B6B' : rp > 2800 ? '#F2C46B' : '#3DDC97'; $('gGear').textContent = G.gear || '–'; $('gGear').style.color = rp > 4200 ? c : '';
    $('gRev').style.width = Math.min(100, rp / 50) + '%'; $('gRev').style.background = c; $('gRpm').textContent = n(rp) + ' rpm' + (rp > 4200 ? ' · shift up' : '');
    $('gSay').textContent = !live ? 'Waiting for the raw car data' : t < 0.05 ? 'Steady' : Math.abs(G.y) > Math.abs(G.x) ? (G.y > 0 ? 'Speeding up' : 'Braking') : (G.x > 0 ? 'Left bend' : 'Right bend');
    ['up', 'down', 'left', 'right'].forEach(function (k) { $('g_' + k).textContent = G[k].toFixed(2); });
  }
  function gTab() {
    var ring = [0.2, 0.4, 0.6, 0.8].map(function (g) { var r = g / FULL * R; return '<circle cx="180" cy="180" r="' + r + '" fill="none" stroke="rgba(255,255,255,' + (g === 0.8 ? 0.35 : 0.14) + ')" stroke-width="2"></circle><text x="' + (184 + r * 0.7) + '" y="' + (176 - r * 0.7) + '" fill="#8D9AAB" font-size="16">' + g + '</text>'; }).join('');
    return '<div class="uprow gforce"><svg width="360" height="360" viewBox="0 0 360 360" role="img" aria-label="Forces on you now">' + ring +
      '<path d="M180 30V330M30 180H330" stroke="rgba(255,255,255,0.14)" stroke-width="2"></path><polyline id="gTrail" fill="none" stroke="#2E8BFF" stroke-width="5" stroke-linejoin="round" stroke-linecap="round" opacity="0.55"></polyline>' +
      '<g id="gDot"><circle r="19" fill="#2E8BFF"></circle><circle r="19" fill="none" stroke="#FFFFFF" stroke-width="4"></circle></g></svg>' +
      '<div class="gside"><b id="gNow">–</b><span id="gSay"></span><b id="gKw" class="gkw"></b><div class="grev"><b id="gGear">–</b><div><div class="cabar"><i id="gRev"></i></div><span id="gRpm"></span></div></div><div class="castats">' + [['up', 'Braking'], ['down', 'Speeding up'], ['left', 'Right bends'], ['right', 'Left bends']].map(function (k) {
        return '<div class="stat"><span>Most, ' + k[1].toLowerCase() + '</span><b id="g_' + k[0] + '"></b></div>'; }).join('') + '</div><button class="chip" data-greset="1">Start again</button></div></div>' + small('The dot goes where you are pushed: forward when braking, right in a left bend. Hills count too. The scale is about right, not calibrated.');
  }

  // ---- Timer: measured by itself, best kept ----
  var sprint = null, SP = { '0-50': ['0–50', ' s', 1], '0-100': ['0–100', ' s', 1], '80-120': ['80–120', ' s', 1], '100-0': ['Braking 100–0', ' m', 0] };
  function sprintBox() { return !sprint ? '' : '<div class="uprow"><b class="cah">Timer</b><div class="castats">' + sprint.map(function (x) { var s = SP[x.k]; return stat(s[0], x.last == null ? '–' : n(x.last, s[2]) + s[1]) + stat('Best', x.best == null ? '–' : n(x.best, s[2]) + s[1], x.best != null && x.last === x.best ? '#3DDC97' : ''); }).join('') + '</div>' + small('Measured by itself whenever you happen to do one, by the car’s own speed.') + '</div>'; }

  // ---- Drives: a report after each, and what the dashboard warned about ----
  var drives = null, driveNow = null, dash = [];
  function drive(d, now) {
    return '<div class="uprow"><div class="uphead"><button class="chip" data-rep="' + d.from + ' ' + d.to + '" style="order:9">Map</button><b>' + (now ? 'This drive, since ' + hhmm(d.from) : when(d.from) + ' – ' + hhmm(d.to)) + '</b><span class="upst">' + (d.tow ? 'With the caravan · ' : '') + esc(d.mode || '') + '</span></div><div class="castats">' +
      stat('Distance', n(d.km, 1) + ' km') + stat('Driving', dur(d.min)) + stat('Fuel', '~' + n(d.l, 1) + ' l') + stat('Cost', d.eur == null ? '–' : '~' + money(d.eur)) + stat('Per 100 km', d.per100 == null ? '–' : '~' + n(d.per100, 1) + ' l') + stat('Average', d.avg == null ? '–' : n(d.avg) + ' km/h') +
      stat('Climbed', n(d.up || 0) + ' m') + stat('Score', d.score == null ? '–' : n(d.score)) + (d.oil ? stat('Hottest oil', n(d.oil) + '°') : '') + (d.coolant ? stat('Hottest coolant', n(d.coolant) + '°') : '') + (d.idleMin >= 3 ? stat('Idling', dur(d.idleMin)) : '') + (d.slips ? stat('Wheel slips', n(d.slips)) : '') + (d.sways ? stat('Caravan sway', n(d.sways), '#FF6B6B') : '') + '</div></div>';
  }
  // Replay: the drive on the map, coloured by one value; a tap shows everything at that moment.
  var rep = null, REP = [['Speed', 3, ' km/h', [30, 60, 90, 110]], ['Fuel', 4, ' l/h', [2, 5, 9, 15]], ['Engine load', 5, ' %', [15, 35, 55, 75]], ['Force', 6, ' g', [8, 15, 25, 35]]], RC = ['#4DA3FF', '#3DDC97', '#F2E46B', '#FF9F45', '#FF5C5C'];
  function repHtml() {
    return '<div class="catrk"><div id="repMap" class="osm"></div><div class="trkback hg8"><button class="chip" data-r="back">◀ Back</button>' + REP.map(function (r, i) { return '<button class="chip' + (i === rep.k ? ' sel' : '') + '" data-r="' + i + '">' + r[0] + '</button>'; }).join('') + '</div><div id="repInfo" class="trkinfo"></div></div>';
  }
  function repBin(p) { var L = REP[rep.k][3], v = p[REP[rep.k][1]], i = 0; while (i < 4 && v >= L[i]) i++; return i; }
  function repDraw() {
    var el = $('repMap'), d = rep && rep.d; if (!el || !d || !rep.v) return; var m = drawTiles(el, rep.v.z, rep.v.cx, rep.v.cy), s = '', run = '', c = -1, q0 = null;
    function end() { if (run) s += '<path d="' + run + '" fill="none" stroke="' + RC[c] + '" stroke-width="7" stroke-linejoin="round" stroke-linecap="round"></path>'; run = ''; }
    rep.on = d.map(function (p, i) {
      var q = m.p(p[1] / 1e6, p[2] / 1e6), b = repBin(p), gap = i && p[0] - d[i - 1][0] > 60; if (gap) { end(); q0 = null; c = b; }
      if (b !== c) { end(); c = b; if (q0) run = 'M' + q0[0].toFixed(1) + ' ' + q0[1].toFixed(1); }
      run += (run ? 'L' : 'M') + q[0].toFixed(1) + ' ' + q[1].toFixed(1); q0 = q; return q; });
    end(); var a = rep.sel == null ? null : rep.on[rep.sel]; if (a) s += '<circle cx="' + a[0].toFixed(1) + '" cy="' + a[1].toFixed(1) + '" r="12" fill="#04060A" stroke="#FFFFFF" stroke-width="4"></circle>';
    m.svg.innerHTML = s;
  }
  function repInfo() {
    var el = $('repInfo'), d = rep && rep.d, h; if (!el) return; var R = REP[rep.k], f = rep.k === 3 ? 100 : 1, p = d && d[rep.sel];
    if (!d) h = 'Loading…'; else if (!d.length) h = 'No positions were kept for this drive. They are from version 2.227 on.';
    else if (p) h = '<b>' + hhmm(rep.from + p[0] * 1000) + '</b><span class="upall">' + n(p[3]) + ' km/h · ' + n(p[4], 1) + ' l/h · load ' + n(p[5]) + ' % · ' + n(p[6] / 100, 2) + ' g' + (p[7] == null ? '' : ' · ' + n(p[7]) + ' m high') + '</span><button class="chip" data-r="prev" aria-label="Before">‹</button><button class="chip" data-r="next" aria-label="After">›</button>';
    else h = RC.map(function (c, i) { return '<span style="color:' + c + '">● ' + (i === 4 ? 'over ' + n(R[3][3] / f, rep.k === 3 ? 2 : 0) + R[2] : 'to ' + n(R[3][i] / f, rep.k === 3 ? 2 : 0)) + '</span>'; }).join('') + '<span>Tap the line</span>';
    el.innerHTML = '<div class="repline">' + h + '</div>';
  }
  function repReady() {
    var el = $('repMap'), d = rep.d; if (!el) return;
    mapGestures(el, function () { return rep && rep.v; }, function (v) { rep.v = v; repDraw(); }, 5, 20, { free: true, tap: function (x, y) {
      var best = null, bd = 40; (rep.on || []).forEach(function (q, i) { var k = Math.sqrt((q[0] - x) * (q[0] - x) + (q[1] - y) * (q[1] - y)); if (k < bd) { bd = k; best = i; } }); rep.sel = best; repDraw(); repInfo(); } });
    if (d && d.length && !rep.v) rep.v = Panels.fitView(d.map(function (p) { return [p[1] / 1e6, p[2] / 1e6]; }), el.clientWidth, el.clientHeight, 40, 80, 80, 17);
    repDraw(); repInfo();
  }
  function repDo(k) {
    if (k === 'back') rep = null; else if (k === 'prev' || k === 'next') { rep.sel = Math.max(0, Math.min(rep.d.length - 1, rep.sel + (k === 'next' ? 1 : -1))); repDraw(); repInfo(); return; } else rep.k = +k;
    was = ''; draw(true); if (!rep) poll();
  }

  function drivesTab() {
    if (!drives) return '<div class="empty">Loading…</div>';
    var h = driveNow && driveNow.km > 0.1 ? drive(driveNow, true) : '';
    h += drives.map(function (d) { return drive(d); }).join('') || (h ? '' : '<div class="empty">The first report comes when you start again after a drive.</div>');
    return h + '<div class="uprow"><b class="cah">Dashboard warnings</b>' + (dash.length ? dash.map(function (w) { return '<div class="camode"><b' + (w.now ? ' style="color:#F2C46B"' : '') + '>' + esc(w.name) + '</b><span>' + (w.now ? 'on now, since ' : '') + when(w.at) + '</span><span>' + n(w.kmh) + ' km/h</span><span>oil ' + n(w.oil) + '°</span><span>coolant ' + n(w.coolant) + '°</span></div>'; }).join('') : small('None since this was added.')) +
      small('? = the name comes from a public list, not proven on your car. A number: not known yet; tell Claude what the dashboard said.') + '</div>';
  }

  // ---- Trip cost (owner, 2026-12-29): what a speed costs and saves, in litres and euros at the last refuel's price ----
  var P = { what: 'route', by: -1, g: 4, km: 5, up: 80, down: 100, hi: 120, lo: 80, len: 2 }, plan = null;
  var LIM = { g: [1, 12, 1], km: [1, 30, 1], up: [40, 130, 5], down: [40, 130, 5], hi: [50, 130, 10], lo: [30, 120, 10], len: [0.5, 20, 0.5], by: [0, 1425, 15] };
  function planAsk() { return 'plan ' + (P.what === 'hill' ? ['hill', P.g, P.km, P.up, P.down] : P.what === 'steps' ? ['steps', P.hi, P.lo, P.len] : ['route', P.by]).join(' '); }
  function hm(m) { return two(Math.floor(m / 60)) + ':' + two(m % 60); }
  function dur(m) { m = Math.round(m); return m < 60 ? m + ' min' : Math.floor(m / 60) + ' h ' + two(m % 60); }
  function eur(l) { return plan && plan.price ? ' · ' + (l * plan.price).toFixed(2) + ' €' : ''; }
  function cost(l) { return n(l, 1) + ' l' + eur(l); }
  function step(k, label, v) { return '<div class="castep"><span>' + label + '</span><button class="chip" data-p="' + k + ':-1" aria-label="' + label + ' less">−</button><b>' + v + '</b><button class="chip" data-p="' + k + ':1" aria-label="' + label + ' more">+</button></div>'; }
  function left(m) { return m < 0 ? ['closed', '#FF6B6B'] : m < 30 ? [m + ' min left', '#F2C46B'] : m >= 1440 ? ['open', '#3DDC97'] : [dur(m) + ' left', '#3DDC97']; }
  /** One sentence: is hurrying worth it? */
  function verdict(p) {
    var r = p.rows, a = r[0], z = r[r.length - 1], pick = r.filter(function (x) { return x.kmh === p.pick; })[0], end = p.deadline ? hhmm(p.deadline) : p.shop ? p.shop + ' closes' : '';
    if (z.min > a.min - 3) return ['Speed hardly matters here', 'The roads on this route are slower than that: ' + z.kmh + ' saves ' + n(a.min - z.min) + ' min.'];
    if (!pick) return ['Every 10 km/h more saves less and costs more', a.kmh + ' to ' + r[1].kmh + ': ' + n(r[1].saved) + ' min earlier for ' + cost(r[1].more) + '.'];
    if (pick.margin < 0) return ['Too late at every speed', 'Hurrying gains nothing. ' + a.kmh + ' is the cheapest.'];
    if (pick.margin < 30) return [pick.kmh + ' gets you there just in time', 'Only ' + pick.margin + ' min before ' + end + ', arriving ' + hhmm(pick.at) + '.'];
    return [pick.kmh + ' is enough', (pick.margin >= 1440 ? 'It’s open whenever you arrive' : dur(pick.margin) + ' before ' + end) + ', arriving ' + hhmm(pick.at) + '. Faster only gets you there sooner.'];
  }
  function routeCost(p) {
    if (p.none) return '<div class="empty">' + esc(p.none) + '</div>';
    var v = verdict(p), m = p.rows.some(function (r) { return r.margin != null; });
    return '<div class="uprow"><div class="upall"><b class="upst cahead">' + esc(v[0]) + '</b>' + small(esc(v[1])) + '</div></div><div class="uprow"><b class="cah">' + esc(p.to) + ' · ' + n(p.km) + ' km left' + (p.hills ? ' · climbs ' + p.up + ' m, drops ' + p.down + ' m' : '') + '</b>' +
      '<div class="catab" role="table"><div class="catr cath" role="row"><span>Speed</span><span>Arrive</span><span>Drive</span>' + (m ? '<span>Before closing</span>' : '') + '<span>Fuel</span><span>10 km/h more</span><span>An hour saved</span><span>Tank then</span></div>' +
      p.rows.map(function (r) { var q = r.margin == null ? null : left(r.margin);
        return '<div class="catr' + (r.kmh === p.pick ? ' on' : '') + '" role="row"><b>' + r.kmh + '</b><b>' + hhmm(r.at) + '</b><span>' + dur(r.min) + '</span>' + (m ? '<span' + (q ? ' style="color:' + q[1] + '">' + q[0] : '>–') + '</span>' : '') + '<span>' + cost(r.l) + '</span><span>' +
          (r.saved == null ? '' : r.saved < 0.5 ? 'saves nothing' : '−' + n(r.saved) + ' min, +' + cost(Math.max(0, r.more))) + '</span><span>' + (r.lPerH == null ? '' : cost(Math.max(0, r.lPerH))) + '</span><span' + (r.tank != null && r.tank < 6 ? ' style="color:#FF6B6B">' : '>') + (r.tank == null ? '–' : r.tank < 6 ? 'refuel on the way' : '~' + n(r.tank) + ' l') + '</span></div>'; }).join('') + '</div></div>' +
      '<div class="uprow">' + step('by', 'Be there by', P.by < 0 ? (p.shop ? 'closing time' : 'any time') : hm(P.by)) + (P.by >= 0 ? '<button class="chip" data-p="by:x">' + (p.shop ? 'Use closing time' : 'Any time') + '</button>' : '') + '</div>' +
      small('Cruising speed where the road allows it, without traffic and stops: Waze knows the traffic.' + (p.hills ? '' : ' Hills on this route aren’t known yet, so it’s counted as flat.') + (p.rough ? ' Only the average speed of this road is known.' : ''));
  }
  function ways(p, base) {
    var a = p.ways[base || 0];
    return '<div class="catab" role="table"><div class="catr cath" role="row"><span class="wide">Way of driving</span><span>Time</span><span>Fuel</span><span>Against the first</span></div>' + p.ways.map(function (w, i) {
      var dm = w.min - a.min, dl = w.l - a.l; return '<div class="catr" role="row"><span class="wide"><b>' + esc(w.name) + '</b>' + (w.note ? '<small>' + esc(w.note) + '</small>' : '') + '</span><span>' + n(w.min, 1) + ' min</span><span>' + n(w.l, 2) + ' l' + eur(w.l) + '</span><span>' +
        (i === (base || 0) ? '' : (dm < 0 ? '−' : '+') + n(Math.abs(dm), 1) + ' min, <i style="color:' + (dl > 0.005 ? '#FF8FA3' : '#3DDC97') + '">' + (dl < 0 ? '−' : '+') + n(Math.abs(dl), 2) + ' l' + eur(Math.abs(dl)) + '</i>') + '</span></div>'; }).join('') + '</div>';
  }
  function planTab() {
    var p = plan && plan.what === P.what ? plan : null, W = [['route', 'My route'], ['hill', 'Hills'], ['steps', 'Changing limits']];
    var h = '<div class="hg8 upbtns">' + W.map(function (w) { return '<button class="chip' + (w[0] === P.what ? ' sel' : '') + '" data-plan="' + w[0] + '">' + w[1] + '</button>'; }).join('') + (p && !p.none ? '<button class="chip go" data-claude="1">Ask Claude</button>' : '') + '</div>';
    if (P.what === 'hill') h += '<div class="uprow castepper">' + step('g', 'Slope', P.g + ' %') + step('km', 'Length', P.km + ' km') + step('up', 'Up', P.up) + step('down', 'Down', P.down) + '</div>';
    if (P.what === 'steps') h += '<div class="uprow castepper">' + step('hi', 'Fast part', P.hi) + step('lo', 'Slow part', P.lo) + step('len', 'Each', P.len + ' km') + '</div>';
    if (!p) return h + '<div class="empty">Working it out…</div>';
    if (P.what === 'route') h += routeCost(p);
    else if (P.what === 'hill') h += '<div class="uprow"><div class="castats">' + stat('One climb, ' + p.m + ' m', n(p.climb.l, 2) + ' l' + eur(p.climb.l)) + stat('One descent', n(p.descent.l, 2) + ' l' + eur(p.descent.l)) + stat('Same length, flat', n(p.flat.l, 2) + ' l' + eur(p.flat.l)) + '</div></div><div class="uprow"><b class="cah">100 km of such hills</b>' + ways(p) + '</div>';
    else h += '<div class="uprow"><b class="cah">' + n(p.km) + ' km with ' + p.changes + ' changes of speed</b>' + ways(p) + '</div>';
    return h + (p.none ? '' : small((p.towing ? 'With the caravan, ' : 'Car alone, ') + n(p.kg / 1000, 1) + ' t. ' + (p.sure ? 'Set to your car’s own fuel counter.' : 'The litres may still be a quarter off until your car’s fuel counter has been learned; the differences are surer.') +
      (p.price ? ' ' + n(p.price, 3) + ' €/l from your last refuel.' : ' Euros appear once a refuel has a price (Refuels tab).')));
  }
  function askClaude() {
    if (!plan || !Host || !Host.claudeAsk) return;
    Host.claudeAsk('Analyse how to drive this for time, fuel and money. The numbers below are my car app’s own simulation (litres, minutes, € at my last refuel’s price; margin = minutes left before closing on arrival). Say which way of driving is worth it and why, what an hour saved really costs, and what else would change the answer. Short, for a driver. Question: ' +
      (P.what === 'hill' ? 'steady speed or slower up and faster down on hills' : P.what === 'steps' ? 'following changing speed limits or one steady speed' : 'which cruising speed to the destination') + '. Data: ' + JSON.stringify(plan), 'Car');
    openPanel('Claude');
  }

  // ---- Sensors ----
  var sensors = null;
  function sensorTab() {
    if (!sensors || !sensors.length) return '<div class="empty">Waiting for the raw car data. It starts about a minute after power-on, standing with the handbrake on.</div>';
    return sensors.map(function (g) { return '<div class="uprow"><b class="cah">' + esc(g.name) + '</b><div class="castats casens">' + g.items.map(function (s) {
      return '<div class="stat' + (s.old ? ' old' : '') + '"><span>' + esc(s.n) + (s.likely ? ' ?' : '') + '</span><b>' + esc(s.v) + '</b></div>'; }).join('') + '</div></div>'; }).join('') + small('? = fits what the car does, not proven. Dim = not heard for a while.');
  }

  // ---- Engine ----
  function gauge(label, t, readyAt, hot) {
    var c = hot === 'STOP' ? '#FF6B6B' : hot === 'WARM' ? '#F2C46B' : t >= readyAt ? '#3DDC97' : t >= readyAt - 25 ? '#F2C46B' : '#9CC8FF', p = Math.max(2, Math.min(100, (t + 10) / 1.5));
    return '<div class="cagauge"><div class="caline"><span>' + label + '</span><b style="color:' + c + '">' + (D.measured ? '' : '~') + n(t) + '°</b></div><div class="cabar"><i style="width:' + p + '%;background:' + c + '"></i><u style="left:' + (readyAt + 10) / 1.5 + '%"></u></div></div>';
  }
  /** One sentence for the driver: the worst thing first. */
  function advice() {
    if (D.hot === 'STOP') return ['bad', 'Too hot. Stop somewhere safe', 'Let it idle a minute, then switch off. Don’t open the coolant cap.'];
    if (D.hot === 'WARM') return ['new', 'Getting hot. Ease off', 'Lower gear, less throttle, heating on full helps.'];
    if (D.late) return ['bad', 'Car readings are late', 'KSW’s own recorder is on. Don’t rely on them, or on the reversing camera.'];
    if (!D.live) return ['', 'No car data', 'The car is asleep or the ignition is off.'];
    if (D.rpm > 300 && D.speed < 3 && D.cooldown) return ['new', 'Let it idle ' + D.cooldown + ' s', 'The turbo is still hot. Then switch off.'];
    if (D.rpm > 300 && !D.ready) return ['', 'Warming up', 'Keep it under 2,500 rpm for now.'];
    if (D.rpm > 300) return ['ok', 'Warm. Full power is fine', ''];
    return ['', 'Engine off', ''];
  }
  function rate(x) { return !D.measured || x == null ? '–' : (x > 0.05 ? '+' : x < -0.05 ? '−' : '') + n(Math.abs(x), 1) + '°'; }
  function engine() {
    var a = advice();
    return '<div class="uprow"><div class="upall"><b class="upst cahead ' + a[0] + '">' + a[1] + '</b>' + (a[2] ? small(a[2]) : '') + '</div></div>' +
      '<div class="uprow">' + gauge('Oil', D.oil, 70, D.hot) + gauge('Coolant', D.coolant, 70, D.hot) +
      small(D.measured ? 'Read from the car’s engine messages. Not checked against a diagnostic tool yet: the car’s own warning comes first.' : 'Estimated from fuel use and outside temperature. An estimate can’t see overheating: watch the car’s own warning.') + '</div>' +
      '<div class="uprow"><div class="castats">' + stat('Load', '~' + n(D.load) + '%') + stat('Power', (D.kwMeasured ? '' : '~') + n(D.kw) + ' kW') + stat('Fuel now', (D.fuelMeasured ? '' : '~') + n(D.lph, 1) + ' l/h') +
      stat('Per 100 km', D.speed > 10 ? '~' + n(D.lph / D.speed * 100, 1) + ' l' : '–') + stat('Speed', n(D.speed)) + stat('Rpm', n(D.rpm)) +
      stat('Tank', D.fuelFine ? '~' + n(D.fuelFine, 1) + ' l' : n(D.fuelL) + ' l') + stat('Gear', D.gearNow || '–') + stat('Range, BMW', n(D.range) + ' km') + stat('Range, real', D.reach == null ? '–' : '~' + n(D.reach) + ' km', D.reach != null && D.reach < 70 ? '#FF6B6B' : '') + stat('Outside', n(D.outside, 1) + '°') + '</div></div>' +
      '<div class="uprow"><b class="cah">Mountains</b><div class="castats">' + stat('Slope', D.grade == null ? '–' : (D.grade > 0.5 ? '↑ ' : D.grade < -0.5 ? '↓ ' : '') + n(Math.abs(D.grade)) + ' %') + stat('Height', D.height == null ? '–' : n(D.height) + ' m') + stat('Oil per min', rate(D.oilMin)) + stat('Coolant per min', rate(D.coolantMin)) + '</div>' + small('Says so by itself when the engine is getting too hot on a climb.') + '</div>' +
      '<div class="uprow"><div class="castats">' + stat('Driving score', n(D.score), D.score > 80 ? '#3DDC97' : D.score > 55 ? '#F2C46B' : '#FF6B6B') + stat('This trip', n(D.trip)) + '</div>' +
      small(D.modeAuto ? 'BMW driving mode, read from the car' : 'BMW driving mode (tap when you change it, so the charts can compare; or show it once on the Teach tab)') + '<div class="hg8 upbtns">' +
      (D.modeList || []).map(function (m) { return '<button class="chip' + (m === D.mode ? ' sel' : '') + '" data-mode="' + esc(m) + '">' + esc(m) + '</button>'; }).join('') + '</div></div>';
  }

  // ---- Charts: one time axis, one strip per value ----
  var STRIPS = [['Oil / coolant', '°', ['oil', 'coolant'], ['#F2C46B', '#9CC8FF'], 0, 100], ['Speed', ' km/h', ['speed'], ['#E6ECF3'], 0, 60], ['Engine load', '%', ['load'], ['#FFB27F'], 0, 100], ['Power', ' kW', ['kw'], ['#B79CFF'], 0, 40], ['Fuel use', ' l/h', ['lph'], ['#FF8FA3'], 0, 5], ['Score', '', ['score'], ['#3DDC97'], 0, 100]];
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
  /** Per month, from the refuels that have their sums. */
  function fuelSum() {
    var M = {}, order = []; fuel.forEach(function (e) { if (e.state !== 'done' || !e.litres) return; var d = new Date(e.at), k = d.getFullYear() + '-' + two(d.getMonth() + 1); if (!M[k]) { M[k] = { l: 0, t: 0, km: 0, u: 0 }; order.push(k); } var m = M[k]; m.l += +e.litres; m.t += +(e.total || 0); if (e.km && e.usedL > 3) { m.km += e.km; m.u += e.usedL; } });
    return !order.length ? '' : '<div class="uprow"><b class="cah">By month</b>' + order.slice(0, 4).map(function (k) { var m = M[k]; return '<div class="camode"><b>' + k.slice(5) + '.' + k.slice(0, 4) + '</b><span>' + n(m.l, 1) + ' l</span><span>' + money(m.t) + '</span><span>' + (m.t ? n(m.t / m.l, 3) + ' €/l' : '') + '</span><span>' + (m.km > 50 ? n(m.u / m.km * 100, 1) + ' l/100 km' : '') + '</span></div>'; }).join('') + '</div>';
  }
  function fuelTab() {
    var h = form ? fillForm() : '';
    if (!fuel.length) return h + '<div class="empty">No refuel noticed yet. After the next one Car home asks for the price by itself.</div>';
    return h + fuelSum() + fuel.map(function (e) {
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

  // ---- Awake ----
  var awake = null;
  function awakeTab() {
    var a = awake || {}, l = a.last, sure = Date.now() - armed < 5000;
    var h = '<div class="uprow"><div class="uphead"><div class="upall"><b class="upst">' + (a.phase ? esc(a.phase) + ' ' + (a.frames || 0) + ' messages' : 'Which modules are awake?') + '</b>' + small('Park, engine off, handbrake on. Lock the car, wait 20 minutes, then check: whatever is still listed may be draining the battery. Only works while this screen has power.') + '</div>' +
      (a.phase ? '' : '<button class="chip ' + (sure ? 'sure' : 'go') + '" data-awake="1">' + (sure ? 'Parked? Tap again' : 'Check now') + '</button>') + '</div>' + (a.problem || a.blocked ? '<span class="upst new">' + esc(a.problem || a.blocked) + '</span>' : '') +
      small('Wheel buttons and the reversing camera may pause for a few seconds at the start. Don’t drive off until this page stops counting.') + '</div>';
    if (l) h += '<div class="uprow"><b class="cah">' + when(l.at) + ' · ' + l.modules.length + ' awake</b>' + (l.modules.map(function (m) { return '<div class="camode"><b>' + esc(m.name) + '</b><span>module ' + esc(m.id) + '</span><span>' + m.n + ' messages</span></div>'; }).join('') || small('None said it was awake.')) + small('Best estimate of what these messages mean.') + '</div>';
    return h;
  }

  // ---- Teach: switch something, tap, and the app finds the message that follows ----
  var teach = null;
  function teachTab() {
    var t = teach; if (!t) return '<div class="uprow">Loading…</div>';
    var l = t.lesson;
    if (l) return '<div class="uprow"><div class="upall"><b class="upst cahead">' + (l.left ? 'Listening… ' + l.left + ' s' : esc(l.name) + ': set it to ' + esc(l.want)) + '</b>' + small('Step ' + l.step + ' of ' + l.steps + '. ' + (l.left ? 'Leave everything as it is.' : 'Switch only this, then tap.')) + '</div>' +
      '<div class="hg8 upbtns">' + (l.left ? '' : '<button class="chip go" data-teach="shown">It’s ' + esc(l.want) + ' now</button>') + '<button class="chip" data-teach="cancel">Cancel</button></div></div>';
    return '<div class="uprow"><b class="cah">Teach the app a signal</b>' + small('The car says far more than anyone has decoded. Switch one thing back and forth, tap each time, and the app finds the message that follows. About a minute each, standing with the handbrake on, engine running.') +
      (t.says || t.blocked ? '<span class="upst new">' + esc(t.says || t.blocked) + '</span>' : '') + '</div>' +
      t.signals.map(function (s) { return '<div class="uprow"><div class="uphead"><div class="upall"><b>' + esc(s.name) + '</b>' + small(s.known ? (s.now ? 'Now: ' + esc(s.now) : 'Learned. Not heard right now') : 'Not known yet') + '</div>' +
        (s.known ? '<button class="chip" data-teach="forget" data-sig="' + s.id + '">Forget</button>' : '') + (t.blocked ? '' : '<button class="chip go" data-teach="start" data-sig="' + s.id + '">' + (s.known ? 'Again' : 'Teach') + '</button>') + '</div></div>'; }).join('');
  }

  function html() {
    if (rep) return repHtml();
    if (!D) return '<div class="empty">The background part isn’t answering.</div>';
    return '<div class="vg10"><div class="hg8 upbtns">' + TABS.map(function (t) { return '<button class="sect' + (t === tab ? ' on' : '') + '" data-tab="' + t + '">' + t + '</button>'; }).join('') + '</div>' +
      (tab === 'Engine' ? engine() : tab === 'Trip cost' ? planTab() : tab === 'Drives' ? drivesTab() : tab === 'G-force' ? gTab() + sprintBox() : tab === 'Sensors' ? sensorTab() : tab === 'Charts' ? charts() : tab === 'Fuel test' ? burnTab() : tab === 'Refuels' ? fuelTab() : tab === 'Teach' ? teachTab() : awakeTab()) + '</div>';
  }
  function draw(force) { if (!open()) return; var h = html(); if (h === was && !force) return; was = h; var b = $('panelBody'), y = b.scrollTop; b.innerHTML = h; fixGaps(b); b.scrollTop = y; if (rep) repReady(); else if (tab === 'G-force') { gDraw(); gAsk(); } }

  PANELS.Car = {
    title: 'Car',
    enter: function () { was = ''; setTimeout(poll, 0); },
    leave: function () { form = null; rep = null; },
    render: function () { draw(true); },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b) return; var g = function (k) { return b.getAttribute('data-' + k); }, f = g('f');
      if (g('r')) { repDo(g('r')); return; }
      if (g('rep')) { var z = g('rep').split(' '); rep = { from: +z[0], to: +z[1], k: 0, sel: null, v: null, d: null }; poll(); draw(true); return; }
      if (g('tab')) { tab = g('tab'); form = null; $('panelBody').scrollTop = 0; poll(); }
      else if (g('plan')) { P.what = g('plan'); poll(); }
      else if (g('claude')) { askClaude(); return; }
      else if (g('p')) {
        var q = g('p').split(':'), k = q[0], L = LIM[k];
        if (q[1] === 'x') P.by = -1;
        else if (k === 'by' && P.by < 0) { var now = new Date(); P.by = (Math.ceil((now.getHours() * 60 + now.getMinutes()) / 60) * 60 + 60) % 1440; }
        else P[k] = Math.max(L[0], Math.min(L[1], P[k] + q[1] * L[2]));
        if (P.lo >= P.hi) { if (k === 'lo') P.hi = Math.min(130, P.lo + 10); else P.lo = P.hi - 10; }
        clearTimeout(timer); timer = setTimeout(poll, 250);
      }
      else if (g('greset')) { G.up = G.down = G.left = G.right = 0; G.trail = []; }
      else if (g('range')) { range = +g('range'); poll(); }
      else if (g('mode')) { D.mode = g('mode'); act({ do: 'mode', mode: D.mode }); }
      else if (g('teach')) act({ do: 'teach', what: g('teach'), id: g('sig') || '' });
      else if (g('awake')) { if (Date.now() - armed < 5000) { armed = 0; act({ do: 'awake' }); } else armed = Date.now(); }
      else if (g('edit')) { fuel.forEach(function (x) { if (String(x.id) === g('edit')) edit(x); }); $('panelBody').scrollTop = 0; }
      else if (g('no')) act({ do: 'answer', id: +g('no'), what: 'no' });
      else if (g('burn')) act({ do: 'burn', what: g('burn') });
      else if (f === 'close') form = null;
      else if (f === 'save') { if (form.litres || form.price || form.total) { act({ do: 'fill', id: form.id, litres: parseFloat(form.litres) || undefined, price: parseFloat(form.price) || undefined, total: parseFloat(form.total) || undefined }); form = null; } }
      else if (f && f.indexOf('at:') === 0) form.at = f.slice(3);
      else if (f && f.indexOf('k:') === 0) key(f.slice(2));
      draw(true);
    }
  };

  // ---- Over any page: too hot, turbo cool-down, a refuel without a price. Questions only while standing. ----
  var towSaid = false, hideLow = 0;
  function el0() { return $('carAsk').getAttribute('data-k'); }
  function card() {
    var el = $('carAsk'), k = '', h = '', still = D && !(D.speed > 5), q = D && D.ask;
    if (D && (D.hot === 'STOP' || D.hot === 'WARM')) { var a = advice(); k = 'hot' + D.hot; h = '<span class="t">' + a[1] + '</span><span class="i">' + a[2] + '</span><div class="b"><button class="chip" data-c="hide">OK</button></div>'; }
    else if (D && D.alert) { k = 'al' + D.alert.k; h = '<span class="t">' + esc(D.alert.t) + '</span><span class="i">' + esc(D.alert.i) + '</span>'; }
    else if (D && D.askTow && !towSaid) { k = 'tow'; h = '<span class="t">' + (D.askTow.on ? 'Towing the caravan?' : 'Caravan off?') + '</span><span class="i">' + (D.askTow.on ? 'It uses that much more fuel' + (D.askTow.kg ? ', about ' + n(D.askTow.kg / 1000, 1) + ' t in total' : '') + '. Caravan mode is off.' : 'It uses as little as without it. Caravan mode is on.') + '</span><div class="b"><button class="chip" data-c="towno">No</button><button class="chip go" data-c="tow">' + (D.askTow.on ? 'Turn it on' : 'Turn it off') + '</button></div>'; }
    else if (D && D.live && still && D.rpm > 300 && D.handbrake && D.cooldown && !open()) { k = 'cool' + D.cooldown; h = '<span class="t">Let it idle ' + D.cooldown + ' s</span><span class="i">The turbo is still hot. Then switch off.</span><div class="b"><button class="chip" data-c="hide">Hide</button></div>'; }
    else if (D && D.live && D.reach != null && D.reach < 70 && Date.now() > hideLow) { k = 'low'; h = '<span class="t">Refuel within ' + n(D.reach) + ' km</span><span class="i">At the way you drive now, ' + n(D.reachPer100, 1) + ' l/100 km, with 4 l kept back.</span><div class="b"><button class="chip" data-c="hide">OK</button></div>'; }
    else if (q && still && !(open() && tab === 'Refuels')) { k = 'ask' + q.id + n(q.gaugeL); h = '<span class="t">Refuelled about ' + n(q.gaugeL) + ' l?</span><span class="i">Add litres, price per litre or the total. Any two are enough.</span><div class="b"><button class="chip" data-c="no">No</button><button class="chip" data-c="later">Later</button><button class="chip go" data-c="add">Add price</button></div>'; }
    if (Date.now() < hideUntil && k.indexOf('ask') && k.indexOf('al')) k = '';
    if (el.getAttribute('data-k') === k) return; el.setAttribute('data-k', k); el.style.display = k ? 'flex' : 'none'; if (!k) return;
    el.innerHTML = h; fixGaps(el);
  }
  $('carAsk').addEventListener('click', function (e) {
    var b = e.target.closest('[data-c]'); if (!b) return; var c = b.getAttribute('data-c'), q = D && D.ask;
    if (el0() === 'low') hideLow = Date.now() + 30 * 60000;
    if (c === 'tow' || c === 'towno') { if (c === 'tow' && Host && Host.caravan) Host.caravan(D.askTow.on); towSaid = true; act({ do: 'tow' }); }
    else if (c === 'hide') hideUntil = Date.now() + 5 * 60000;
    else if (q && (c === 'no' || c === 'later')) { act({ do: 'answer', id: q.id, what: c }); D.ask = null; }
    else if (q && c === 'add') { tab = 'Refuels'; edit(q); var f = form; openPanel('Car'); form = f; draw(true); }
    card();
  });
  timer = setTimeout(poll, 8000);
  return {
    on: function (json) {
      var d = d0(json); if (!d) { if (open()) { D = null; draw(); } return; }
      if (d.g !== undefined) { gOn(d); return; }
      if (d.sensors) sensors = d.sensors; if (d.plan) plan = d.plan; if (d.sprint) sprint = d.sprint; if (d.replay && rep && rep.from === d.replayOf && !rep.d) { rep.d = d.replay; was = ''; } if (d.drives) { drives = d.drives; driveNow = d.driveNow; dash = d.dash || []; }
      D = d; if (d.chart) chart = d.chart; if (d.modes) modes = d.modes; if (d.fuel) fuel = d.fuel; if (d.awake) awake = d.awake; if (d.burn) burn = d.burn; if (d.teach) teach = d.teach; if (window.GpsPick) GpsPick.on(d);
      card(); draw();
    }
  };
})();
