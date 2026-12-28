// Hop Hop — side-scrolling jump-and-run for 1–2 players (co-op). Three worlds, made from a seeded
// level generator. ◀ ▶ move, A jump (hold = higher), B run. Stomp the walkers, grab coins, reach the flag.
(function () {
  var T = 20, ROWS = 18, GRAV = 1500, JUMP = 500, RUN = 130, SPRINT = 200;
  var WORLDS = [
    { name: { lt: "Paplūdimys", en: "Beach" }, sky: ["#58b7ff", "#cdeeff"], ground: "#e2c27a", top: "#f3dc9b", brick: "#c98b4a", hill: "#9fd7ff", seed: 7, len: 150, diff: 0 },
    { name: { lt: "Kalvos", en: "Hills" }, sky: ["#4aa3ff", "#d9f1c9"], ground: "#8a5a35", top: "#5fbf4a", brick: "#b06a3b", hill: "#7cc46a", seed: 21, len: 190, diff: 1 },
    { name: { lt: "Pilis naktį", en: "Castle at night" }, sky: ["#141a3a", "#3b2f6b"], ground: "#4a4a5a", top: "#77778a", brick: "#6b5a7a", hill: "#2c2a52", seed: 99, len: 220, diff: 2 },
  ];

  function rng(seed) { var s = seed >>> 0; return function () { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; }; }

  // Tiles: 0 air, 1 ground, 2 brick, 3 coin-block (used = 4), 5 spike, 6 one-way platform, 7 spring
  function makeLevel(w) {
    var R = rng(w.seed), cols = w.len, map = [], coins = [], enemies = [], flagX = (cols - 6) * T;
    for (var y = 0; y < ROWS; y++) { map.push(new Uint8Array(cols)); }
    var groundY = 14, x = 0;
    function fillGround(x0, x1, gy) { for (var cx = x0; cx < x1 && cx < cols; cx++) for (var cy = gy; cy < ROWS; cy++) map[cy][cx] = 1; }
    fillGround(0, 12, groundY); x = 12;
    var checkpoints = [2 * T];
    while (x < cols - 12) {
      var r = R(), len;
      if (r < 0.22) { // gap
        len = 2 + Math.floor(R() * (2 + w.diff)); x += len;
        if (len > 3) map[groundY - 3][x - Math.ceil(len / 2)] = 6;
      } else if (r < 0.4) { // step up / down
        groundY = Math.max(9, Math.min(15, groundY + (R() < 0.5 ? -1 : 1) * (1 + Math.floor(R() * 2))));
        len = 4 + Math.floor(R() * 5); fillGround(x, x + len, groundY); x += len;
      } else if (r < 0.58) { // floating bricks with a coin block and coins
        len = 6 + Math.floor(R() * 4); fillGround(x, x + len, groundY);
        var py = groundY - 4;
        for (var i = 1; i < 5; i++) map[py][x + i] = i === 2 ? 3 : 2;
        for (i = 1; i < 5; i++) coins.push({ x: (x + i) * T + 10, y: (py - 1) * T + 10 });
        x += len;
      } else if (r < 0.72) { // enemies on a flat run
        len = 7 + Math.floor(R() * 6); fillGround(x, x + len, groundY);
        var n = 1 + Math.floor(R() * (1 + w.diff));
        for (i = 0; i < n; i++) enemies.push({ x: (x + 2 + i * 3) * T, y: (groundY - 1) * T, vx: -40 - w.diff * 15, alive: true, fly: w.diff === 2 && R() < 0.3 });
        x += len;
      } else if (r < 0.82 && w.diff > 0) { // spikes
        len = 6; fillGround(x, x + len, groundY); map[groundY - 1][x + 2] = 5; map[groundY - 1][x + 3] = 5; if (w.diff > 1) map[groundY - 1][x + 4] = 5;
        coins.push({ x: (x + 3) * T + 10, y: (groundY - 4) * T });
        x += len;
      } else if (r < 0.9) { // spring to a high ledge
        len = 8; fillGround(x, x + len, groundY); map[groundY - 1][x + 2] = 7;
        for (i = 4; i < 8; i++) map[groundY - 7][x + i] = 6;
        for (i = 4; i < 8; i++) coins.push({ x: (x + i) * T + 10, y: (groundY - 8) * T + 10 });
        x += len;
      } else { // stairs
        for (i = 0; i < 4; i++) { fillGround(x + i, x + i + 1, groundY - i); }
        x += 4; groundY = Math.max(9, groundY - 3); fillGround(x, x + 3, groundY); x += 3;
      }
      if (x - checkpoints[checkpoints.length - 1] / T > 40) checkpoints.push((x - 2) * T);
      // coin trails
      if (R() < 0.3) for (i = 0; i < 3; i++) coins.push({ x: (x + i) * T + 10, y: (groundY - 2) * T });
    }
    fillGround(x, cols, groundY);
    flagX = (cols - 6) * T;
    var flagY = groundY * T;
    // Make sure checkpoints stand on ground.
    var cps = checkpoints.map(function (cx) { var c = Math.floor(cx / T); for (var yy = 0; yy < ROWS; yy++) if (map[yy][c]) return { x: cx, y: (yy - 1) * T }; return { x: cx, y: 0 }; });
    return { map: map, cols: cols, coins: coins, enemies: enemies, flag: { x: flagX, y: flagY }, checkpoints: cps };
  }

  PlayConsole.register({
    id: "hop-hop", icon: "🍄", color: "#30a46c", min: 1, max: 2,
    title: { lt: "Hop Hop", en: "Hop Hop" },
    layout: "classic", layouts: ["classic", "stick"], labels: { a: "Jump", b: "Run" },
    create: function (api) {
      var wi = 0, lvl, heroes, cam = 0, coinsGot = 0, t = 0, banner = 0, won = false, parts = [];
      var plist = api.players();
      function load() {
        lvl = makeLevel(WORLDS[wi]); cam = 0; banner = 2.5;
        heroes = plist.filter(function (p, i) { return i === 0 || p.joined; }).map(function (p, i) { return { i: i, color: p.color, name: p.name || "P" + (i + 1), x: 40 + i * 24, y: 200, vx: 0, vy: 0, ground: false, coyote: 0, buf: 0, face: 1, dead: 0, cp: 0, inv: 0 }; });
        // land them on ground
        heroes.forEach(function (h) { h.y = lvl.checkpoints[0].y - 18; });
      }
      load();
      function tile(cx, cy) { if (cx < 0) return 1; if (cy < 0 || cy >= ROWS || cx >= lvl.cols) return 0; return lvl.map[cy][cx]; }
      function solid(v) { return v === 1 || v === 2 || v === 3 || v === 4; }

      function moveHero(h, dt) {
        var inp = api.input(h.i);
        if (h.dead > 0) { h.dead -= dt; if (h.dead <= 0) respawn(h); return; }
        var dir = (inp.b.right ? 1 : 0) - (inp.b.left ? 1 : 0); if (!dir && Math.abs(inp.x) > 0.35) dir = inp.x > 0 ? 1 : -1;
        var top = inp.b.b ? SPRINT : RUN;
        h.vx += (dir * top - h.vx) * Math.min(1, dt * (h.ground ? 12 : 5));
        if (dir) h.face = dir;
        if (inp.pressed.a || inp.pressed.up) h.buf = 0.12;
        h.buf -= dt; h.coyote -= dt;
        if (h.buf > 0 && (h.ground || h.coyote > 0)) { h.vy = -JUMP; h.ground = false; h.coyote = 0; h.buf = 0; api.sfx("jump"); }
        if (!(inp.b.a || inp.b.up) && h.vy < -200) h.vy = -200; // short hop on release
        h.vy = Math.min(900, h.vy + GRAV * dt);
        // horizontal
        h.x += h.vx * dt;
        var W2 = 14, H2 = 18;
        var minX = cam + 2, maxX = cam + api.W - W2 - 2;
        if (h.x < minX) h.x = minX; if (h.x > maxX) h.x = maxX;
        collideX(h, W2, H2);
        // vertical
        var wasGround = h.ground; h.ground = false;
        h.y += h.vy * dt;
        collideY(h, W2, H2);
        if (wasGround && !h.ground && h.vy >= 0) h.coyote = 0.08;
        if (h.y > ROWS * T + 40) kill(h);
        h.inv = Math.max(0, h.inv - dt);
        // spikes & springs
        var fx = Math.floor((h.x + W2 / 2) / T), fy = Math.floor((h.y + H2 - 2) / T);
        if (tile(fx, fy) === 5 && h.inv <= 0) kill(h);
        if (tile(fx, Math.floor((h.y + H2 + 1) / T)) === 7 && h.vy >= 0) { h.vy = -JUMP * 1.55; api.sfx("jump"); api.buzz(h.i, 30); }
      }
      function collideX(h, w, hh) {
        var y0 = Math.floor(h.y / T), y1 = Math.floor((h.y + hh - 1) / T);
        if (h.vx > 0) { var cx = Math.floor((h.x + w) / T); for (var y = y0; y <= y1; y++) if (solid(tile(cx, y))) { h.x = cx * T - w - 0.01; h.vx = 0; } }
        else if (h.vx < 0) { var cx2 = Math.floor(h.x / T); for (var y2 = y0; y2 <= y1; y2++) if (solid(tile(cx2, y2))) { h.x = (cx2 + 1) * T + 0.01; h.vx = 0; } }
      }
      function collideY(h, w, hh) {
        var x0 = Math.floor((h.x + 1) / T), x1 = Math.floor((h.x + w - 1) / T), x;
        if (h.vy > 0) {
          var cy = Math.floor((h.y + hh) / T);
          for (x = x0; x <= x1; x++) {
            var v = tile(x, cy);
            if (solid(v) || ((v === 6 || v === 7) && h.y + hh - h.vy * 0.017 <= cy * T + 2)) { h.y = cy * T - hh; h.vy = 0; h.ground = true; }
          }
        } else if (h.vy < 0) {
          var cy2 = Math.floor(h.y / T);
          for (x = x0; x <= x1; x++) {
            var v2 = tile(x, cy2);
            if (solid(v2)) {
              h.y = (cy2 + 1) * T; h.vy = 0;
              if (v2 === 3) { lvl.map[cy2][x] = 4; coinsGot += 1; api.sfx("coin"); parts.push({ x: x * T + 10, y: cy2 * T - 6, vy: -220, t: 0.5, coin: true }); }
              else if (v2 === 2) { api.tone(150, 0.05, "square", 0.08); }
            }
          }
        }
      }
      function kill(h) { if (h.dead > 0) return; h.dead = 1.2; api.sfx("lose"); api.buzz(h.i, 200); for (var k = 0; k < 10; k++) parts.push({ x: h.x + 7, y: h.y + 9, vx: (Math.random() - 0.5) * 300, vy: -Math.random() * 300, t: 0.6, color: h.color }); }
      function respawn(h) {
        // Back next to the other hero if alive, else the last checkpoint passed.
        var other = heroes.filter(function (o) { return o !== h && o.dead <= 0 && o.ground; })[0];
        var cp = lvl.checkpoints[h.cp] || lvl.checkpoints[0];
        h.x = other ? other.x - 10 : Math.max(cam + 10, cp.x); h.y = other ? other.y - 30 : cp.y - 18;
        if (!other) { cam = Math.max(0, cp.x - 100); }
        h.vx = h.vy = 0; h.inv = 1.5;
      }

      function update(dt) {
        t += dt; banner = Math.max(0, banner - dt);
        if (won) { var a = api.input(0); if ((a.pressed.a || a.pressed.start) && t > 1) api.quit(); return; }
        heroes.forEach(function (h) { moveHero(h, dt); });
        // checkpoints
        heroes.forEach(function (h) { lvl.checkpoints.forEach(function (c, i) { if (h.x > c.x && i > h.cp) h.cp = i; }); });
        // camera follows the leader but keeps everyone on screen
        var alive = heroes.filter(function (h) { return h.dead <= 0; });
        if (alive.length) {
          var maxX = Math.max.apply(null, alive.map(function (h) { return h.x; })), minX = Math.min.apply(null, alive.map(function (h) { return h.x; }));
          var target = Math.min(maxX - api.W * 0.45, minX - 20);
          if (target > cam) cam += (target - cam) * Math.min(1, dt * 6);
          cam = Math.max(0, Math.min(cam, lvl.cols * T - api.W));
        }
        // enemies
        lvl.enemies.forEach(function (e) {
          if (!e.alive) { e.squash = (e.squash || 0) + dt; return; }
          if (e.x < cam - 40 || e.x > cam + api.W + 60) return;
          e.x += e.vx * dt;
          if (e.fly) { e.y += Math.sin(t * 3 + e.x * 0.01) * 0.8; }
          else {
            var ahead = Math.floor((e.x + (e.vx > 0 ? 16 : 0)) / T), foot = Math.floor((e.y + 21) / T), body = Math.floor((e.y + 10) / T);
            if (solid(tile(ahead, body)) || !tile(ahead, foot)) e.vx = -e.vx;
          }
          heroes.forEach(function (h) {
            if (h.dead > 0 || h.inv > 0) return;
            if (h.x + 14 > e.x && h.x < e.x + 16 && h.y + 18 > e.y && h.y < e.y + 16) {
              if (h.vy > 60 && h.y + 18 - e.y < 12) { e.alive = false; h.vy = -JUMP * 0.7; coinsGot++; api.sfx("hit"); api.buzz(h.i, 40); }
              else kill(h);
            }
          });
        });
        // coins
        lvl.coins.forEach(function (c) { if (c.got) return; heroes.forEach(function (h) { if (h.dead <= 0 && Math.abs(h.x + 7 - c.x) < 14 && Math.abs(h.y + 9 - c.y) < 16) { c.got = true; coinsGot++; api.sfx("coin"); } }); });
        parts.forEach(function (p) { p.t -= dt; p.x += (p.vx || 0) * dt; p.vy += GRAV * dt; p.y += p.vy * dt; }); parts = parts.filter(function (p) { return p.t > 0; });
        // flag
        if (heroes.some(function (h) { return h.dead <= 0 && h.x > lvl.flag.x - 8; })) {
          api.sfx("win");
          if (wi < WORLDS.length - 1) { wi++; load(); } else { won = true; t = 0; }
        }
      }

      function draw(g) {
        var w = WORLDS[wi], W = api.W, H = api.H;
        var sky = g.createLinearGradient(0, 0, 0, H); sky.addColorStop(0, w.sky[0]); sky.addColorStop(1, w.sky[1]); g.fillStyle = sky; g.fillRect(0, 0, W, H);
        if (wi === 2) { g.fillStyle = "#fff"; for (var s = 0; s < 40; s++) g.fillRect((s * 131 - cam * 0.1) % W + (s * 131 - cam * 0.1 < 0 ? W : 0), (s * 37) % 150, 2, 2); g.beginPath(); g.arc(520, 60, 24, 0, 7); g.fillStyle = "#fffbe0"; g.fill(); }
        else { g.fillStyle = "#fff8"; for (var c = 0; c < 6; c++) { var cx = ((c * 230 - cam * 0.2) % (W + 200) + W + 200) % (W + 200) - 100; g.beginPath(); g.ellipse(cx, 50 + (c % 3) * 25, 40, 14, 0, 0, 7); g.fill(); } }
        g.fillStyle = w.hill; for (var hI = 0; hI < 8; hI++) { var hx = ((hI * 200 - cam * 0.4) % (W + 300) + W + 300) % (W + 300) - 150; g.beginPath(); g.ellipse(hx, H - 60, 140, 90 + (hI % 3) * 20, 0, Math.PI, 0); g.fill(); }
        if (wi === 0) { g.fillStyle = "#2c8fd6"; g.fillRect(0, H - 70, W, 70); }
        g.save(); g.translate(-Math.round(cam), 0);
        var c0 = Math.floor(cam / T), c1 = Math.min(lvl.cols, c0 + Math.ceil(W / T) + 2);
        for (var y = 0; y < ROWS; y++) for (var x = c0; x < c1; x++) {
          var v = lvl.map[y][x]; if (!v) continue;
          var px = x * T, py = y * T;
          if (v === 1) { var top = y === 0 || !lvl.map[y - 1][x]; g.fillStyle = w.ground; g.fillRect(px, py, T, T); if (top) { g.fillStyle = w.top; g.fillRect(px, py, T, 6); } else { g.fillStyle = "rgba(0,0,0,.06)"; g.fillRect(px + (y * 7 + x * 3) % 14, py + 6, 3, 3); } }
          else if (v === 2) { g.fillStyle = w.brick; g.fillRect(px, py, T, T); g.strokeStyle = "rgba(0,0,0,.25)"; g.strokeRect(px + 0.5, py + 0.5, T - 1, T - 1); g.beginPath(); g.moveTo(px, py + 10); g.lineTo(px + T, py + 10); g.moveTo(px + 10, py); g.lineTo(px + 10, py + 10); g.stroke(); }
          else if (v === 3) { g.fillStyle = "#f5b400"; g.fillRect(px, py, T, T); g.fillStyle = "#fff"; g.font = "bold 14px system-ui"; g.textAlign = "center"; g.fillText("?", px + 10, py + 15); g.textAlign = "left"; }
          else if (v === 4) { g.fillStyle = "#8a7050"; g.fillRect(px, py, T, T); }
          else if (v === 5) { g.fillStyle = "#ccd"; for (var k = 0; k < 3; k++) { g.beginPath(); g.moveTo(px + k * 7, py + T); g.lineTo(px + k * 7 + 3.5, py + 6); g.lineTo(px + k * 7 + 7, py + T); g.fill(); } }
          else if (v === 6) { g.fillStyle = "#a0703a"; g.fillRect(px, py, T, 6); g.fillStyle = "#7a5228"; g.fillRect(px, py + 6, T, 2); }
          else if (v === 7) { g.fillStyle = "#e5484d"; g.fillRect(px + 2, py + 8, T - 4, 12); g.fillStyle = "#ddd"; g.fillRect(px + 4, py + 4, T - 8, 4); }
        }
        lvl.coins.forEach(function (cn) { if (cn.got || cn.x < cam - 20 || cn.x > cam + W + 20) return; var sw = Math.abs(Math.sin(t * 4 + cn.x)) * 6 + 1; g.fillStyle = "#ffd400"; g.beginPath(); g.ellipse(cn.x, cn.y, sw, 7, 0, 0, 7); g.fill(); });
        lvl.enemies.forEach(function (e) {
          if (e.x < cam - 30 || e.x > cam + W + 30) return;
          if (!e.alive) { if (e.squash < 0.5) { g.fillStyle = "#7a3b8f"; g.fillRect(e.x, e.y + 12, 16, 4); } return; }
          g.fillStyle = e.fly ? "#5a4a9a" : "#a0522d"; g.beginPath(); g.ellipse(e.x + 8, e.y + 10, 9, 8, 0, 0, 7); g.fill();
          if (e.fly) { g.fillStyle = "#c9b8ff"; g.beginPath(); g.ellipse(e.x + 8, e.y + 2 + Math.sin(t * 20) * 2, 10, 3, 0, 0, 7); g.fill(); }
          g.fillStyle = "#fff"; g.fillRect(e.x + 3, e.y + 6, 4, 4); g.fillRect(e.x + 10, e.y + 6, 4, 4); g.fillStyle = "#000"; g.fillRect(e.x + (e.vx < 0 ? 3 : 5), e.y + 7, 2, 2); g.fillRect(e.x + (e.vx < 0 ? 10 : 12), e.y + 7, 2, 2);
          g.fillStyle = "#3a1f0f"; g.fillRect(e.x + 2, e.y + 16, 5, 3); g.fillRect(e.x + 10, e.y + 16, 5, 3);
        });
        // flag + checkpoints
        g.fillStyle = "#ddd"; g.fillRect(lvl.flag.x, lvl.flag.y - 140, 4, 140); g.fillStyle = "#30a46c"; g.beginPath(); g.moveTo(lvl.flag.x + 4, lvl.flag.y - 140); g.lineTo(lvl.flag.x + 34, lvl.flag.y - 128 + Math.sin(t * 5) * 3); g.lineTo(lvl.flag.x + 4, lvl.flag.y - 116); g.fill();
        lvl.checkpoints.slice(1).forEach(function (cp) { g.fillStyle = "#fff6"; g.fillRect(cp.x, cp.y - 22, 2, 40); g.fillStyle = "#f5a524"; g.fillRect(cp.x + 2, cp.y - 22, 10, 7); });
        heroes.forEach(function (h) {
          if (h.dead > 0 || (h.inv > 0 && Math.floor(t * 12) % 2)) return;
          var sq = h.ground ? 0 : Math.min(3, Math.abs(h.vy) / 150);
          g.fillStyle = h.color; g.beginPath(); g.ellipse(h.x + 7, h.y + 10, 8 - sq * 0.5, 9 + sq * 0.5, 0, 0, 7); g.fill();
          g.fillStyle = "#fff"; g.beginPath(); g.arc(h.x + 7 + h.face * 3, h.y + 7, 3.2, 0, 7); g.fill(); g.fillStyle = "#000"; g.beginPath(); g.arc(h.x + 7 + h.face * 4, h.y + 7, 1.5, 0, 7); g.fill();
          var step = h.ground && Math.abs(h.vx) > 20 ? Math.sin(t * 20) * 2 : 0;
          g.fillStyle = "#2a2340"; g.fillRect(h.x + 1 + step, h.y + 17, 5, 3); g.fillRect(h.x + 8 - step, h.y + 17, 5, 3);
        });
        parts.forEach(function (p) { g.fillStyle = p.coin ? "#ffd400" : p.color; g.fillRect(p.x - 2, p.y - 2, 4, 4); });
        g.restore();
        // HUD
        var top = window.Ponas ? 74 : 8;
        g.fillStyle = "rgba(0,0,0,.4)"; g.fillRect(8, top, 190, 26); g.fillStyle = "#fff"; g.font = "bold 14px system-ui"; g.fillText("🪙 " + coinsGot + "   " + (w.name[api.lang] || w.name.en) + " " + (wi + 1) + "/3", 16, top + 18);
        var prog = Math.min(1, cam / (lvl.cols * T - W)); g.fillStyle = "rgba(255,255,255,.3)"; g.fillRect(W - 150, top + 9, 130, 6); g.fillStyle = "#fff"; g.fillRect(W - 150, top + 9, 130 * prog, 6);
        if (banner > 0) { g.globalAlpha = Math.min(1, banner); g.fillStyle = "rgba(0,0,0,.5)"; g.fillRect(0, H / 2 - 30, W, 60); g.fillStyle = "#fff"; g.font = "bold 28px system-ui"; g.textAlign = "center"; g.fillText(api.t("Pasaulis ", "World ") + (wi + 1) + ": " + (w.name[api.lang] || w.name.en), W / 2, H / 2 + 10); g.textAlign = "left"; g.globalAlpha = 1; }
        if (won) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); g.fillStyle = "#fff"; g.textAlign = "center"; g.font = "bold 34px system-ui"; g.fillText(api.t("🎉 Laimėjote!", "🎉 You did it!"), W / 2, H / 2 - 10); g.font = "18px system-ui"; g.fillText("🪙 " + coinsGot + " · " + api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 26); g.textAlign = "left"; }
      }
      return { update: update, draw: draw };
    },
  });
})();
