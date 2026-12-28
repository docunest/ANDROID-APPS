/* Backup navigation (owner, 2026-12-22), drawn over Waze while it runs: the map turns with the car, the next turn on
   top, what's left below. Everything comes from the unit itself (Nav.kt), no internet needed. Also its two questions:
   "Waze has no internet, navigate without it?" and, once the internet works again, "back to Waze?". */
'use strict';
var RISK = ['#FF9F1C', '#FF3B30'];
/** Our page over the map area as long as anything of ours lies there. */
function mapCover() { if (Host && Host.overMap) Host.overMap(NavUI.active() || HomeMenu.open() || !!(window.Panels && Panels.placeOpen && Panels.placeOpen())); }
var NavUI = (function () {
  var N = null, line = [], cum = [], risks = [], ver = -1, A = null, rot = 0, zoom = 17, north = false, layT = '', shown = false, askKey = '', hide = 0;
  function arrow(cmd, exit, s) {
    // One arrow, bent as the turn is.
    var a = { 2: -90, 3: -45, 4: -135, 5: 90, 6: 45, 7: 135, 8: -25, 9: 25, 17: -35, 18: 35 }[cmd];
    var open = '<svg width="' + s + '" height="' + s + '" viewBox="0 0 100 100" fill="none" stroke="#FFFFFF" stroke-width="12" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">';
    if (cmd === 13 || cmd === 14) return open + '<circle cx="50" cy="50" r="34" stroke-width="9" stroke="#9CC8FF"></circle><text x="50" y="66" fill="#FFFFFF" stroke="none" font-size="46" font-weight="700" text-anchor="middle">' + Math.max(1, Math.abs(exit || 1)) + '</text></svg>';
    if (cmd === 10 || cmd === 11 || cmd === 15) return open + '<path d="M66 90V40a18 18 0 0 0 -36 0V62 M14 48l16 18 16 -18"></path></svg>';
    if (a == null) return open + '<path d="M50 90V14 M26 38l24 -24 24 24"></path></svg>';
    var sharp = Math.abs(a) > 100 ? (a > 0 ? 1 : -1) : 0, x0 = 50 - 20 * sharp, y0 = sharp ? 24 : 52; // a sharp turn needs room beside the stem
    var r = a * Math.PI / 180, x = sharp ? 50 + 26 * sharp : 50 + 36 * Math.sin(r), y = sharp ? 70 : 52 - 36 * Math.cos(r), h = function (d) { return (x - 24 * Math.sin(r + d)).toFixed(1) + ' ' + (y + 24 * Math.cos(r + d)).toFixed(1); };
    return open + '<path d="M' + x0 + ' 92V' + y0 + 'L' + x.toFixed(1) + ' ' + y.toFixed(1) + ' M' + h(0.7) + 'L' + x.toFixed(1) + ' ' + y.toFixed(1) + 'L' + h(-0.7) + '"></path></svg>';
  }
  function mText(m) { return m < 1000 ? Math.max(0, Math.round(m / 10) * 10) + ' m' : (m < 9950 ? (m / 1000).toFixed(1) : Math.round(m / 1000)) + ' km'; }
  function place() { var el = $('navView'), mo = curW() >= 1800; el.style.width = curW() + 'px'; el.style.height = (688 - (mo ? 88 : 0)) + 'px'; }

  /** The map: a big square of tiles around an anchor, laid once and then only moved and turned. */
  function lay(p, z) {
    var R = Math.sqrt(Math.pow($('navView').clientWidth, 2) + Math.pow($('navView').clientHeight, 2)) * 0.85 + 256, x = lon2x(p[1], z), y = lat2y(p[0], z), n = Math.pow(2, z), h = '';
    A = { x: Math.round(x), y: Math.round(y), z: z };
    for (var tx = Math.floor((x - R) / 256); tx * 256 < x + R; tx++) for (var ty = Math.floor((y - R) / 256); ty * 256 < y + R; ty++) {
      if (ty < 0 || ty >= n) continue;
      h += '<img alt="" src="https://tile.openstreetmap.org/' + z + '/' + (((tx % n) + n) % n) + '/' + ty + '.png" style="left:' + (tx * 256 - A.x) + 'px;top:' + (ty * 256 - A.y) + 'px">';
    }
    $('navTiles').innerHTML = h; $('navLay').style.transition = 'none';
    drawLine();
    setTimeout(function () { $('navLay').style.transition = ''; }, 60);
  }
  /** A stretch of the line, from its metres along it; k: the unit's metres to the page's. */
  function cut(r, k) {
    var f = Math.max(0, r[0] * k), t = Math.min(cum[cum.length - 1], r[1] * k), pts = [], at = function (i, m) { var u = (m - cum[i - 1]) / Math.max(0.01, cum[i] - cum[i - 1]); return [line[i - 1][0] + u * (line[i][0] - line[i - 1][0]), line[i - 1][1] + u * (line[i][1] - line[i - 1][1])]; };
    for (var i = 1; i < line.length && cum[i - 1] <= t; i++) { if (cum[i] < f) continue; if (!pts.length) pts.push(at(i, f)); pts.push(cum[i] > t ? at(i, t) : line[i]); }
    return { red: !!r[2], from: f, to: t, words: r[3], pts: pts };
  }
  function P(i) { return (lon2x(line[i][1], A.z) - A.x).toFixed(1) + ' ' + (lat2y(line[i][0], A.z) - A.y).toFixed(1); }
  function drawLine() {
    if (!A) return; var s = '', far = 6000, from = (N.along || 0) - 400;
    for (var i = 0; i < line.length; i++) if (cum[i] > from && cum[i] < from + far * (A.z < 16 ? 3 : 1)) s += (s ? 'L' : 'M') + P(i);
    var d = N.dest, e = d && [lon2x(d[1], A.z) - A.x, lat2y(d[0], A.z) - A.y];
    // What's hard with a caravan, on top of the line (owner, 2026-12-22): orange carefully, red better not.
    var rs = function (red) { return risks.filter(function (r) { return r.red === red && r.to > from && r.from < from + far * (A.z < 16 ? 3 : 1); }).map(function (r) { return r.pts.map(function (p, i) { return (i ? 'L' : 'M') + (lon2x(p[1], A.z) - A.x).toFixed(1) + ' ' + (lat2y(p[0], A.z) - A.y).toFixed(1); }).join(''); }).join(''); };
    var rp = function (red, c) { var x = rs(red); return x ? '<path d="' + x + '" fill="none" stroke="#04060A" stroke-width="27" stroke-linejoin="round" stroke-linecap="round"></path><path d="' + x + '" fill="none" stroke="' + c + '" stroke-width="19" stroke-linejoin="round" stroke-linecap="round"></path>' : ''; };
    $('navSvg').innerHTML = '<path d="' + s + '" fill="none" stroke="#0B3E86" stroke-width="22" stroke-linejoin="round" stroke-linecap="round"></path><path d="' + s + '" fill="none" stroke="#2E8BFF" stroke-width="15" stroke-linejoin="round" stroke-linecap="round"></path>' + rp(false, RISK[0]) + rp(true, RISK[1]) +
      (e ? '<circle cx="' + e[0] + '" cy="' + e[1] + '" r="14" fill="#FFFFFF" stroke="#FF5A5F" stroke-width="8"></circle>' : '');
  }
  function move() {
    var p = N.pos || (H.pos && [H.pos[0], H.pos[1]]); if (!p) return;
    var v = N.speed || 0, want = N.m != null && N.m < 250 ? 17 : v > 90 ? 15 : v > 55 ? 16 : 17; // changes only when clearly faster or slower
    if (want !== zoom && (want > zoom || v > (want === 15 ? 95 : 60))) zoom = want;
    var x = lon2x(p[1], zoom), y = lat2y(p[0], zoom);
    if (!A || A.z !== zoom || Math.abs(x - A.x) > 256 || Math.abs(y - A.y) > 256) lay(p, zoom);
    var b = north ? 0 : N.b == null ? rot : N.b; rot += ((b - rot) % 360 + 540) % 360 - 180; // the short way round
    var w = $('navView').clientWidth, h = $('navView').clientHeight;
    $('navLay').style.transform = 'translate(' + w / 2 + 'px,' + Math.round(h * 0.66) + 'px) rotate(' + (-rot).toFixed(1) + 'deg) translate(' + (A.x - x).toFixed(1) + 'px,' + (A.y - y).toFixed(1) + 'px)';
    $('navCar').style.transform = 'translate(' + w / 2 + 'px,' + Math.round(h * 0.66) + 'px) rotate(' + (north && N.b != null ? N.b : 0) + 'deg)';
  }
  function set(id, html) { var e = $(id); if (e.getAttribute('data-h') !== html) { e.setAttribute('data-h', html); e.innerHTML = html; } }
  function draw() {
    move();
    var top = N.arrived ? '<b class="nvw">You have arrived</b>' : N.error && !line.length ? '<b class="nvw">' + esc(N.error) + '</b>' : !line.length ? '<b class="nvw">Working out the way…</b>'
      : N.off ? '<b class="nvw">' + (N.working ? 'Working out a new way…' : 'Off the route') + '</b>'
      : arrow(N.cmd, N.exit, 104) + '<span class="nvt"><b>' + mText(N.m != null ? N.m : N.left) + '</b><span>' + esc(N.words || 'To your destination') + '</span></span>' + (N.thenCmd ? '<span class="nvthen">then' + arrow(N.thenCmd, N.thenExit, 52) + '</span>' : '');
    set('navTop', top);
    var bad = line.length && !N.arrived && !N.off ? N.risk ? '<i style="background:' + RISK[N.riskRed ? 1 : 0] + '"></i>' + esc(N.risk) + (N.riskM > 30 ? ' in ' + mText(N.riskM) : ' now')
      : N.red || N.orange ? (N.red ? '<i style="background:' + RISK[1] + '"></i>' + N.red + ' risky' : '') + (N.orange ? '<i style="background:' + RISK[0] + '"></i>' + N.orange + ' careful' : '') : '' : '';
    set('navRisk', bad); $('navRisk').style.display = bad ? 'flex' : 'none'; $('navRisk').classList.toggle('red', !!(N.risk && N.riskRed));
    var eta = N.leftS != null ? new Date(Date.now() + N.leftS * 1000) : null, mins = N.leftS != null ? Math.round(N.leftS / 60) : 0;
    set('navInfo', eta ? '<b>' + hhmm(eta.getTime()) + (N.caravan ? ' 🚐' : '') + '</b><span>' + (mins < 60 ? mins + ' min' : Math.floor(mins / 60) + ' h ' + two(mins % 60)) + ' · ' + mText(N.left) + '</span>' : '<b>Backup</b><span class="ell">' + esc(N.to || '') + '</span>');
    set('navMute', N.mute ? '🔇' : '🔊'); set('navNorth', north ? 'N' : '🧭');
  }
  function cover(on) {
    if (shown === on) return; shown = on; $('navView').style.display = on ? 'block' : 'none'; A = null;
    mapCover();
  }

  // ---- The two questions ----
  function ask() {
    var a = N.ask, k = Date.now() < hide ? '' : a === 'backup' ? 'b' + N.to + N.ready : a === 'waze' ? 'w' : ''; if (k === askKey) return; askKey = k;
    var el = $('navAsk'); el.style.display = k ? 'flex' : 'none'; if (!k) return;
    el.innerHTML = a === 'waze' ? '<span class="t">The internet works again</span><span class="i">Go on with Waze to ' + esc(N.to) + '?</span><div class="b"><button class="chip" data-n="stay">Stay here</button><button class="chip go" data-n="waze">Back to Waze</button></div>'
      : '<span class="t">No internet for Waze</span><span class="i">' + (N.ready ? 'Navigate to ' + esc(N.to) + ' with the offline map? No traffic and no street names.' : 'The offline road data for ' + esc(N.to) + ' isn\'t on the unit yet. It downloads once there\'s Starlink, or on the iPhone after a yes.') + '</span>' +
        '<div class="b"><button class="chip" data-n="no">' + (N.ready ? 'Wait for Waze' : 'OK') + '</button>' + (N.ready ? '<button class="chip go" data-n="yes">Backup navigation</button>' : '') + '</div>';
    fixGaps(el);
  }
  $('navAsk').addEventListener('click', function (e) { var b = e.target.closest('[data-n]'); if (!b || !Host) return; hide = Date.now() + 3000; askKey = ''; $('navAsk').style.display = 'none'; Host.nav(b.getAttribute('data-n')); });
  $('navEnd').addEventListener('click', function () { if (Host) Host.nav('stop'); });
  $('navMute').addEventListener('click', function () { if (Host) Host.nav('mute'); });
  $('navNorth').addEventListener('click', function () { north = !north; if (N) draw(); });

  return {
    active: function () { return shown; },
    /** The risky stretches of the route, for the home map: [{red, from, to, words, pts}]. */
    risks: function () { return N && N.on ? risks : []; },
    resize: function () { place(); A = null; if (shown && N) draw(); },
    onHost: function (n) {
      if (!n) return; N = n; ask();
      if (!n.on) { line = []; risks = []; ver = -1; cover(false); return; }
      if (n.line) { line = n.line; ver = n.v; cum = [0]; for (var i = 1; i < line.length; i++) cum[i] = cum[i - 1] + metres(line[i - 1], line[i]); risks = (n.risks || []).map(function (r) { return cut(r, cum[cum.length - 1] / (n.len || 1)); }); A = null; travelKey = ''; drawTravel(true); }
      else if (n.v !== ver && line.length && !n.pos) line = risks = []; // a new destination: the old line goes
      place(); cover(true); draw();
    }
  };
})();

/* Long press on Home (owner, 2026-12-22): restart Waze, change to the offline navigation and back, caravan mode. */
var HomeMenu = (function () {
  var el = $('homeMenu'), M = null, SIZE = [['h', 'Height', 'm', 2], ['b', 'Width', 'm', 2], ['l', 'Total length', 'm', 1], ['w', 'Total weight', 't', 1]];
  function dest() { var d = H.trip && H.trip.dest; return d && d.lat != null && d.lng != null ? [d.title || '', d.lat, d.lng] : ['', NaN, NaN]; }
  function lookRows() {
    return '<div class="hmsize hmlook"><div><span>Map style</span>' + MAP.all.map(function (x) { return '<button class="chip' + (x[0] === MAP.style ? ' sel' : '') + '" data-look="' + x[0] + '">' + x[1] + '</button>'; }).join('') + '</div><div><span>Map text</span>' +
      [['big', 'Large', true], ['small', 'Small', false]].map(function (x) { return '<button class="chip' + (MAP.big === x[2] ? ' sel' : '') + '" data-look="' + x[0] + '">' + x[1] + '</button>'; }).join('') + '</div></div>';
  }
  function draw() {
    if (Host && Host.navMenu) { var d = dest(); try { M = JSON.parse(Host.navMenu(d[0], d[1], d[2])); } catch (e) { Host.log('menu: ' + e.message); } }
    if (!M) M = { caravan: false };
    el.innerHTML = (M.on ? '' : '<button class="hmrow" data-h="resend"' + (M.link ? '' : ' disabled') + '><b>Send the link again</b><span class="ell">' + (M.link ? 'To ' + esc(M.link) + '. Waze keeps running.' : 'Nothing was sent to Waze yet') + '</span></button>') +
      '<button class="hmrow" data-h="restart"><b>Restart Waze</b><span>When it hangs. It goes back to the last place.</span></button>' +
      (M.on ? '<button class="hmrow" data-h="waze"><b>Change to Waze</b><span class="ell">' + esc(M.to) + '</span></button>'
        : '<button class="hmrow" data-h="osm"' + (M.to ? '' : ' disabled') + '><b>Change to OSM navigation</b><span class="ell">' + (M.to ? 'To ' + esc(M.to) : 'Choose a place in Bookmarks or Explore first') + '</span></button>') +
      '<button class="hmrow' + (M.caravan ? ' on' : '') + '" data-h="caravan" role="switch" aria-checked="' + !!M.caravan + '"><b>Caravan mode <em>' + (M.caravan ? 'On' : 'Off') + '</em></b><span>' + (M.caravan ? 'OSM navigation goes around risky roads where it can.' : 'Risky roads are shown, the route stays as it is.') + '</span></button>' +
      lookRows() + '<div class="hmsize hmtwo">' + SIZE.map(function (s) { return '<div><span>' + s[1] + '</span><button class="chip" data-s="' + s[0] + '-" aria-label="' + s[1] + ' less">−</button><b>' + (M[s[0]] || 0).toFixed(s[3]) + ' ' + s[2] + '</b><button class="chip" data-s="' + s[0] + '+" aria-label="' + s[1] + ' more">+</button></div>'; }).join('') + '</div>';
    fixGaps(el);
  }
  function open(on) { el.style.display = on ? 'flex' : 'none'; $('homeMenuBack').style.display = on ? 'block' : 'none'; if (on) draw(); mapCover(); }
  $('homeMenuBack').addEventListener('click', function () { open(false); });
  el.addEventListener('click', function (e) {
    var s = e.target.closest('[data-s]'), b = e.target.closest('[data-h]'); if (!Host) return;
    var k = e.target.closest('[data-look]'); if (k) { mapLook(k.getAttribute('data-look')); draw(); return; }
    if (s) { Host.caravanSize(s.getAttribute('data-s')); draw(); return; }
    if (!b || b.disabled) return; var w = b.getAttribute('data-h'), d = dest();
    if (w === 'caravan') { Host.caravan(!M.caravan); draw(); return; }
    open(false);
    if (w === 'restart') { var h = document.querySelector('[data-rail="Home"]'); if (h) h.classList.add('restart'); Host.restartPrimary(); }
    if (w === 'resend') Host.resendLink();
    if (w === 'osm') Host.navByHand(d[0], d[1], d[2]);
    if (w === 'waze') Host.nav('waze');
  });
  return { open: function () { return el.style.display === 'flex'; }, show: function () { open(true); }, close: function () { open(false); } };
})();
