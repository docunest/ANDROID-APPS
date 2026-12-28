// Mole Wars — turn-based artillery on destructible ground. 2 teams of 2 moles; P2 or a bot.
// Slingshot pad: drag back to aim, let go to fire. Classic pad / keyboard: ◀ ▶ walk, ▲ ▼ aim,
// hold A to charge and release to fire, X switches weapon, Y jumps.
(function () {
  var GRAV = 320, WATER = 336, TURN = 30, R_BOOM = 32;
  var WEAPONS = [
    { id: "rocket", icon: "🚀", name: { lt: "Raketa", en: "Rocket" }, wind: 1, bounce: false, fuse: 0, dmg: 45, r: 32 },
    { id: "grenade", icon: "💣", name: { lt: "Granata", en: "Grenade" }, wind: 0.3, bounce: true, fuse: 3, dmg: 50, r: 36 },
    { id: "cluster", icon: "🎆", name: { lt: "Fejerverkas", en: "Firework" }, wind: 0.6, bounce: false, fuse: 0, dmg: 25, r: 22, split: 4 },
  ];

  PlayConsole.register({
    id: "mole-wars", icon: "💥", color: "#f5a524", min: 1, max: 2,
    title: { lt: "Kurmių karas", en: "Mole Wars" },
    layout: "sling", layouts: ["sling", "classic"], labels: {},
    create: function (api) {
      var W = api.W, H = api.H, ground = new Float32Array(W), t = 0;
      var pl = api.players(), vsBot = !pl[1].joined;
      var teams = [{ color: pl[0].color, name: pl[0].name || "P1", bot: false }, { color: pl[1].color, name: vsBot ? api.t("Robotas", "Bot") : (pl[1].name || "P2"), bot: vsBot }];
      // Terrain
      var seed = Math.random() * 1000;
      for (var x = 0; x < W; x++) ground[x] = 230 - 60 * Math.sin((x + seed) / 90) - 30 * Math.sin((x + seed * 2) / 37) - 15 * Math.sin((x + seed * 3) / 15);
      var moles = [];
      [[0.1, 0], [0.33, 0], [0.62, 1], [0.88, 1]].forEach(function (p, i) { var mx = Math.round(W * p[0]); moles.push({ id: i, team: p[1], x: mx, y: ground[mx] - 8, vx: 0, vy: 0, hp: 100, face: p[1] ? -1 : 1, ang: p[1] ? Math.PI * 0.75 : Math.PI * 0.25 }); });
      var turnTeam = 0, turnIdx = [0, 0], active = null, timer = TURN, wind = 0, weapon = 0, shots = [], booms = [], parts = [], phase = "aim", wait = 0, charge = 0, over = null, botPlan = null, msg = "";
      function teamMoles(tm) { return moles.filter(function (m) { return m.team === tm && m.hp > 0; }); }
      function nextTurn() {
        var a = teamMoles(0).length, b = teamMoles(1).length;
        if (!a || !b) { over = { winner: a ? 0 : b ? 1 : -1, t: 0 }; api.sfx(a && !teams[0].bot ? "win" : "lose"); return; }
        turnTeam = 1 - turnTeam;
        var list = teamMoles(turnTeam); turnIdx[turnTeam] = (turnIdx[turnTeam] + 1) % list.length; active = list[turnIdx[turnTeam]];
        timer = TURN; wind = Math.round((Math.random() * 2 - 1) * 60); phase = "aim"; charge = 0; botPlan = null;
        api.buzz(turnTeam, 80);
        msg = teams[turnTeam].bot ? api.t("Robotas taikosi…", "Bot is aiming…") : teams[turnTeam].name + api.t(" — tavo ėjimas", " — your turn");
      }
      active = teamMoles(0)[0]; wind = Math.round((Math.random() * 2 - 1) * 40); msg = teams[0].name + api.t(" pradeda", " starts");

      function fire(ang, pow) {
        var w = WEAPONS[weapon], v = 140 + pow * 460;
        active.ang = ang; active.face = Math.cos(ang) >= 0 ? 1 : -1;
        shots.push({ x: active.x + Math.cos(ang) * 12, y: active.y - 6 - Math.sin(ang) * 12, vx: Math.cos(ang) * v, vy: -Math.sin(ang) * v, w: w, fuse: w.fuse, t: 0 });
        phase = "flying"; api.tone(220, 0.25, "sawtooth", 0.15, 0, 600); api.buzz(turnTeam, 50);
      }
      function explode(x, y, w) {
        var r = w.r;
        for (var cx = Math.max(0, Math.floor(x - r)); cx < Math.min(W, Math.ceil(x + r)); cx++) {
          var dy = Math.sqrt(r * r - (cx - x) * (cx - x));
          if (ground[cx] < y + dy) ground[cx] = Math.max(ground[cx], y + dy);
        }
        moles.forEach(function (m) {
          if (m.hp <= 0) return;
          var d = Math.hypot(m.x - x, m.y - y);
          if (d < r * 1.5) { var dmg = Math.round(w.dmg * (1 - d / (r * 1.5))); m.hp = Math.max(0, m.hp - dmg); m.vx += (m.x - x) / (d + 1) * 160; m.vy -= 140; m.hurt = { n: dmg, t: 1.2 }; api.buzz(m.team, 150); }
        });
        booms.push({ x: x, y: y, r: r, t: 0 });
        for (var k = 0; k < 18; k++) parts.push({ x: x, y: y, vx: (Math.random() - 0.5) * 380, vy: -Math.random() * 300, t: 0.8, c: k % 2 ? "#8a5a35" : "#ffb02e" });
        api.sfx("boom");
      }
      function stepShot(s, dt) {
        s.t += dt; s.vx += wind * s.w.wind * dt; s.vy += GRAV * dt;
        var nx = s.x + s.vx * dt, ny = s.y + s.vy * dt;
        if (nx < -50 || nx > W + 50 || ny > H + 30) { s.dead = true; return; }
        var gx = Math.round(nx);
        var hitMole = moles.some(function (m) { return m.hp > 0 && m !== active && Math.hypot(m.x - nx, m.y - 6 - ny) < 10; }) || (s.t > 0.3 && moles.some(function (m) { return m.hp > 0 && Math.hypot(m.x - nx, m.y - 6 - ny) < 9; }));
        if ((gx >= 0 && gx < W && ny >= ground[gx]) || hitMole) {
          if (s.w.bounce && !hitMole) { s.vy = -s.vy * 0.45; s.vx *= 0.6; ny = ground[gx] - 1; if (Math.abs(s.vy) > 40) api.tone(300, 0.04, "square", 0.06); }
          else { explode(nx, ny, s.w); s.dead = true; if (s.w.split) for (var k = 0; k < s.w.split; k++) shots.push({ x: nx, y: ny - 6, vx: (k - 1.5) * 80, vy: -260 - Math.random() * 60, w: WEAPONS[0], fuse: 0, t: 0.3, small: true }); return; }
        }
        s.x = nx; s.y = ny;
        if (s.fuse > 0) { s.fuse -= dt; if (s.fuse <= 0) { explode(s.x, s.y, s.w); s.dead = true; } }
      }
      function moleFall(m, dt) {
        var gx = Math.max(0, Math.min(W - 1, Math.round(m.x)));
        if (m.y < ground[gx] - 8 || m.vy < 0) { m.vy += GRAV * dt; m.y += m.vy * dt; m.x += m.vx * dt; m.x = Math.max(4, Math.min(W - 4, m.x)); }
        gx = Math.max(0, Math.min(W - 1, Math.round(m.x)));
        if (m.y >= ground[gx] - 8 && m.vy >= 0) { m.y = ground[gx] - 8; m.vy = 0; m.vx *= 0.5; if (Math.abs(m.vx) < 5) m.vx = 0; }
        if (m.y > WATER) { if (m.hp > 0) { m.hp = 0; api.tone(200, 0.4, "sine", 0.2, 0, 80); } }
      }
      function walk(m, dir, dt) {
        var nx = m.x + dir * 40 * dt, gx = Math.max(0, Math.min(W - 1, Math.round(nx)));
        if (ground[gx] - 8 > m.y - 10) { m.x = Math.max(4, Math.min(W - 4, nx)); m.face = dir; if (Math.cos(m.ang) * dir < 0) m.ang = Math.PI - m.ang; }
      }
      // Bot: try angles and powers, pick the shot that lands closest to an enemy.
      function planBot() {
        var targets = teamMoles(1 - turnTeam), best = null;
        for (var a = 0.15; a < Math.PI - 0.15; a += 0.06) for (var p = 0.25; p <= 1; p += 0.05) {
          var w = WEAPONS[0], v = 140 + p * 460, x = active.x, y = active.y - 6, vx = Math.cos(a) * v, vy = -Math.sin(a) * v, hitX = null, hitY = null;
          for (var k = 0; k < 400; k++) { vx += wind * w.wind * 0.016; vy += GRAV * 0.016; x += vx * 0.016; y += vy * 0.016; if (x < 0 || x >= W || y > H) break; if (y >= ground[Math.round(x)]) { hitX = x; hitY = y; break; } }
          if (hitX == null) continue;
          if (Math.hypot(hitX - active.x, hitY - active.y) < 45) continue; // don't hit yourself
          targets.forEach(function (m) { var d = Math.hypot(m.x - hitX, m.y - hitY); if (!best || d < best.d) best = { d: d, a: a, p: p }; });
        }
        best = best || { a: active.face > 0 ? 0.8 : Math.PI - 0.8, p: 0.6 };
        // miss a bit on purpose so kids can win
        best.a += (Math.random() - 0.5) * 0.12; best.p = Math.min(1, Math.max(0.2, best.p + (Math.random() - 0.5) * 0.08));
        return { a: best.a, p: best.p, at: 1.6 };
      }

      function update(dt) {
        t += dt;
        booms.forEach(function (b) { b.t += dt; }); booms = booms.filter(function (b) { return b.t < 0.5; });
        parts.forEach(function (p) { p.t -= dt; p.vy += GRAV * dt; p.x += p.vx * dt; p.y += p.vy * dt; }); parts = parts.filter(function (p) { return p.t > 0; });
        moles.forEach(function (m) { moleFall(m, dt); if (m.hurt) { m.hurt.t -= dt; if (m.hurt.t <= 0) m.hurt = null; } });
        if (over) { over.t += dt; for (var n = 0; n < 2; n++) { var ii = api.input(n); if (over.t > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        if (phase === "aim") {
          if (!window.Ponas) { timer -= dt; if (timer <= 0) { nextTurn(); return; } } // kid tablet: no turn clock
          if (active.hp <= 0) { nextTurn(); return; }
          var team = teams[turnTeam];
          if (team.bot) {
            if (!botPlan) botPlan = planBot();
            botPlan.at -= dt; active.ang += (botPlan.a - active.ang) * Math.min(1, dt * 3); active.face = Math.cos(active.ang) >= 0 ? 1 : -1;
            if (botPlan.at <= 0) fire(botPlan.a, botPlan.p);
            return;
          }
          var inp = api.input(turnTeam);
          var dir = (inp.b.right ? 1 : 0) - (inp.b.left ? 1 : 0); if (!dir && Math.abs(inp.x) > 0.4 && !inp.aim) dir = inp.x > 0 ? 1 : -1;
          if (dir) walk(active, dir, dt);
          if (inp.pressed.y) { active.vy = -170; active.vx = active.face * 70; active.y -= 2; }
          if (inp.pressed.x) { weapon = (weapon + 1) % WEAPONS.length; api.sfx("select"); }
          // live aim from the slingshot
          if (inp.aim) { active.ang = inp.aim.a; active.face = Math.cos(inp.aim.a) >= 0 ? 1 : -1; }
          // keyboard / classic: up/down aim, hold A to charge
          if (inp.b.up) active.ang += active.face * 1.2 * dt; if (inp.b.down) active.ang -= active.face * 1.2 * dt;
          active.ang = Math.max(0.05, Math.min(Math.PI - 0.05, active.ang));
          var slingFire = inp.events.filter(function (e) { return e.k === "fire" && e.a != null; })[0];
          if (slingFire && slingFire.p < 1.01 && inp.layout === "sling") { fire(slingFire.a, slingFire.p); return; }
          if (inp.b.a) { charge = Math.min(1, charge + dt * 0.8); }
          else if (charge > 0) { fire(active.ang, charge); charge = 0; }
        } else if (phase === "flying") {
          shots.forEach(function (s) { stepShot(s, dt); }); shots = shots.filter(function (s) { return !s.dead; });
          if (!shots.length) { phase = "settle"; wait = 1.2; }
        } else if (phase === "settle") {
          wait -= dt; if (wait <= 0) nextTurn();
        }
      }

      function draw(g) {
        var sky = g.createLinearGradient(0, 0, 0, H); sky.addColorStop(0, "#6fb6ff"); sky.addColorStop(1, "#ffe1b8"); g.fillStyle = sky; g.fillRect(0, 0, W, H);
        g.fillStyle = "#c9d9f0"; g.beginPath(); for (var hx = 0; hx <= W; hx += 20) g.lineTo(hx, 170 - Math.sin(hx / 60) * 30 - Math.sin(hx / 23) * 8); g.lineTo(W, H); g.lineTo(0, H); g.fill();
        // ground
        g.fillStyle = "#7a4e2d"; g.beginPath(); g.moveTo(0, H); for (var x = 0; x < W; x += 2) g.lineTo(x, ground[x]); g.lineTo(W, H); g.fill();
        g.strokeStyle = "#5fbf4a"; g.lineWidth = 4; g.beginPath(); for (x = 0; x < W; x += 2) { if (x === 0) g.moveTo(x, ground[x]); else g.lineTo(x, ground[x]); } g.stroke();
        // water
        g.fillStyle = "#2c7fd6cc"; g.beginPath(); g.moveTo(0, H); for (x = 0; x <= W; x += 10) g.lineTo(x, WATER + Math.sin(t * 2 + x / 30) * 3); g.lineTo(W, H); g.fill();
        // moles
        moles.forEach(function (m) {
          if (m.hp <= 0) { if (m.y < WATER) { g.fillStyle = "#888"; g.fillRect(m.x - 5, m.y - 10, 10, 12); g.fillStyle = "#fff"; g.font = "9px system-ui"; g.fillText("RIP", m.x - 8, m.y - 2); } return; }
          var col = teams[m.team].color;
          g.fillStyle = "#8a5a35"; g.beginPath(); g.ellipse(m.x, m.y - 2, 9, 10, 0, 0, 7); g.fill();
          g.fillStyle = "#f2c9a0"; g.beginPath(); g.ellipse(m.x + m.face * 5, m.y - 3, 4, 3, 0, 0, 7); g.fill();
          g.fillStyle = "#000"; g.fillRect(m.x + m.face * 3 - 1, m.y - 8, 2, 2);
          g.fillStyle = col; g.fillRect(m.x - 8, m.y - 14, 16, 4); g.fillRect(m.x - 5, m.y - 18, 10, 5);
          g.fillStyle = "#0007"; g.fillRect(m.x - 12, m.y - 26, 24, 4); g.fillStyle = m.hp > 50 ? "#30a46c" : m.hp > 25 ? "#f5a524" : "#e5484d"; g.fillRect(m.x - 12, m.y - 26, 24 * m.hp / 100, 4);
          if (m.hurt) { g.fillStyle = "#fff"; g.font = "bold 12px system-ui"; g.fillText("-" + m.hurt.n, m.x - 8, m.y - 30 - (1.2 - m.hurt.t) * 20); }
        });
        if (active && phase === "aim" && !over) {
          g.strokeStyle = teams[turnTeam].color; g.lineWidth = 2; g.beginPath(); g.arc(active.x, active.y - 28, 5, 0, 7); g.stroke();
          var inp = api.input(turnTeam), pw = inp.aim ? inp.aim.p : charge, ang = active.ang;
          g.setLineDash([4, 4]); g.strokeStyle = "#fff"; g.beginPath(); g.moveTo(active.x, active.y - 6); g.lineTo(active.x + Math.cos(ang) * (24 + pw * 40), active.y - 6 - Math.sin(ang) * (24 + pw * 40)); g.stroke(); g.setLineDash([]);
          if (pw > 0) { g.fillStyle = "#ff5a2b"; g.fillRect(active.x - 15, active.y + 6, 30 * pw, 4); }
        }
        shots.forEach(function (s) { g.fillStyle = s.w.id === "grenade" ? "#2b4a2b" : "#333"; g.beginPath(); g.arc(s.x, s.y, s.small ? 2.5 : 4, 0, 7); g.fill(); if (s.w.id === "rocket") { g.fillStyle = "#ffb02e"; g.fillRect(s.x - s.vx * 0.02 - 2, s.y - s.vy * 0.02 - 2, 4, 4); } if (s.fuse > 0) { g.fillStyle = "#fff"; g.font = "10px system-ui"; g.fillText(Math.ceil(s.fuse), s.x + 5, s.y - 5); } });
        booms.forEach(function (b) { g.fillStyle = "rgba(255," + Math.round(200 - b.t * 300) + ",40," + (1 - b.t * 2) + ")"; g.beginPath(); g.arc(b.x, b.y, b.r * (0.6 + b.t * 1.4), 0, 7); g.fill(); });
        parts.forEach(function (p) { g.fillStyle = p.c; g.fillRect(p.x, p.y, 3, 3); });
        // HUD
        var top = window.Ponas ? 74 : 8;
        g.fillStyle = "rgba(0,0,0,.45)"; g.fillRect(W / 2 - 160, top, 320, 30);
        g.fillStyle = teams[turnTeam].color; g.font = "bold 14px system-ui"; g.textAlign = "center";
        g.fillText(msg + (window.Ponas ? "" : "  ⏱ " + Math.max(0, Math.ceil(timer))), W / 2, top + 20);
        g.fillStyle = "#fff"; g.font = "13px system-ui";
        g.fillText(WEAPONS[weapon].icon + " " + (WEAPONS[weapon].name[api.lang] || WEAPONS[weapon].name.en) + "   " + api.t("Vėjas ", "Wind ") + (wind < 0 ? "◀".repeat(Math.ceil(-wind / 20)) : "▶".repeat(Math.ceil(wind / 20)) || "·"), W / 2, top + 48);
        g.textAlign = "left";
        [0, 1].forEach(function (tm) { var hp = moles.filter(function (m) { return m.team === tm; }).reduce(function (s2, m) { return s2 + m.hp; }, 0); g.fillStyle = teams[tm].color; g.fillRect(tm ? W - 110 : 10, top + 8, 100 * hp / 200, 8); g.fillStyle = "#fff"; g.font = "11px system-ui"; g.fillText(teams[tm].name.slice(0, 12), tm ? W - 110 : 10, top + 30); });
        if (over) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); g.fillStyle = "#fff"; g.font = "bold 32px system-ui"; g.textAlign = "center"; g.fillText(over.winner >= 0 ? "🏆 " + teams[over.winner].name : api.t("Lygiosios", "Draw"), W / 2, H / 2); g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34); g.textAlign = "left"; }
      }
      return { update: update, draw: draw };
    },
  });
  void R_BOOM;
})();
