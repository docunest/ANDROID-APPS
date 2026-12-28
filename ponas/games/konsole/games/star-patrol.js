// Kosmoso patrulis (Star Patrol) — side-scrolling space shooter for 1–2 players together.
// Stick / D-pad flies, A fires (held = rapid fire), B drops a bomb that clears the screen.
// A boss arrives every 70 s. The kid tablet fires by itself and has endless lives.
(function () {
  PlayConsole.register({
    id: "star-patrol", icon: "🚀", color: "#5b6cff", min: 1, max: 2,
    title: { lt: "Kosmoso patrulis", en: "Star Patrol" },
    layout: "stick", layouts: ["stick", "classic"], labels: { a: "Fire", b: "Bomb" },
    create: function (api) {
      var W = api.W, H = api.H, top = window.Ponas ? 74 : 0, kid = !!window.Ponas, t = 0;
      var pl = api.players();
      var ships = [0, 1].filter(function (i) { return i === 0 || pl[i].joined; }).map(function (i) {
        return { i: i, color: pl[i].color, name: pl[i].name || "P" + (i + 1), x: 80, y: top + (H - top) * (0.4 + i * 0.25), lives: 3, bombs: 2, power: 1, shield: 0, cool: 0, dead: 0, inv: 2, score: 0 };
      });
      var queue = [], bullets = [], foes = [], shots = [], items = [], fx = [], stars = [], spawn = 1, wave = 0, boss = null, bossAt = 70, over = null, flash = 0;
      for (var s = 0; s < 70; s++) stars.push({ x: Math.random() * W, y: Math.random() * H, z: 0.3 + Math.random() * 1.4 });
      function boom(x, y, n, c) { for (var k = 0; k < n; k++) { var a = Math.random() * 7, v = 40 + Math.random() * 160; fx.push({ x: x, y: y, vx: Math.cos(a) * v, vy: Math.sin(a) * v, t: 0.5 + Math.random() * 0.4, c: c || "#ffb347" }); } }
      function addFoe(kind, y) {
        var f = { kind: kind, x: W + 20, y: y, t: 0, cool: 1 + Math.random() * 2, y0: y };
        if (kind === "drone") { f.hp = 1; f.r = 11; f.pts = 10; }
        if (kind === "diver") { f.hp = 2; f.r = 12; f.pts = 20; }
        if (kind === "pod") { f.hp = 4; f.r = 15; f.pts = 40; }
        if (kind === "rock") { f.hp = 6; f.r = 20; f.pts = 30; f.spin = Math.random() * 2 - 1; }
        foes.push(f);
      }
      function nearestShip(x, y) { var best = null, bd = 1e9; ships.forEach(function (s) { if (s.dead) return; var d = Math.hypot(s.x - x, s.y - y); if (d < bd) { bd = d; best = s; } }); return best; }
      function hurt(s) {
        if (s.inv > 0 || s.dead) return;
        if (s.shield > 0) { s.shield = 0; s.inv = 1; api.sfx("hit"); return; }
        s.dead = 1.6; boom(s.x, s.y, 30, s.color); api.sfx("boom"); api.buzz(s.i, 300);
        if (!kid) s.lives--; s.power = Math.max(1, s.power - 1);
        if (ships.every(function (o) { return o.lives <= 0; })) over = { t: 0 };
      }
      function bomb(s) {
        if (s.bombs <= 0 || s.dead) return; s.bombs--; flash = 0.4; api.sfx("boom"); shots = [];
        foes.forEach(function (f) { f.hp -= 5; }); if (boss) boss.hp -= 8;
      }
      function update(dt) {
        t += dt; flash = Math.max(0, flash - dt);
        stars.forEach(function (st) { st.x -= st.z * 60 * dt; if (st.x < 0) { st.x = W; st.y = Math.random() * H; } });
        fx.forEach(function (p) { p.x += p.vx * dt; p.y += p.vy * dt; p.t -= dt; }); fx = fx.filter(function (p) { return p.t > 0; });
        if (over) { over.t += dt; for (var n = 0; n < 2; n++) { var ii = api.input(n); if (over.t > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        ships.forEach(function (s) {
          if (s.dead) { s.dead -= dt; if (s.dead <= 0) { if (s.lives > 0) { s.dead = 0; s.inv = 2; s.x = 80; s.bombs = Math.max(s.bombs, 1); } else s.dead = 999; } return; }
          s.inv -= dt; s.cool -= dt;
          var inp = api.input(s.i);
          var x = inp.x || ((inp.b.right ? 1 : 0) - (inp.b.left ? 1 : 0)), y = inp.y || ((inp.b.down ? 1 : 0) - (inp.b.up ? 1 : 0));
          s.x = Math.max(16, Math.min(W - 40, s.x + x * 230 * dt)); s.y = Math.max(top + 14, Math.min(H - 14, s.y + y * 230 * dt));
          if ((inp.b.a || kid) && s.cool <= 0) {
            s.cool = 0.14; api.tone(880, 0.04, "square", 0.04);
            bullets.push({ x: s.x + 16, y: s.y, vx: 520, vy: 0, by: s });
            if (s.power >= 2) { bullets.push({ x: s.x + 10, y: s.y - 8, vx: 500, vy: -70, by: s }); bullets.push({ x: s.x + 10, y: s.y + 8, vx: 500, vy: 70, by: s }); }
            if (s.power >= 3) { bullets.push({ x: s.x, y: s.y - 12, vx: 480, vy: -160, by: s }); bullets.push({ x: s.x, y: s.y + 12, vx: 480, vy: 160, by: s }); }
          }
          if (inp.pressed.b) bomb(s);
        });
        // waves
        queue = queue.filter(function (q) { if (q.at <= t) { addFoe(q.k, q.y); return false; } return true; });
        if (!boss) {
          spawn -= dt;
          if (spawn <= 0) {
            wave++; var kinds = ["drone", "drone", "diver", "pod", "rock"], k = kinds[Math.floor(Math.random() * Math.min(kinds.length, 2 + wave / 4))];
            var y0 = top + 30 + Math.random() * (H - top - 60);
            if (k === "drone") for (var d = 0; d < 5; d++) queue.push({ k: "drone", y: y0, at: t + d * 0.16 }); else addFoe(k, y0);
            spawn = Math.max(0.6, 2.2 - wave * 0.04) * (kid ? 1.4 : 1);
          }
          if (t > bossAt) { boss = { x: W + 60, y: H / 2 + top / 2, hp: 60 + wave * 2, max: 60 + wave * 2, t: 0, cool: 1 }; api.sfx("lose"); }
        } else {
          boss.t += dt; boss.x = Math.max(W - 110, boss.x - 60 * dt); boss.y = top + (H - top) / 2 + Math.sin(boss.t * 0.9) * (H - top) * 0.32;
          boss.cool -= dt;
          if (boss.cool <= 0) { boss.cool = kid ? 1.6 : 1.0; for (var a = -2; a <= 2; a++) shots.push({ x: boss.x - 40, y: boss.y, vx: -170 * Math.cos(a * 0.22), vy: 170 * Math.sin(a * 0.22) }); api.tone(220, 0.1, "sawtooth", 0.06); }
          if (boss.hp <= 0) { boom(boss.x, boss.y, 80, "#ff5a5a"); api.sfx("win"); ships.forEach(function (s) { s.score += 500; }); boss = null; bossAt = t + 70; items.push({ x: W - 120, y: H / 2, k: "P" }, { x: W - 100, y: H / 2 + 30, k: "B" }); }
        }
        foes.forEach(function (f) {
          f.t += dt;
          if (f.kind === "drone") { f.x -= 150 * dt; f.y = f.y0 + Math.sin(f.t * 4) * 40; }
          if (f.kind === "diver") { f.x -= 130 * dt; var s = nearestShip(f.x, f.y); if (s) f.y += Math.sign(s.y - f.y) * 70 * dt; }
          if (f.kind === "pod") { f.x -= f.x > W - 150 ? 90 * dt : 30 * dt; f.cool -= dt; if (f.cool <= 0) { f.cool = kid ? 2.6 : 1.7; var sh = nearestShip(f.x, f.y); if (sh) { var dx = sh.x - f.x, dy = sh.y - f.y, dd = Math.hypot(dx, dy) || 1; shots.push({ x: f.x, y: f.y, vx: dx / dd * 160, vy: dy / dd * 160 }); } } }
          if (f.kind === "rock") { f.x -= 70 * dt; }
        });
        bullets.forEach(function (b) { b.x += b.vx * dt; b.y += b.vy * dt; });
        shots.forEach(function (b) { b.x += b.vx * dt; b.y += b.vy * dt; });
        items.forEach(function (it) { it.x -= 50 * dt; });
        // hits
        bullets.forEach(function (b) {
          foes.forEach(function (f) { if (!b.gone && f.hp > 0 && Math.hypot(f.x - b.x, f.y - b.y) < f.r + 3) { b.gone = true; f.hp--; f.hitBy = b.by; boom(b.x, b.y, 3, "#fff"); } });
          if (boss && !b.gone && Math.abs(b.x - boss.x) < 46 && Math.abs(b.y - boss.y) < 34) { b.gone = true; boss.hp--; b.by.score += 2; boom(b.x, b.y, 2, "#fff"); }
        });
        foes.forEach(function (f) {
          if (f.hp <= 0 && !f.gone) { f.gone = true; boom(f.x, f.y, 14); api.noise(0.15, 0.15); if (f.hitBy) f.hitBy.score += f.pts; if (Math.random() < 0.1) items.push({ x: f.x, y: f.y, k: ["P", "S", "B"][Math.floor(Math.random() * 3)] }); }
        });
        ships.forEach(function (s) {
          if (s.dead) return;
          foes.forEach(function (f) { if (!f.gone && Math.hypot(f.x - s.x, f.y - s.y) < f.r + 9) { f.hp -= 3; hurt(s); } });
          shots.forEach(function (b) { if (!b.gone && Math.hypot(b.x - s.x, b.y - s.y) < 9) { b.gone = true; hurt(s); } });
          if (boss && Math.abs(boss.x - s.x) < 50 && Math.abs(boss.y - s.y) < 36) hurt(s);
          items.forEach(function (it) { if (!it.gone && Math.hypot(it.x - s.x, it.y - s.y) < 18) { it.gone = true; api.sfx("coin"); if (it.k === "P") s.power = Math.min(3, s.power + 1); if (it.k === "S") s.shield = 1; if (it.k === "B") s.bombs = Math.min(5, s.bombs + 1); } });
        });
        bullets = bullets.filter(function (b) { return !b.gone && b.x < W + 10 && b.y > -10 && b.y < H + 10; });
        shots = shots.filter(function (b) { return !b.gone && b.x > -10 && b.x < W + 10 && b.y > -10 && b.y < H + 10; });
        foes = foes.filter(function (f) { return !f.gone && f.x > -40; });
        items = items.filter(function (it) { return !it.gone && it.x > -20; });
      }
      function drawShip(g, s) {
        if (s.dead || (s.inv > 0 && Math.floor(t * 12) % 2)) return;
        g.save(); g.translate(s.x, s.y);
        g.fillStyle = "#ff9a3c"; g.beginPath(); g.moveTo(-14, -4); g.lineTo(-22 - Math.random() * 8, 0); g.lineTo(-14, 4); g.fill();
        g.fillStyle = s.color; g.beginPath(); g.moveTo(18, 0); g.lineTo(-12, -11); g.lineTo(-8, 0); g.lineTo(-12, 11); g.closePath(); g.fill();
        g.fillStyle = "#cfe8ff"; g.beginPath(); g.ellipse(3, 0, 6, 3.5, 0, 0, 7); g.fill();
        if (s.shield > 0) { g.strokeStyle = "#7fd4ff"; g.lineWidth = 2; g.beginPath(); g.arc(0, 0, 20, 0, 7); g.stroke(); }
        g.restore();
      }
      function draw(g) {
        g.fillStyle = "#05061a"; g.fillRect(0, 0, W, H);
        g.fillStyle = "#3b2a6e"; g.beginPath(); g.arc(W * 0.78 - (t * 4) % (W * 1.6), H * 0.75, 80, 0, 7); g.fill();
        stars.forEach(function (st) { g.fillStyle = "rgba(255,255,255," + st.z / 1.7 + ")"; g.fillRect(st.x, st.y, st.z * 1.6, st.z * 1.2); });
        items.forEach(function (it) { g.fillStyle = { P: "#ff5a5a", S: "#33b5ff", B: "#ffd400" }[it.k]; g.beginPath(); g.arc(it.x, it.y, 9, 0, 7); g.fill(); g.fillStyle = "#000"; g.font = "bold 11px system-ui"; g.textAlign = "center"; g.fillText(it.k, it.x, it.y + 4); });
        foes.forEach(function (f) {
          g.save(); g.translate(f.x, f.y);
          if (f.kind === "drone") { g.fillStyle = "#ff5f87"; g.beginPath(); g.moveTo(-11, 0); g.lineTo(6, -9); g.lineTo(11, 0); g.lineTo(6, 9); g.fill(); }
          if (f.kind === "diver") { g.fillStyle = "#ffb000"; g.beginPath(); g.moveTo(-13, 0); g.lineTo(10, -11); g.lineTo(4, 0); g.lineTo(10, 11); g.fill(); }
          if (f.kind === "pod") { g.fillStyle = "#8be04e"; g.beginPath(); g.arc(0, 0, 14, 0, 7); g.fill(); g.fillStyle = "#1b3d0a"; g.beginPath(); g.arc(-4, 0, 5, 0, 7); g.fill(); }
          if (f.kind === "rock") { g.rotate(f.t * f.spin); g.fillStyle = "#8a7f74"; g.beginPath(); for (var k = 0; k < 8; k++) { var rr = f.r * (0.8 + 0.2 * Math.sin(k * 3)); g.lineTo(Math.cos(k * 0.785) * rr, Math.sin(k * 0.785) * rr); } g.fill(); }
          g.restore();
        });
        if (boss) {
          g.save(); g.translate(boss.x, boss.y);
          g.fillStyle = "#c0392b"; g.beginPath(); g.moveTo(-50, 0); g.lineTo(-10, -34); g.lineTo(48, -26); g.lineTo(48, 26); g.lineTo(-10, 34); g.closePath(); g.fill();
          g.fillStyle = "#ffd400"; g.beginPath(); g.arc(-12, 0, 10 + Math.sin(t * 8) * 2, 0, 7); g.fill();
          g.restore();
          g.fillStyle = "#300"; g.fillRect(W / 2 - 100, top + 8, 200, 8); g.fillStyle = "#ff4d4d"; g.fillRect(W / 2 - 100, top + 8, 200 * Math.max(0, boss.hp) / boss.max, 8);
        }
        g.fillStyle = "#9ff"; bullets.forEach(function (b) { g.fillRect(b.x - 5, b.y - 1.5, 10, 3); });
        g.fillStyle = "#ff6b6b"; shots.forEach(function (b) { g.beginPath(); g.arc(b.x, b.y, 4, 0, 7); g.fill(); });
        ships.forEach(function (s) { drawShip(g, s); });
        fx.forEach(function (p) { g.globalAlpha = Math.min(1, p.t * 2); g.fillStyle = p.c; g.fillRect(p.x, p.y, 3, 3); }); g.globalAlpha = 1;
        if (flash) { g.fillStyle = "rgba(255,255,255," + flash + ")"; g.fillRect(0, 0, W, H); }
        g.font = "bold 13px system-ui";
        ships.forEach(function (s, k) { g.textAlign = k ? "right" : "left"; g.fillStyle = s.color; g.fillText(s.name.slice(0, 10) + "  " + s.score + "  " + (kid ? "" : "♥".repeat(Math.max(0, s.lives)) + "  ") + "💣".repeat(s.bombs), k ? W - 10 : 10, H - 8); });
        if (over) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); g.textAlign = "center"; g.fillStyle = "#fff"; g.font = "bold 30px system-ui"; g.fillText(api.t("Žaidimo pabaiga", "Game over") + " · " + ships.reduce(function (a, s) { return a + s.score; }, 0), W / 2, H / 2); g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34); }
        g.textAlign = "left";
      }
      return { update: update, draw: draw };
    },
  });
})();
