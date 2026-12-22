/* Backup navigation (owner, 2026-12-22), drawn over Waze while it runs: the map turns with the car, the next turn on
   top, what's left below. Everything comes from the unit itself (Nav.kt), no internet needed. Also its two questions:
   "Waze has no internet, navigate without it?" and, once the internet works again, "back to Waze?". */
'use strict';
var NavUI = (function () {
  var N = null, line = [], cum = [], ver = -1, A = null, rot = 0, zoom = 17, north = false, layT = '', shown = false, askKey = '', hide = 0;
  function arrow(cmd, exit, s) {
    // One arrow, bent as the turn is.
    var a = { 2: -90, 3: -45, 4: -135, 5: 90, 6: 45, 7: 135, 8: -25, 9: 25, 17: -35, 18: 35 }[cmd];
    var open = '<svg width="' + s + '" height="' + s + '" viewBox="0 0 100 100" fill="none" stroke="#FFFFFF" stroke-width="12" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">';
    if (cmd === 13 || cmd === 14) return open + '<circle cx="50" cy="50" r="34" stroke-width="9" stroke="#9CC8FF"></circle><text x="50" y="66" fill="#FFFFFF" stroke="none" font-size="46" font-weight="700" text-anchor="middle">' + Math.max(1, Math.abs(exit || 1)) + '</text></svg>';
    if (cmd === 10 || cmd === 11 || cmd === 15) return open + '<path d="M66 90V40a18 18 0 0 0 -36 0V62 M14 48l16 18 16 -18"></path></svg>';
    if (a == null) return open + '<path d="M50 90V14 M26 38l24 -24 24 24"></path></svg>';
    var r = a * Math.PI / 180, x = 50 + 36 * Math.sin(r), y = 52 - 36 * Math.cos(r), h = function (d) { return (x - 24 * Math.sin(r + d)).toFixed(1) + ' ' + (y + 24 * Math.cos(r + d)).toFixed(1); };
    return open + '<path d="M50 92V52L' + x.toFixed(1) + ' ' + y.toFixed(1) + ' M' + h(0.7) + 'L' + x.toFixed(1) + ' ' + y.toFixed(1) + 'L' + h(-0.7) + '"></path></svg>';
  }
  function mText(m) { return m < 1000 ? Math.max(0, Math.round(m / 10) * 10) + ' m' : (m < 9950 ? (m / 1000).toFixed(1) : Math.round(m / 1000)) + ' km'; }
  function place() { var el = $('navView'), mo = curW() >= 1760; el.style.width = curW() + 'px'; el.style.height = (688 - (mo ? 88 : 0)) + 'px'; }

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
  function P(i) { return (lon2x(line[i][1], A.z) - A.x).toFixed(1) + ' ' + (lat2y(line[i][0], A.z) - A.y).toFixed(1); }
  function drawLine() {
    if (!A) return; var s = '', far = 6000, from = (N.along || 0) - 400;
    for (var i = 0; i < line.length; i++) if (cum[i] > from && cum[i] < from + far * (A.z < 16 ? 3 : 1)) s += (s ? 'L' : 'M') + P(i);
    var d = N.dest, e = d && [lon2x(d[1], A.z) - A.x, lat2y(d[0], A.z) - A.y];
    $('navSvg').innerHTML = '<path d="' + s + '" fill="none" stroke="#0B3E86" stroke-width="22" stroke-linejoin="round" stroke-linecap="round"></path><path d="' + s + '" fill="none" stroke="#2E8BFF" stroke-width="15" stroke-linejoin="round" stroke-linecap="round"></path>' +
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
    var eta = N.leftS != null ? new Date(Date.now() + N.leftS * 1000) : null, mins = N.leftS != null ? Math.round(N.leftS / 60) : 0;
    set('navInfo', eta ? '<b>' + hhmm(eta.getTime()) + '</b><span>' + (mins < 60 ? mins + ' min' : Math.floor(mins / 60) + ' h ' + two(mins % 60)) + ' · ' + mText(N.left) + '</span>' : '<b>Backup</b><span class="ell">' + esc(N.to || '') + '</span>');
    set('navMute', N.mute ? '🔇' : '🔊'); set('navNorth', north ? 'N' : '🧭');
  }
  function cover(on) {
    if (shown === on) return; shown = on; $('navView').style.display = on ? 'block' : 'none'; A = null;
    if (Host && Host.overMap) Host.overMap(on || !!(window.Panels && Panels.placeOpen && Panels.placeOpen()));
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
    resize: function () { place(); A = null; if (shown && N) draw(); },
    onHost: function (n) {
      if (!n) return; N = n; ask();
      if (!n.on) { line = []; ver = -1; cover(false); return; }
      if (n.line) { line = n.line; ver = n.v; cum = [0]; for (var i = 1; i < line.length; i++) cum[i] = cum[i - 1] + metres(line[i - 1], line[i]); A = null; }
      else if (n.v !== ver && line.length && !n.pos) line = []; // a new destination: the old line goes
      place(); cover(true); draw();
    }
  };
})();
