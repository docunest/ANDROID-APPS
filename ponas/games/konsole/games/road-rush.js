// Road Rush — arcade coastal road racer (pseudo-3D), 1–2 players split screen. Steer by tilting
// the phone (wheel layout), or the stick / D-pad. A = gas, B = brake.
(function () {
  var SEG = 200, ROAD = 2000, LANES = 3, CAM_H = 1000, DEPTH = 1 / Math.tan((100 / 2) * Math.PI / 180);
  var LAPS = 3, MAXV = SEG * 60, ACC = MAXV / 5, BRK = -MAXV, DEC = -MAXV / 5, OFF_DEC = -MAXV / 2, OFF_MAX = MAXV / 4, CENTRI = 0.3;
  var C = {
    light: { road: "#6b6b6b", grass: "#7fbf4d", rumble: "#e8e8e8", lane: "#ffffff" },
    dark: { road: "#646464", grass: "#72b043", rumble: "#c43b3b", lane: null },
    sand: { light: "#e9d39b", dark: "#dfc78a" },
  };
  var CAR_COLORS = ["#ffd400", "#ffffff", "#ff7a00", "#9b5cff", "#00b3a4", "#ff4f9a"];

  function easeIn(a, b, p) { return a + (b - a) * p * p; }
  function easeInOut(a, b, p) { return a + (b - a) * ((-Math.cos(p * Math.PI) / 2) + 0.5); }

  function buildTrack() {
    var segs = [];
    function lastY() { return segs.length ? segs[segs.length - 1].p2.y : 0; }
    function add(curve, y) {
      var n = segs.length;
      segs.push({ index: n, p1: { x: 0, y: lastY(), z: n * SEG }, p2: { x: 0, y: y, z: (n + 1) * SEG }, curve: curve, sprites: [], cars: [], zone: zoneAt(n) });
    }
    function road(enter, hold, leave, curve, hill) {
      var y0 = lastY(), y1 = y0 + (hill || 0) * SEG, total = enter + hold + leave, i;
      for (i = 0; i < enter; i++) add(easeIn(0, curve, i / enter), easeInOut(y0, y1, i / total));
      for (i = 0; i < hold; i++) add(curve, easeInOut(y0, y1, (enter + i) / total));
      for (i = 0; i < leave; i++) add(easeInOut(curve, 0, i / leave), easeInOut(y0, y1, (enter + hold + i) / total));
    }
    function zoneAt(n) { return n < 260 ? "coast" : n < 560 ? "olive" : "desert"; }
    road(10, 40, 10, 0, 0);
    road(25, 50, 25, -3, 20);
    road(25, 25, 25, 0, -20);
    road(25, 50, 25, 4, 0);
    road(20, 20, 20, -2, 40);
    road(30, 60, 30, 5, -40);
    road(20, 30, 20, 0, 10);
    road(25, 40, 25, -5, 0);
    road(25, 25, 25, 2, 30);
    road(30, 50, 30, -3, -30);
    road(20, 40, 20, 0, 0);
    road(25, 25, 25, 6, 0);
    road(25, 50, 25, -2, -10);
    // Close the loop back to height 0.
    var y0 = lastY(); for (var i = 0; i < 40; i++) add(0, easeInOut(y0, 0, i / 40));
    // Roadside scenery
    segs.forEach(function (s, n) {
      if (n % 3 !== 0 || n < 12) return;
      var r = Math.random();
      var kind = s.zone === "coast" ? (r < 0.5 ? "palm" : r < 0.65 ? "house" : "bush") : s.zone === "olive" ? (r < 0.6 ? "olive" : r < 0.75 ? "house" : "bush") : (r < 0.6 ? "cactus" : r < 0.75 ? "rock" : "bush");
      var side = s.zone === "coast" ? 1 : (Math.random() < 0.5 ? -1 : 1); // the sea is on the left on the coast
      s.sprites.push({ kind: kind, offset: side * (1.3 + Math.random() * 2.5) });
      if (s.zone !== "coast" && Math.random() < 0.4) s.sprites.push({ kind: "bush", offset: -side * (1.4 + Math.random() * 2) });
    });
    for (var k = 0; k < 8; k++) segs[20 + k * 4 * 25 % segs.length].sprites.push({ kind: "sign", offset: -1.25 });
    segs[0].start = true; segs[1].start = true;
    return segs;
  }

  function project(p, cx, cy, cz, w, h) {
    var x = p.x - cx, y = p.y - cy, z = p.z - cz;
    p.cz = z; var s = DEPTH / z; p.s = s;
    p.X = Math.round(w / 2 + s * x * w / 2); p.Y = Math.round(h / 2 - s * y * h / 2); p.W = Math.round(s * ROAD * w / 2);
  }

  PlayConsole.register({
    id: "road-rush", icon: "🏎️", color: "#e5484d", min: 1, max: 2,
    title: { lt: "Kelio lenktynės", en: "Road Rush" },
    layout: "wheel", layouts: ["wheel", "stick", "classic"], labels: { a: "Gas", b: "Brake" },
    create: function (api) {
      var segs = buildTrack(), N = segs.length, LEN = N * SEG;
      var players = api.players().filter(function (p, i) { return i === 0 || p.joined; });
      var racers = players.map(function (p, i) { return { i: i, name: p.name || "P" + (i + 1), color: p.color, z: i * SEG * 2, x: i === 0 ? -0.35 : 0.35, v: 0, lap: 1, laps: [], start: 0, done: false, bump: 0 }; });
      var traffic = [];
      for (var k = 0; k < 18; k++) traffic.push({ z: (300 + k * (LEN - 600) / 18) % LEN, x: [-0.66, 0, 0.66][k % 3], v: MAXV * (0.25 + Math.random() * 0.3), color: CAR_COLORS[k % CAR_COLORS.length] });
      var time = 0, countdown = 3.5, finished = null, engine = [], sky = 0;
      var a = api.audio();
      if (a) racers.forEach(function () { try { var o = a.createOscillator(), gn = a.createGain(); o.type = "sawtooth"; o.frequency.value = 60; gn.gain.value = 0; o.connect(gn); gn.connect(api.out()); o.start(); engine.push({ o: o, g: gn }); } catch (e) { /* no sound */ } });

      function seg(z) { return segs[Math.floor(z / SEG) % N]; }
      function pct(z) { return (z % SEG) / SEG; }

      function update(dt) {
        if (finished) {
          finished.t += dt;
          for (var j = 0; j < 2; j++) { var ii = api.input(j); if (finished.t > 1.5 && (ii.pressed.a || ii.pressed.start)) { api.quit(); return; } }
          return;
        }
        if (countdown > 0) { var before = Math.ceil(countdown); countdown -= dt; if (Math.ceil(countdown) !== before) api.tone(countdown > 0 ? 440 : 880, 0.2, "square", 0.15); return; }
        time += dt;
        racers.forEach(function (r) {
          if (r.done) { r.v = Math.max(0, r.v - MAXV * dt); r.z = (r.z + r.v * dt) % LEN; return; }
          var inp = api.input(r.i), s = seg(r.z + 0), sp = r.v / MAXV;
          var steer = Math.abs(inp.tilt) > 0.05 ? inp.tilt : inp.x;
          var dx = dt * 2 * sp;
          r.x += steer * dx * 1.2;
          r.x -= dx * sp * s.curve * CENTRI;
          if (inp.b.a || inp.b.up) r.v += ACC * dt; else if (inp.b.b || inp.b.down) r.v += BRK * dt; else r.v += DEC * dt;
          if ((r.x < -1 || r.x > 1) && r.v > OFF_MAX) { r.v += OFF_DEC * dt; if (Math.random() < 0.2) api.buzz(r.i, 15); }
          r.x = Math.max(-2.5, Math.min(2.5, r.x)); r.v = Math.max(0, Math.min(MAXV, r.v));
          // traffic
          traffic.forEach(function (c) {
            var dz = (c.z - r.z + LEN) % LEN;
            if (dz < SEG * 0.9 && Math.abs(c.x - r.x) < 0.45 && r.v > c.v) { r.v = c.v * 0.6; r.bump = 0.4; api.buzz(r.i, 120); api.sfx("hit"); }
          });
          racers.forEach(function (o) {
            if (o === r) return; var dz = (o.z - r.z + LEN) % LEN;
            if (dz < SEG * 0.8 && Math.abs(o.x - r.x) < 0.4 && r.v > o.v) { r.v *= 0.85; r.x += r.x < o.x ? -0.1 : 0.1; api.buzz(r.i, 60); }
          });
          // roadside things
          var sNow = seg(r.z + SEG * 2);
          sNow.sprites.forEach(function (sp2) { if (sp2.kind !== "bush" && Math.abs(r.x - sp2.offset) < 0.35) { r.v = Math.min(r.v, MAXV / 5); r.x += r.x < sp2.offset ? -0.2 : 0.2; api.buzz(r.i, 150); api.sfx("hit"); } });
          var oldZ = r.z;
          r.z = r.z + r.v * dt;
          if (r.z >= LEN) { r.z -= LEN; r.laps.push(time); r.lap++; api.sfx(r.lap > LAPS ? "win" : "coin"); if (r.lap > LAPS) { r.done = true; r.finish = time; } }
          r.bump = Math.max(0, r.bump - dt);
          void oldZ;
        });
        traffic.forEach(function (c) { c.z = (c.z + c.v * dt) % LEN; });
        engine.forEach(function (e, i) { var r = racers[i]; if (r) { e.o.frequency.value = 50 + (r.v / MAXV) * 180; e.g.gain.value = r.done ? 0 : 0.025 + (r.v / MAXV) * 0.03; } });
        if (racers.every(function (r) { return r.done; })) { finished = { t: 0 }; engine.forEach(function (e) { e.g.gain.value = 0; }); }
      }

      function place(r) { var ahead = 0; racers.forEach(function (o) { if (o !== r && ((o.lap - 1) * LEN + o.z) > ((r.lap - 1) * LEN + r.z)) ahead++; }); return ahead + 1; }

      function view(g, r, vx, vy, w, h) {
        g.save(); g.beginPath(); g.rect(vx, vy, w, h); g.clip(); g.translate(vx, vy);
        var base = seg(r.z), bp = pct(r.z), py = base.p1.y + (base.p2.y - base.p1.y) * bp + CAM_H;
        var zone = base.zone;
        // sky + far hills (shift with curves)
        sky = sky || 0;
        var grd = g.createLinearGradient(0, 0, 0, h * 0.6);
        if (zone === "desert") { grd.addColorStop(0, "#ff9e5e"); grd.addColorStop(1, "#ffd59a"); } else { grd.addColorStop(0, "#3d8bff"); grd.addColorStop(1, "#bfe3ff"); }
        g.fillStyle = grd; g.fillRect(0, 0, w, h);
        g.fillStyle = zone === "desert" ? "#fff3c0" : "#fff8d6"; g.beginPath(); g.arc(w * 0.75, h * 0.18, h * 0.08, 0, 7); g.fill();
        var shift = (r.skyX || 0);
        g.fillStyle = zone === "desert" ? "#c9764a" : "#5f8f6a";
        g.beginPath(); g.moveTo(0, h * 0.55);
        for (var hx = 0; hx <= w; hx += 16) g.lineTo(hx, h * 0.55 - (Math.sin((hx + shift) / 70) * 0.5 + Math.sin((hx + shift) / 23) * 0.2 + 0.7) * h * 0.12);
        g.lineTo(w, h * 0.6); g.lineTo(0, h * 0.6); g.fill();
        // road
        var dx = -base.curve * bp, x = 0, maxy = h, n, s;
        var DRAW = h > 200 ? 110 : 80;
        for (n = 0; n < DRAW; n++) {
          s = segs[(base.index + n) % N];
          var looped = s.index < base.index, cz = r.z - (looped ? LEN : 0);
          project(s.p1, r.x * ROAD - x, py, cz, w, h);
          project(s.p2, r.x * ROAD - x - dx, py, cz, w, h);
          x += dx; dx += s.curve;
          s.clip = maxy;
          if (s.p1.cz <= DEPTH || s.p2.Y >= s.p1.Y || s.p2.Y >= maxy) continue;
          var light = Math.floor(s.index / 3) % 2 === 0, col = light ? C.light : C.dark;
          var y1 = s.p1.Y + 1, y2 = s.p2.Y; // +1 px overlap hides seams between segments
          // ground: sea on the left at the coast
          g.fillStyle = s.zone === "desert" ? (light ? C.sand.light : C.sand.dark) : s.zone === "coast" ? (light ? C.sand.light : C.sand.dark) : col.grass;
          g.fillRect(0, y2, w, y1 - y2 + 1);
          if (s.zone === "coast") { g.fillStyle = light ? "#2c8fd6" : "#2a86c9"; var edge1 = s.p1.X - s.p1.W * 1.6, edge2 = s.p2.X - s.p2.W * 1.6; quad(g, 0, y1, Math.max(0, edge1), y1, Math.max(0, edge2), y2, 0, y2); }
          var r1 = s.p1.W / 6, r2 = s.p2.W / 6;
          g.fillStyle = col.rumble;
          quad(g, s.p1.X - s.p1.W - r1, y1, s.p1.X - s.p1.W, y1, s.p2.X - s.p2.W, y2, s.p2.X - s.p2.W - r2, y2);
          quad(g, s.p1.X + s.p1.W + r1, y1, s.p1.X + s.p1.W, y1, s.p2.X + s.p2.W, y2, s.p2.X + s.p2.W + r2, y2);
          g.fillStyle = s.start ? (light ? "#fff" : "#111") : col.road;
          quad(g, s.p1.X - s.p1.W, y1, s.p1.X + s.p1.W, y1, s.p2.X + s.p2.W, y2, s.p2.X - s.p2.W, y2);
          if (col.lane && !s.start) {
            g.fillStyle = col.lane; var l1 = s.p1.W / 40, l2 = s.p2.W / 40;
            for (var ln = 1; ln < LANES; ln++) { var lx1 = s.p1.X - s.p1.W + ln * 2 * s.p1.W / LANES, lx2 = s.p2.X - s.p2.W + ln * 2 * s.p2.W / LANES; quad(g, lx1 - l1, y1, lx1 + l1, y1, lx2 + l2, y2, lx2 - l2, y2); }
          }
          maxy = y2;
        }
        // sprites and cars, far to near
        for (n = DRAW - 1; n > 0; n--) {
          s = segs[(base.index + n) % N];
          if (!s.p1.s || s.p1.cz <= DEPTH) continue;
          var sc = s.p1.s;
          s.sprites.forEach(function (sp) { sprite(g, sp.kind, s.p1.X + sc * sp.offset * ROAD * w / 2, s.p1.Y, sc * w / 2, s.clip); });
          traffic.forEach(function (c) { if (seg(c.z) === s) { var cp = pct(c.z); var X = s.p1.X + (s.p2.X - s.p1.X) * cp + (s.p1.s + (s.p2.s - s.p1.s) * cp) * c.x * ROAD * w / 2; var Y = s.p1.Y + (s.p2.Y - s.p1.Y) * cp; car(g, X, Y, (s.p1.s + (s.p2.s - s.p1.s) * cp) * w / 2, c.color, s.clip); } });
          racers.forEach(function (o) { if (o !== r && seg(o.z) === s) { var cp2 = pct(o.z), sc2 = s.p1.s + (s.p2.s - s.p1.s) * cp2; car(g, s.p1.X + (s.p2.X - s.p1.X) * cp2 + sc2 * o.x * ROAD * w / 2, s.p1.Y + (s.p2.Y - s.p1.Y) * cp2, sc2 * w / 2, o.color, s.clip, true); } });
        }
        // own car
        var bounce = (r.v > 0 ? Math.sin(time * 40) * 1.2 : 0) + (r.bump > 0 ? Math.sin(time * 70) * 3 : 0);
        var steer = api.input(r.i); var lean = Math.abs(steer.tilt) > 0.05 ? steer.tilt : steer.x;
        ownCar(g, w / 2, h - 8 + bounce, Math.min(w, h * 2.2) / 640 * 1.25, r.color, lean);
        r.skyX = (r.skyX || 0) + base.curve * (r.v / MAXV) * 2;
        // HUD (below the Ponas app's pause/close buttons on the tablet)
        var hy = window.Ponas && vy === 0 ? 70 : 0; g.translate(0, hy);
        g.fillStyle = "rgba(0,0,0,.45)"; g.fillRect(6, 6, 170, 40);
        g.fillStyle = "#fff"; g.font = "bold 15px system-ui"; g.textAlign = "left";
        g.fillText((r.name || "") .slice(0, 10) + (racers.length > 1 ? "  #" + place(r) : ""), 12, 22);
        g.font = "13px system-ui"; g.fillText(api.t("Ratas ", "Lap ") + Math.min(LAPS, r.lap) + "/" + LAPS + "   " + Math.round(r.v / MAXV * 180) + " km/h", 12, 40);
        g.textAlign = "right"; g.fillText(fmt(time), w - 10, 22); g.textAlign = "left";
        g.translate(0, -hy);
        if (r.done) banner(g, w, h, api.t("Finišas! ", "Finished! ") + fmt(r.finish) + (racers.length > 1 ? "  #" + place(r) : ""));
        g.restore();
      }
      function banner(g, w, h, text) { g.fillStyle = "rgba(0,0,0,.55)"; g.fillRect(0, h / 2 - 26, w, 52); g.fillStyle = "#fff"; g.font = "bold 24px system-ui"; g.textAlign = "center"; g.fillText(text, w / 2, h / 2 + 8); g.textAlign = "left"; }
      function fmt(s) { var m = Math.floor(s / 60), x = s - m * 60; return m + ":" + (x < 10 ? "0" : "") + x.toFixed(1); }

      function draw(g) {
        if (racers.length === 1) view(g, racers[0], 0, 0, api.W, api.H);
        else { view(g, racers[0], 0, 0, api.W, api.H / 2 - 1); view(g, racers[1], 0, api.H / 2 + 1, api.W, api.H / 2 - 1); g.fillStyle = "#000"; g.fillRect(0, api.H / 2 - 1, api.W, 2); }
        if (countdown > 0) { g.fillStyle = "#fff"; g.font = "bold 64px system-ui"; g.textAlign = "center"; g.strokeStyle = "#000"; g.lineWidth = 6; var txt = Math.ceil(countdown) > 3 ? api.t("Pasiruošę?", "Ready?") : String(Math.ceil(countdown)); g.strokeText(txt, api.W / 2, api.H / 2 + 20); g.fillText(txt, api.W / 2, api.H / 2 + 20); g.textAlign = "left"; }
        if (finished) {
          g.fillStyle = "rgba(10,8,30,.82)"; g.fillRect(120, 80, 400, 200); g.fillStyle = "#fff"; g.textAlign = "center"; g.font = "bold 26px system-ui";
          var sorted = racers.slice().sort(function (a2, b2) { return a2.finish - b2.finish; });
          g.fillText(sorted.length > 1 ? "🏆 " + sorted[0].name : "🏁 " + fmt(sorted[0].finish), 320, 130);
          g.font = "16px system-ui"; sorted.forEach(function (r, i) { g.fillStyle = r.color; g.fillText((i + 1) + ". " + r.name + "  " + fmt(r.finish), 320, 170 + i * 26); });
          g.fillStyle = "#a9a3c9"; g.font = "14px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), 320, 260); g.textAlign = "left";
        }
      }
      return { update: update, draw: draw, end: function () { engine.forEach(function (e) { try { e.o.stop(); } catch (x) { /* ignore */ } }); } };
    },
  });

  function quad(g, x1, y1, x2, y2, x3, y3, x4, y4) { g.beginPath(); g.moveTo(x1, y1); g.lineTo(x2, y2); g.lineTo(x3, y3); g.lineTo(x4, y4); g.closePath(); g.fill(); }

  function sprite(g, kind, x, y, s, clip) {
    var u = s * 900; // world units → px
    if (u < 0.6) return;
    g.save(); g.beginPath(); g.rect(x - u * 3, 0, u * 6, clip); g.clip();
    switch (kind) {
      case "palm":
        g.fillStyle = "#8a5a2b"; g.fillRect(x - u * 0.06, y - u * 1.6, u * 0.12, u * 1.6);
        g.fillStyle = "#2e9a3f"; for (var i = 0; i < 5; i++) { g.beginPath(); g.ellipse(x + Math.cos(i * 1.25) * u * 0.35, y - u * 1.6 + Math.sin(i * 1.25) * u * 0.12, u * 0.4, u * 0.1, i * 1.25, 0, 7); g.fill(); }
        break;
      case "olive":
        g.fillStyle = "#6b4a2b"; g.fillRect(x - u * 0.07, y - u * 0.7, u * 0.14, u * 0.7);
        g.fillStyle = "#7d9a5a"; g.beginPath(); g.arc(x, y - u * 0.9, u * 0.45, 0, 7); g.fill(); g.fillStyle = "#91ad6b"; g.beginPath(); g.arc(x - u * 0.15, y - u * 1.0, u * 0.25, 0, 7); g.fill();
        break;
      case "cactus":
        g.fillStyle = "#3f8f4f"; g.fillRect(x - u * 0.1, y - u * 1.1, u * 0.2, u * 1.1); g.fillRect(x - u * 0.35, y - u * 0.75, u * 0.12, u * 0.35); g.fillRect(x - u * 0.35, y - u * 0.5, u * 0.3, u * 0.1); g.fillRect(x + u * 0.22, y - u * 0.9, u * 0.12, u * 0.4); g.fillRect(x + u * 0.05, y - u * 0.6, u * 0.3, u * 0.1);
        break;
      case "rock": g.fillStyle = "#a0705a"; g.beginPath(); g.ellipse(x, y - u * 0.25, u * 0.5, u * 0.3, 0, 0, 7); g.fill(); break;
      case "bush": g.fillStyle = "#4f8f3a"; g.beginPath(); g.ellipse(x, y - u * 0.15, u * 0.35, u * 0.18, 0, 0, 7); g.fill(); break;
      case "house":
        g.fillStyle = "#f4efe6"; g.fillRect(x - u * 0.6, y - u * 0.8, u * 1.2, u * 0.8);
        g.fillStyle = "#c8553d"; g.beginPath(); g.moveTo(x - u * 0.7, y - u * 0.8); g.lineTo(x, y - u * 1.2); g.lineTo(x + u * 0.7, y - u * 0.8); g.fill();
        g.fillStyle = "#3e6fa8"; g.fillRect(x - u * 0.4, y - u * 0.6, u * 0.2, u * 0.2); g.fillRect(x + u * 0.2, y - u * 0.6, u * 0.2, u * 0.2);
        break;
      case "sign":
        g.fillStyle = "#555"; g.fillRect(x - u * 0.03, y - u * 0.9, u * 0.06, u * 0.9);
        g.fillStyle = "#1e5eb8"; g.fillRect(x - u * 0.4, y - u * 1.2, u * 0.8, u * 0.35); g.fillStyle = "#fff"; g.font = "bold " + Math.max(6, u * 0.2) + "px system-ui"; g.textAlign = "center"; g.fillText("➜ Lisboa", x, y - u * 0.96); g.textAlign = "left";
        break;
    }
    g.restore();
  }
  function car(g, x, y, s, color, clip, player) {
    var u = s * 800; if (u < 1) return;
    g.save(); g.beginPath(); g.rect(x - u, 0, u * 2, clip); g.clip();
    g.fillStyle = "#111"; g.fillRect(x - u * 0.45, y - u * 0.12, u * 0.2, u * 0.12); g.fillRect(x + u * 0.25, y - u * 0.12, u * 0.2, u * 0.12);
    g.fillStyle = color; g.fillRect(x - u * 0.5, y - u * 0.4, u, u * 0.3);
    g.fillStyle = player ? "#222" : "#333a"; g.fillRect(x - u * 0.35, y - u * 0.6, u * 0.7, u * 0.22);
    g.fillStyle = "#ff3030"; g.fillRect(x - u * 0.48, y - u * 0.34, u * 0.12, u * 0.06); g.fillRect(x + u * 0.36, y - u * 0.34, u * 0.12, u * 0.06);
    g.restore();
  }
  function ownCar(g, x, y, k, color, lean) {
    g.save(); g.translate(x, y); g.scale(k, k); g.rotate(lean * 0.04);
    g.fillStyle = "rgba(0,0,0,.3)"; g.beginPath(); g.ellipse(0, 0, 70, 10, 0, 0, 7); g.fill();
    g.fillStyle = "#111"; g.fillRect(-62, -24, 26, 24); g.fillRect(36, -24, 26, 24);
    g.fillStyle = color; g.beginPath(); g.moveTo(-66, -14); g.lineTo(66, -14); g.lineTo(60, -42); g.lineTo(-60, -42); g.fill();
    g.fillStyle = shade(color); g.beginPath(); g.moveTo(-42, -42); g.lineTo(42, -42); g.lineTo(32, -64); g.lineTo(-32, -64); g.fill();
    g.fillStyle = "#1a2433"; g.beginPath(); g.moveTo(-36, -44); g.lineTo(36, -44); g.lineTo(28, -60); g.lineTo(-28, -60); g.fill();
    g.fillStyle = "#ff3030"; g.fillRect(-60, -36, 20, 8); g.fillRect(40, -36, 20, 8);
    g.fillStyle = "#ffd400"; g.fillRect(-14, -30, 28, 8);
    g.restore();
  }
  function shade(hex) { var n = parseInt(hex.slice(1), 16), r = (n >> 16) * 0.75, gg = ((n >> 8) & 255) * 0.75, b = (n & 255) * 0.75; return "rgb(" + (r | 0) + "," + (gg | 0) + "," + (b | 0) + ")"; }
})();
