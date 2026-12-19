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
  var A_MOVE = 0.32;       // m/s², |a| that starts a movement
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
    this.touching = false;   // finger on the screen = "I am moving" (no stop is detected)
    this.touchGo = false;    // the finger just went down: start a movement now
    this.vNow = 0; this.vPeak = 0;
    this.version = 0;        // bumps when path/live change (for redraws)
  };
  T.start = function () { this.reset(); this.state = 'settle'; };
  // the user holds a finger on the screen while moving and lets go at each corner
  T.touch = function (down) {
    if (down && !this.touching) this.touchGo = true;
    if (!down && this.touching) this.released = true;   // the user says: stopping now
    this.touching = !!down;
  };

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
    if (this.touching) still = false;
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
      if (this.hot >= 2 || this.touchGo) {
        this.touchGo = false;
        // start a movement; take the last few still-ish samples as pre-roll
        this.state = 'move';
        // pre-roll: the whole window, so the gentle start of the movement isn't lost
        this.seg = this.win.map(function (q) { return { t: q.t, a: q.a }; });
        this.seg[0].a = [0, 0, 0];
        this.live = []; this.stillSince = null; this.vPeak = 0; this.vNow = 0;
        this.integrateLive();
      }
      return;
    }
    if (this.state === 'move') {
      this.seg.push(smp);
      // A hand moving at a steady speed has ~zero acceleration too, which looks exactly like
      // standing still. So a "stop" only counts if the speed we integrated has also dropped
      // well below the movement's top speed (or the movement is long, where drift rules).
      var dur = s.t - this.seg[0].t;
      var vMax = this.released ? Math.max(0.15, 0.6 * this.vPeak) : Math.max(0.06, 0.35 * this.vPeak);
      if (still && (this.vNow < vMax || dur > 6)) {
        if (this.stillSince == null) this.stillSince = this.win[0].t;
        if (s.t - this.stillSince >= (this.released ? 0.08 : HOLD)) this.closeSeg(this.stillSince);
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
    this.vNow = len(v); this.vPeak = Math.max(this.vPeak, this.vNow);
    this.live = out; this.version++;
  };
  // end a movement at time tEnd: zero-velocity correction, then add its positions to the path
  T.closeSeg = function (tEnd, forced) {
    var seg = this.seg.filter(function (q) { return q.t <= tEnd + 1e-9; });
    this.seg = null; this.live = []; this.state = 'still'; this.stillSince = null; this.released = false;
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
  // the horizontal turn that gives the smallest bounding box: a rectangle (couch, table) comes
  // out square to the axes, whatever way it was drawn
  function boxAngle(pts) {
    var best = 0, bestA = Infinity, step = pts.length > 400 ? Math.ceil(pts.length / 400) : 1;
    for (var d = 0; d < 90; d++) {
      var a = d * Math.PI / 180, c = Math.cos(a), s = Math.sin(a);
      var x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
      for (var i = 0; i < pts.length; i += step) {
        var x = pts[i][0] * c + pts[i][1] * s, y = -pts[i][0] * s + pts[i][1] * c;
        if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
      }
      var A = (x1 - x0) * (y1 - y0) + 1e-6 * (x1 - x0);   // tie-break: prefer the longer side on x
      if (A < bestA) { bestA = A; best = a; }
    }
    // put the longer side along x
    var c2 = Math.cos(best), s2 = Math.sin(best), X0 = Infinity, X1 = -Infinity, Y0 = Infinity, Y1 = -Infinity;
    pts.forEach(function (p) {
      var x = p[0] * c2 + p[1] * s2, y = -p[0] * s2 + p[1] * c2;
      X0 = Math.min(X0, x); X1 = Math.max(X1, x); Y0 = Math.min(Y0, y); Y1 = Math.max(Y1, y);
    });
    if (Y1 - Y0 > X1 - X0) best += Math.PI / 2;
    // a line or a wall outline: the main direction matters, not the box
    var pa = principalAngle(pts);
    return bestA < 1e-4 ? pa : best;
  }
  function analyze(pts, plane, stops, angle) {
    var res = { plane: plane, n: pts.length };
    if (pts.length < 2) { res.empty = true; return res; }
    var i, L = 0;
    for (i = 1; i < pts.length; i++) {
      L += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1], pts[i][2] - pts[i - 1][2]);
    }
    var ang = angle != null ? angle : boxAngle(pts), c = Math.cos(-ang), s = Math.sin(-ang);
    res.angle = ang;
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

  // ---------- smoothing that keeps corners sharp ----------
  // Corners = the stops, plus sharp turns found inside a movement (turn > 50° over ~3 cm).
  // Between corners: a moving average over ~3 cm with the ends pinned, and a piece that is almost
  // straight (bulge < 8 % of its length) becomes a straight line — the bows left by sensor drift.
  function dist(a, b) { return Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]); }
  function smoothPath(pts, stops) {
    var n = pts.length;
    if (n < 3) return { pts: pts.slice(), corners: [0, Math.max(0, n - 1)] };
    var S = [0], i, j, k;
    for (i = 1; i < n; i++) S.push(S[i - 1] + dist(pts[i], pts[i - 1]));
    var cut = {};
    cut[0] = 1; cut[n - 1] = 1;
    (stops || []).forEach(function (q) { if (q < n) cut[q] = 1; });
    var hard = Object.keys(cut).map(Number).sort(function (a, b) { return a - b; });
    // sharp turns inside each movement
    for (var h = 1; h < hard.length; h++) {
      var a = hard[h - 1], b = hard[h], segL = S[b] - S[a];
      var R = Math.max(0.015, Math.min(0.04, segL * 0.12)), turns = [];
      for (i = a + 1; i < b; i++) {
        j = i; while (j > a && S[i] - S[j] < R) j--;
        k = i; while (k < b && S[k] - S[i] < R) k++;
        if (S[i] - S[j] < R * 0.8 || S[k] - S[i] < R * 0.8) { turns.push(0); continue; }
        var u = [pts[i][0] - pts[j][0], pts[i][1] - pts[j][1], pts[i][2] - pts[j][2]];
        var v = [pts[k][0] - pts[i][0], pts[k][1] - pts[i][1], pts[k][2] - pts[i][2]];
        var cs = (u[0] * v[0] + u[1] * v[1] + u[2] * v[2]) / ((len(u) * len(v)) || 1);
        turns.push(Math.acos(Math.max(-1, Math.min(1, cs))) * 180 / Math.PI);
      }
      var last = -Infinity;
      for (i = a + 1; i < b; i++) {
        var t = turns[i - a - 1];
        if (t < 50) continue;
        var isMax = true;
        for (k = Math.max(a + 1, i - 6); k <= Math.min(b - 1, i + 6); k++) if (turns[k - a - 1] > t) isMax = false;
        if (isMax && S[i] - last > 2 * R && S[i] - S[a] > R && S[b] - S[i] > R) { cut[i] = 1; last = S[i]; }
      }
    }
    var corners = Object.keys(cut).map(Number).sort(function (a, b) { return a - b; });
    var out = pts.map(function (p) { return p.slice(); });
    for (h = 1; h < corners.length; h++) {
      var a2 = corners[h - 1], b2 = corners[h], W = Math.min(0.03, (S[b2] - S[a2]) / 6);
      var lo = a2, hi = a2;
      for (i = a2 + 1; i < b2; i++) {
        var w = Math.min(W, S[i] - S[a2], S[b2] - S[i]);   // shrinks to 0 at the ends: ends stay put
        while (lo < i && S[i] - S[lo] > w) lo++;
        while (lo > a2 && S[i] - S[lo - 1] <= w) lo--;
        while (hi < b2 && S[hi + 1] - S[i] <= w) hi++;
        while (hi > i && S[hi] - S[i] > w) hi--;
        var sx = 0, sy = 0, sz = 0, c = 0;
        for (k = lo; k <= hi; k++) { sx += pts[k][0]; sy += pts[k][1]; sz += pts[k][2]; c++; }
        out[i] = [sx / c, sy / c, sz / c];
      }
      // nearly straight → straight
      var A = out[a2], B = out[b2], ch = dist(A, B), bulge = 0;
      if (ch > 0.02) {
        var d = [(B[0] - A[0]) / ch, (B[1] - A[1]) / ch, (B[2] - A[2]) / ch];
        for (i = a2 + 1; i < b2; i++) {
          var r = [out[i][0] - A[0], out[i][1] - A[1], out[i][2] - A[2]];
          var along = r[0] * d[0] + r[1] * d[1] + r[2] * d[2];
          bulge = Math.max(bulge, len([r[0] - along * d[0], r[1] - along * d[1], r[2] - along * d[2]]));
        }
        if (bulge < 0.08 * ch) {
          for (i = a2 + 1; i < b2; i++) {
            var f = (S[i] - S[a2]) / ((S[b2] - S[a2]) || 1);
            out[i] = [A[0] + (B[0] - A[0]) * f, A[1] + (B[1] - A[1]) * f, A[2] + (B[2] - A[2]) * f];
          }
        }
      }
    }
    return { pts: out, corners: corners };
  }

  var api = { Tracker: Tracker, analyze: analyze, smoothPath: smoothPath, rotMatrix: rotMatrix, mul: mul, upFromOri: upFromOri,
    alignToZ: alignToZ, G: G };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.MTrack = api;
})(this);
