/*
 * Matuoklis — motion tracking maths (pure, no DOM). Used by game.js and by tests in node.
 *
 * Phone sensors give acceleration only. Position = acceleration integrated twice, so every tiny
 * error grows with time² (after 3 s a 0.05 m/s² bias is already 22 cm). What makes it usable:
 *  - the user STOPS for ~½ s at the start and at every corner. While the phone is still we know
 *    its speed is 0 ("zero-velocity update"): the speed left over at the end of a movement is
 *    pure error, so it is removed linearly over that movement (= a constant bias), then the
 *    movement is integrated again for positions;
 *  - the acceleration bias is re-measured during every stop.
 * Short movements between stops (≤ 2–3 s) come out within ~10–20 %; long ones drift.
 *
 * Frames: device frame per W3C (x right, y up the screen, z out of the screen). World frame:
 * x, y horizontal, z up. With a gyroscope the live orientation (alpha, beta, gamma) rotates the
 * acceleration into the world frame. Without one (cheap tablets) the orientation measured during
 * the last stop is kept: hold the device without turning it.
 */
(function (root) {
  'use strict';
  var G = 9.80665, D2R = Math.PI / 180;
  var WIN = 0.25;          // s, stillness window
  var A_STILL = 0.30;      // m/s², max |mean a| in the window to count as still
  var S_STILL = 0.18;      // m/s², max spread (rms) of a in the window
  var R_STILL = 20;        // deg/s, max rotation rate to count as still
  var A_MOVE = 0.55;       // m/s², |a| that starts a movement
  var HOLD = 0.30;         // s of stillness that ends a movement
  var SETTLE = 0.6;        // s of stillness needed before the first movement
  var LONG = 4;            // s, movements longer than this get a warning

  // W3C DeviceOrientation: R = Rz(alpha)·Rx(beta)·Ry(gamma), device → world
  function rotMatrix(a, b, g) {
    var cA = Math.cos(a * D2R), sA = Math.sin(a * D2R), cB = Math.cos(b * D2R), sB = Math.sin(b * D2R),
      cG = Math.cos(g * D2R), sG = Math.sin(g * D2R);
    return [
      [cA * cG - sA * sB * sG, -cB * sA, cA * sG + cG * sA * sB],
      [cG * sA + cA * sB * sG, cA * cB, sA * sG - cA * cG * sB],
      [-cB * sG, sB, cB * cG]
    ];
  }
  function mul(R, v) {
    return [R[0][0] * v[0] + R[0][1] * v[1] + R[0][2] * v[2],
      R[1][0] * v[0] + R[1][1] * v[1] + R[1][2] * v[2],
      R[2][0] * v[0] + R[2][1] * v[1] + R[2][2] * v[2]];
  }
  // the rotation that turns unit vector u onto +z (Rodrigues), for the no-gyro case
  function alignToZ(u) {
    var n = Math.hypot(u[0], u[1], u[2]) || 1, x = u[0] / n, y = u[1] / n, z = u[2] / n;
    if (z < -0.9999) return [[1, 0, 0], [0, -1, 0], [0, 0, -1]];
    var k = 1 / (1 + z);   // axis = u × z = (y, -x, 0)
    return [[1 - x * x * k, -x * y * k, -x], [-x * y * k, 1 - y * y * k, -y], [x, y, z]];
  }
  // up direction in the device frame from beta/gamma (third row of R): the level uses this
  function upFromOri(b, g) {
    var cB = Math.cos(b * D2R), sB = Math.sin(b * D2R), cG = Math.cos(g * D2R), sG = Math.sin(g * D2R);
    return [-cB * sG, sB, cB * cG];
  }
  function len(v) { return Math.hypot(v[0], v[1], v[2]); }

  function Tracker() { this.reset(); }
  var T = Tracker.prototype;
  T.reset = function () {
    this.state = 'idle';     // idle | settle | still | move | done
    this.win = [];           // recent {t, w (world accel incl. bias), m (|a| after bias), r}
    this.bias = [0, 0, 0];
    this.path = [[0, 0, 0]]; // corrected positions (metres, world frame)
    this.stops = [0];        // path indices where the device stood still (corners)
    this.live = [];          // uncorrected positions of the movement in progress
    this.pos = [0, 0, 0];
    this.seg = null;         // samples of the movement in progress
    this.stillSince = null;
    this.Rfix = null;        // frozen orientation (no gyro)
    this.segs = 0; this.longSegs = 0; this.maxSeg = 0;
    this.t0 = null; this.lastT = null;
    this.gyro = null;        // true / false once known
    this.version = 0;        // bumps when path/live change (for redraws)
  };
  T.start = function () { this.reset(); this.state = 'settle'; };

  // s = { t: seconds, acc: [x,y,z] | null (linear, device), aig: [x,y,z] (incl. gravity, device),
  //       rr: deg/s magnitude | null, ori: {a,b,g} | null }
  T.feed = function (s) {
    if (this.state === 'idle' || this.state === 'done') return;
    if (this.lastT != null && s.t <= this.lastT) return;
    if (this.t0 == null) this.t0 = s.t;
    this.lastT = s.t;
    var gyro = s.rr != null && s.ori && s.ori.b != null;
    if (this.gyro == null) this.gyro = gyro;
    var w;
    if (this.gyro && s.ori) {
      var R = rotMatrix(s.ori.a || 0, s.ori.b, s.ori.g);
      w = s.acc ? mul(R, s.acc) : (function (v) { v[2] -= G; return v; })(mul(R, s.aig));
    } else {
      if (!this.Rfix) this.Rfix = alignToZ(s.aig);
      w = mul(this.Rfix, s.aig); w[2] -= G;
    }
    var a = [w[0] - this.bias[0], w[1] - this.bias[1], w[2] - this.bias[2]];
    var m = len(a);
    this.win.push({ t: s.t, w: w, a: a, m: m, r: s.rr, aig: s.aig });
    while (this.win.length && s.t - this.win[0].t > WIN) this.win.shift();
    // still = the acceleration barely changes in the window (noise only), its mean is ~0 once the
    // bias is known, and the device isn't turning
    var still = false, nw = this.win.length;
    if (s.t - this.win[0].t >= WIN * 0.8) {
      var mx = 0, my = 0, mz = 0, rmax = 0, i;
      for (i = 0; i < nw; i++) {
        mx += this.win[i].a[0]; my += this.win[i].a[1]; mz += this.win[i].a[2];
        if (this.win[i].r != null) rmax = Math.max(rmax, this.win[i].r);
      }
      mx /= nw; my /= nw; mz /= nw;
      var sd = 0;
      for (i = 0; i < nw; i++) {
        var q = this.win[i].a;
        sd += (q[0] - mx) * (q[0] - mx) + (q[1] - my) * (q[1] - my) + (q[2] - mz) * (q[2] - mz);
      }
      sd = Math.sqrt(sd / nw);
      still = sd < S_STILL && rmax < R_STILL && (this.state === 'settle' || Math.hypot(mx, my, mz) < A_STILL);
    }
    this.hot = m > A_MOVE ? (this.hot || 0) + 1 : 0;
    var smp = { t: s.t, a: a };

    if (this.state === 'settle') {
      if (still) {
        if (this.stillSince == null) this.stillSince = s.t;
        this.restBias();
        if (s.t - this.stillSince >= SETTLE) this.state = 'still';
      } else { this.stillSince = null; }
      return;
    }
    if (this.state === 'still') {
      if (still) this.restBias();
      if (this.hot >= 2) {
        // start a movement; take the last few still-ish samples as pre-roll
        this.state = 'move';
        // pre-roll: the whole window, so the gentle start of the movement isn't lost
        this.seg = this.win.map(function (q) { return { t: q.t, a: q.a }; });
        this.seg[0].a = [0, 0, 0];
        this.live = []; this.stillSince = null;
        this.integrateLive();
      }
      return;
    }
    if (this.state === 'move') {
      this.seg.push(smp);
      if (still) {
        if (this.stillSince == null) this.stillSince = this.win[0].t;
        if (s.t - this.stillSince >= HOLD) this.closeSeg(this.stillSince);
      } else this.stillSince = null;
      if (this.state === 'move') this.integrateLive();
    }
  };
  // during a stop: the mean world acceleration is the bias; recompute the no-gyro orientation too
  T.restBias = function () {
    var n = this.win.length, sx = 0, sy = 0, sz = 0;
    for (var i = 0; i < n; i++) { sx += this.win[i].w[0]; sy += this.win[i].w[1]; sz += this.win[i].w[2]; }
    var k = this.state === 'settle' ? 0.3 : 0.1;
    this.bias = [this.bias[0] + k * (sx / n - this.bias[0]), this.bias[1] + k * (sy / n - this.bias[1]),
      this.bias[2] + k * (sz / n - this.bias[2])];
  };
  T.integrateLive = function () {
    var seg = this.seg, v = [0, 0, 0], p = this.pos.slice(), out = [];
    for (var i = 1; i < seg.length; i++) {
      var dt = seg[i].t - seg[i - 1].t;
      for (var k = 0; k < 3; k++) {
        var nv = v[k] + 0.5 * (seg[i].a[k] + seg[i - 1].a[k]) * dt;
        p[k] += 0.5 * (v[k] + nv) * dt; v[k] = nv;
      }
      if (i % 2 === 0 || i === seg.length - 1) out.push(p.slice());
    }
    this.live = out; this.version++;
  };
  // end a movement at time tEnd: zero-velocity correction, then add its positions to the path
  T.closeSeg = function (tEnd, forced) {
    var seg = this.seg.filter(function (q) { return q.t <= tEnd + 1e-9; });
    this.seg = null; this.live = []; this.state = 'still'; this.stillSince = null;
    if (seg.length < 3) { this.version++; return; }
    var n = seg.length, vs = [[0, 0, 0]], v = [0, 0, 0], i, k;
    for (i = 1; i < n; i++) {
      var dt = seg[i].t - seg[i - 1].t;
      for (k = 0; k < 3; k++) v[k] += 0.5 * (seg[i].a[k] + seg[i - 1].a[k]) * dt;
      vs.push(v.slice());
    }
    var t0 = seg[0].t, dur = seg[n - 1].t - t0 || 1e-6, vEnd = vs[n - 1];
    var p = this.pos.slice(), prev = [0, 0, 0];
    for (i = 1; i < n; i++) {
      var f = (seg[i].t - t0) / dur, dt2 = seg[i].t - seg[i - 1].t;
      var vc = [vs[i][0] - vEnd[0] * f, vs[i][1] - vEnd[1] * f, vs[i][2] - vEnd[2] * f];
      for (k = 0; k < 3; k++) p[k] += 0.5 * (prev[k] + vc[k]) * dt2;
      prev = vc;
      if (i % 2 === 0 || i === n - 1) this.path.push(p.slice());
    }
    if (Math.hypot(p[0] - this.pos[0], p[1] - this.pos[1], p[2] - this.pos[2]) < 0.01) {
      this.path.length = this.stops[this.stops.length - 1] + 1;   // a twitch, not a movement
      this.version++; return;
    }
    this.pos = p;
    this.stops.push(this.path.length - 1);
    this.segs++;
    this.maxSeg = Math.max(this.maxSeg, dur);
    if (dur > LONG) this.longSegs++;
    if (forced) this.forced = true;
    this.version++;
  };
  // the user pressed stop: drop a movement that only just began (the finger on the button),
  // otherwise end it here as if the device had stopped
  T.finish = function () {
    if (this.state === 'move' && this.seg) {
      var t = this.seg[this.seg.length - 1].t;
      if (t - this.seg[0].t < 0.7) { this.seg = null; this.live = []; }
      else this.closeSeg(this.stillSince != null ? this.stillSince : t, this.stillSince == null);
    }
    this.state = 'done'; this.version++;
  };
  T.points = function () {
    return this.live.length ? this.path.concat(this.live) : this.path;
  };

  // ---------- shape analysis ----------
  // plane: 'line' | 'flat' | 'wall' | '3d'. Returns coordinates to draw + measurements (metres).
  function principalAngle(pts) {   // main direction of the horizontal (x, y) spread
    var n = pts.length, mx = 0, my = 0, i;
    for (i = 0; i < n; i++) { mx += pts[i][0]; my += pts[i][1]; }
    mx /= n; my /= n;
    var sxx = 0, syy = 0, sxy = 0;
    for (i = 0; i < n; i++) {
      var dx = pts[i][0] - mx, dy = pts[i][1] - my;
      sxx += dx * dx; syy += dy * dy; sxy += dx * dy;
    }
    return 0.5 * Math.atan2(2 * sxy, sxx - syy);
  }
  function analyze(pts, plane, stops) {
    var res = { plane: plane, n: pts.length };
    if (pts.length < 2) { res.empty = true; return res; }
    var i, L = 0;
    for (i = 1; i < pts.length; i++) {
      L += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1], pts[i][2] - pts[i - 1][2]);
    }
    var ang = principalAngle(pts), c = Math.cos(-ang), s = Math.sin(-ang);
    var rot = pts.map(function (p) { return [p[0] * c - p[1] * s, p[0] * s + p[1] * c, p[2]]; });
    var first = pts[0], last = pts[pts.length - 1];
    res.straight = Math.hypot(last[0] - first[0], last[1] - first[1], last[2] - first[2]);
    res.horiz = Math.hypot(last[0] - first[0], last[1] - first[1]);
    res.vert = last[2] - first[2];
    var P2;
    if (plane === 'flat') P2 = rot.map(function (p) { return [p[0], p[1]]; });
    else if (plane === 'wall') P2 = rot.map(function (p) { return [p[0], p[2]]; });
    if (P2) {
      var b = bbox(P2);
      res.pts2 = P2; res.w = b.w; res.h = b.h; res.box = b;
      L = 0;
      for (i = 1; i < P2.length; i++) L += Math.hypot(P2[i][0] - P2[i - 1][0], P2[i][1] - P2[i - 1][1]);
      var a = P2[0], z = P2[P2.length - 1];
      res.gap = Math.hypot(z[0] - a[0], z[1] - a[1]);
      var A = 0;
      for (i = 0; i < P2.length; i++) {
        var p = P2[i], q = P2[(i + 1) % P2.length];
        A += p[0] * q[1] - q[0] * p[1];
      }
      res.area = Math.abs(A) / 2;
      res.closed = L > 0.2 && res.gap < 0.25 * L;
    } else {
      var b3 = bbox(rot);
      res.pts3 = rot; res.w = b3.w; res.d = b3.h; res.h = b3.d; res.box = b3;
    }
    res.length = L;
    // straight length of each side between stops, in the drawn coordinates
    var C = res.pts2 || res.pts3;
    res.sides = [];
    (stops || []).forEach(function (j, k, arr) {
      if (k === 0 || j >= C.length) return;
      var i0 = arr[k - 1], p = C[i0], q = C[j], d = 0;
      for (var m = 0; m < p.length; m++) d += (q[m] - p[m]) * (q[m] - p[m]);
      res.sides.push({ i: i0, j: j, len: Math.sqrt(d) });
    });
    return res;
  }
  function bbox(P) {
    var b = { x0: Infinity, x1: -Infinity, y0: Infinity, y1: -Infinity, z0: Infinity, z1: -Infinity };
    P.forEach(function (p) {
      b.x0 = Math.min(b.x0, p[0]); b.x1 = Math.max(b.x1, p[0]);
      b.y0 = Math.min(b.y0, p[1]); b.y1 = Math.max(b.y1, p[1]);
      if (p.length > 2) { b.z0 = Math.min(b.z0, p[2]); b.z1 = Math.max(b.z1, p[2]); }
    });
    b.w = b.x1 - b.x0; b.h = b.y1 - b.y0; b.d = p3(b) ? b.z1 - b.z0 : 0;
    return b;
    function p3(bb) { return isFinite(bb.z0); }
  }

  var api = { Tracker: Tracker, analyze: analyze, rotMatrix: rotMatrix, mul: mul, upFromOri: upFromOri,
    alignToZ: alignToZ, G: G };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.MTrack = api;
})(this);
