// Pure geometry and track maths, shared by the page and the tests (no DOM).
(function (root) {
  const RAD = Math.PI / 180;
  /** metres between two [lon, lat] */
  function dist(a, b) {
    const k = Math.cos(((a[1] + b[1]) / 2) * RAD);
    return Math.hypot((a[0] - b[0]) * 111320 * k, (a[1] - b[1]) * 110950);
  }
  /** Height model: {bbox,w,h} + Int16Array, north row first. null outside. */
  function heights(meta, data) {
    const [x0, y0, x1, y1] = meta.bbox, { w, h } = meta;
    return (lon, lat) => {
      const x = ((lon - x0) / (x1 - x0)) * w - 0.5, y = ((y1 - lat) / (y1 - y0)) * h - 0.5;
      const i = Math.floor(x), j = Math.floor(y);
      if (i < 0 || j < 0 || i >= w - 1 || j >= h - 1) return null;
      const u = x - i, v = y - j, o = j * w + i;
      return data[o] * (1 - u) * (1 - v) + data[o + 1] * u * (1 - v) + data[o + w] * (1 - u) * v + data[o + w + 1] * u * v;
    };
  }
  /** points [t,lon,lat,alt,acc] → segments; a pause over 10 min or a jump over 300 m starts a new one */
  function segments(pts) {
    const out = [];
    let cur = null, last = null;
    for (const p of pts) {
      if (last && p[0] - last[0] < 600000 && dist([p[1], p[2]], [last[1], last[2]]) < 300) cur.push(p);
      else out.push((cur = [p]));
      last = p;
    }
    return out;
  }
  /** climb and descent, ignoring wobble under `step` m */
  function climb(es, step = 5) {
    let up = 0, down = 0, ref = es[0];
    for (const e of es) {
      if (e - ref > step) { up += e - ref; ref = e; } else if (ref - e > step) { down += ref - e; ref = e; }
    }
    return { up: Math.round(up), down: Math.round(down) };
  }
  /** Walked track → profile [[metres, height]] and totals. Heights from the model; GPS height only outside it. */
  function trackProfile(pts, eleAt) {
    const raw = [];
    let d = 0, up = 0, down = 0, ms = 0;
    for (const seg of segments(pts)) {
      const start = raw.length;
      seg.forEach((p, i) => {
        if (i) { d += dist([p[1], p[2]], [seg[i - 1][1], seg[i - 1][2]]); ms += p[0] - seg[i - 1][0]; }
        const e = eleAt ? eleAt(p[1], p[2]) : null;
        const z = e ?? p[3];
        if (z != null) raw.push([d, z, p[1], p[2]]);
      });
      // smooth over ±30 m: a GPS wobble in a gorge jumps up the wall
      const s = raw.slice(start), sm = s.map((a, i) => {
        let w = 0, z = 0;
        for (let j = i; j >= 0 && a[0] - s[j][0] < 60; j--) { const k = Math.exp(-(((a[0] - s[j][0]) / 30) ** 2)); w += k; z += k * s[j][1]; }
        for (let j = i + 1; j < s.length && s[j][0] - a[0] < 60; j++) { const k = Math.exp(-(((a[0] - s[j][0]) / 30) ** 2)); w += k; z += k * s[j][1]; }
        return z / w;
      });
      sm.forEach((z, i) => (raw[start + i][1] = z));
      if (sm.length) { const c = climb(sm); up += c.up; down += c.down; }
    }
    const zs = raw.map((r) => r[1]);
    return { pts: raw, m: Math.round(d), up, down, ms, max: zs.length ? Math.round(zs.reduce((a, b) => Math.max(a, b), -1e9)) : null };
  }
  /** Nearest place on the route [lon,lat,ele,m]. `hint` (m) keeps you on the right side where start and finish overlap. */
  function onRoute(route, p, hint) {
    let best = null;
    const k = Math.cos(p[1] * RAD) * 111320, l = 110950;
    for (let i = 1; i < route.length; i++) {
      const a = route[i - 1], b = route[i];
      const ax = (a[0] - p[0]) * k, ay = (a[1] - p[1]) * l, bx = (b[0] - p[0]) * k, by = (b[1] - p[1]) * l;
      const dx = bx - ax, dy = by - ay, q = dx * dx + dy * dy;
      const t = q ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / q)) : 0;
      const off = Math.hypot(ax + t * dx, ay + t * dy), m = a[3] + t * (b[3] - a[3]);
      const cost = off + (hint == null ? m * 0.002 : Math.min(60, Math.abs(m - hint) * 0.02));
      if (!best || cost < best.cost) best = { cost, off, m, ele: a[2] + t * (b[2] - a[2]), p: [a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])] };
    }
    return best;
  }
  const api = { dist, heights, segments, climb, trackProfile, onRoute };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.Geo = api;
})(typeof self !== "undefined" ? self : this);
