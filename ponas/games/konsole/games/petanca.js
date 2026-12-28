// Petanca — boules on a village square. Drag back on the slingshot pad to aim and let go to throw
// (classic pad: ◀ ▶ aim, hold A and let go at the right power). The team farther from the little
// jack throws next. Closest team scores a point for every ball nearer than the other team's best.
(function () {
  var R = 9, RJ = 5, DECEL = 200, BALLS = 3, TARGET = 5;
  PlayConsole.register({
    id: "petanca", icon: "🎯", color: "#c9873b", min: 1, max: 2,
    title: { lt: "Petanka", en: "Petanca" },
    layout: "sling", layouts: ["sling", "classic"], labels: { a: "Throw" },
    create: function (api) {
      var W = api.W, H = api.H, top = window.Ponas ? 78 : 30, t = 0;
      var court = { x: 150, y: top, w: 340, h: H - top - 14 };
      var start = { x: W / 2, y: court.y + court.h - 26 };
      var pl = api.players(), vsBot = !pl[1].joined;
      var teams = [{ name: pl[0].name || "P1", color: pl[0].color, score: 0, bot: false }, { name: vsBot ? api.t("Robotas", "Bot") : (pl[1].name || "P2"), color: pl[1].color, score: 0, bot: vsBot }];
      var balls, jack, left, turn, phase, wait, aimA = Math.PI / 2, charge = 0, charging = false, endMsg = null, over = null, firstTeam = 0, botT = 0, trail = [];
      function newEnd() {
        jack = { x: court.x + 80 + Math.random() * (court.w - 160), y: court.y + 30 + Math.random() * 90, vx: 0, vy: 0, r: RJ, m: 0.35, jack: true };
        balls = []; left = [BALLS, BALLS]; turn = firstTeam; phase = "aim"; endMsg = null; aimA = Math.PI / 2; charge = 0; charging = false; botT = 0;
      }
      newEnd();
      function moving() { return [jack].concat(balls).some(function (b) { return Math.abs(b.vx) + Math.abs(b.vy) > 1; }); }
      function dist(b) { return Math.hypot(b.x - jack.x, b.y - jack.y); }
      function best(tm) { var d = Infinity; balls.forEach(function (b) { if (b.team === tm && !b.out) d = Math.min(d, dist(b)); }); return d; }
      function throwBall(a, p) {
        var v = 60 + Math.max(0, Math.min(1, p)) * 300;
        balls.push({ x: start.x, y: start.y, vx: Math.cos(a) * v, vy: -Math.sin(a) * v, r: R, m: 1, team: turn });
        left[turn]--; phase = "roll"; api.sfx("jump"); trail = [];
      }
      function nextTurn() {
        if (!left[0] && !left[1]) return scoreEnd();
        if (!left[0]) turn = 1; else if (!left[1]) turn = 0;
        else { var d0 = best(0), d1 = best(1); turn = d0 === Infinity ? 0 : d1 === Infinity ? 1 : d0 < d1 ? 1 : 0; }
        phase = "aim"; charge = 0; charging = false; botT = 0; aimA = Math.PI / 2;
        if (!teams[turn].bot) api.buzz(turn, 40);
      }
      function scoreEnd() {
        var d0 = best(0), d1 = best(1), win = d0 < d1 ? 0 : 1, other = best(1 - win), pts = 0;
        balls.forEach(function (b) { if (b.team === win && !b.out && dist(b) < other) pts++; });
        if (best(win) === Infinity) pts = 0;
        teams[win].score += pts; firstTeam = win;
        endMsg = { team: win, pts: pts, t: 0 }; phase = "end"; api.sfx(pts ? "win" : "select");
        if (teams[win].score >= TARGET) over = { team: win, t: 0 };
      }
      function physics(dt) {
        var all = [jack].concat(balls);
        all.forEach(function (b) {
          var sp = Math.hypot(b.vx, b.vy); if (sp < 1) { b.vx = b.vy = 0; return; }
          var ns = Math.max(0, sp - DECEL * dt * (b.jack ? 1.2 : 1)); b.vx *= ns / sp; b.vy *= ns / sp;
          b.x += b.vx * dt; b.y += b.vy * dt;
          // Out of the court: the ball is dead (and the jack bounces back in).
          if (b.x < court.x + b.r || b.x > court.x + court.w - b.r || b.y < court.y + b.r || b.y > court.y + court.h - b.r) {
            if (b.jack) { b.x = Math.max(court.x + b.r, Math.min(court.x + court.w - b.r, b.x)); b.y = Math.max(court.y + b.r, Math.min(court.y + court.h - b.r, b.y)); b.vx *= -0.4; b.vy *= -0.4; }
            else if (!b.out) { b.out = true; b.vx = b.vy = 0; api.sfx("hit"); }
          }
        });
        for (var i = 0; i < all.length; i++) for (var j = i + 1; j < all.length; j++) {
          var a = all[i], c = all[j]; if (a.out || c.out) continue;
          var dx = c.x - a.x, dy = c.y - a.y, d = Math.hypot(dx, dy), min = a.r + c.r;
          if (d > 0 && d < min) {
            var nx = dx / d, ny = dy / d, rel = (a.vx - c.vx) * nx + (a.vy - c.vy) * ny;
            var push = (min - d) / 2; a.x -= nx * push; a.y -= ny * push; c.x += nx * push; c.y += ny * push;
            if (rel > 0) { var imp = 2 * rel / (a.m + c.m) * 0.92; a.vx -= imp * c.m * nx; a.vy -= imp * c.m * ny; c.vx += imp * a.m * nx; c.vy += imp * a.m * ny; if (rel > 40) api.tone(900 + Math.random() * 300, 0.05, "square", 0.12); }
          }
        }
      }
      function update(dt) {
        t += dt;
        if (over) { over.t += dt; for (var n = 0; n < 2; n++) { var ii = api.input(n); if (over.t > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        physics(dt);
        if (phase === "roll") { var last = balls[balls.length - 1]; if (last && t % 0.05 < dt) trail.push({ x: last.x, y: last.y }); if (!moving()) { wait = 0.6; phase = "wait"; } return; }
        if (phase === "wait") { wait -= dt; if (wait <= 0) nextTurn(); return; }
        if (phase === "end") { endMsg.t += dt; if (endMsg.t > 2.6) newEnd(); return; }
        var tm = teams[turn];
        if (tm.bot) {
          botT += dt;
          if (botT > 1.1) {
            var dx = jack.x - start.x, dy = start.y - jack.y, d = Math.hypot(dx, dy);
            var v = Math.sqrt(2 * DECEL * d), p = (v - 60) / 300;
            throwBall(Math.atan2(dy, dx) + (Math.random() - 0.5) * 0.12, p * (0.9 + Math.random() * 0.2));
          }
          return;
        }
        var inp = api.input(turn);
        var fire = inp.events.filter(function (e) { return e.k === "fire"; })[0];
        if (fire) return throwBall(fire.a, fire.p);
        if (inp.layout === "sling") { if (inp.aim) { aimA = inp.aim.a; charge = inp.aim.p; } return; }
        aimA = Math.max(0.35, Math.min(Math.PI - 0.35, aimA - (inp.x || 0) * 1.2 * dt));
        if (inp.b.a) { charging = true; charge = 0.5 - 0.5 * Math.cos((t * 1.6) % (2 * Math.PI)); }
        else if (charging) { charging = false; throwBall(aimA, charge); }
      }
      function drawBall(g, b) {
        if (b.out) g.globalAlpha = 0.35;
        g.fillStyle = "rgba(0,0,0,.25)"; g.beginPath(); g.ellipse(b.x + 3, b.y + 4, b.r, b.r * 0.7, 0, 0, 7); g.fill();
        var gr = g.createRadialGradient(b.x - b.r / 3, b.y - b.r / 3, 1, b.x, b.y, b.r);
        if (b.jack) { gr.addColorStop(0, "#fff7b0"); gr.addColorStop(1, "#e0a800"); }
        else { gr.addColorStop(0, "#f4f4f4"); gr.addColorStop(0.5, "#a8adb5"); gr.addColorStop(1, "#5c6068"); }
        g.fillStyle = gr; g.beginPath(); g.arc(b.x, b.y, b.r, 0, 7); g.fill();
        if (!b.jack) { g.strokeStyle = teams[b.team].color; g.lineWidth = 2.5; g.beginPath(); g.arc(b.x, b.y, b.r - 3, 0, 7); g.stroke(); }
        g.globalAlpha = 1;
      }
      function draw(g) {
        g.fillStyle = "#7aa35a"; g.fillRect(0, 0, W, H);
        // plane trees and benches around the square
        for (var i = 0; i < 6; i++) { var tx = i < 3 ? 60 : W - 60, ty = 70 + (i % 3) * 105; g.fillStyle = "rgba(0,0,0,.2)"; g.beginPath(); g.arc(tx + 8, ty + 10, 40, 0, 7); g.fill(); g.fillStyle = i % 2 ? "#3f7a37" : "#4d8a3f"; g.beginPath(); g.arc(tx, ty, 38, 0, 7); g.fill(); g.fillStyle = "#5f9b4c"; g.beginPath(); g.arc(tx - 10, ty - 10, 20, 0, 7); g.fill(); }
        g.fillStyle = "#d8b98a"; g.fillRect(court.x, court.y, court.w, court.h);
        for (i = 0; i < 140; i++) { g.fillStyle = i % 2 ? "rgba(120,90,50,.25)" : "rgba(255,255,255,.25)"; g.fillRect(court.x + (i * 73) % court.w, court.y + (i * 131) % court.h, 2, 2); }
        g.strokeStyle = "#fff8"; g.lineWidth = 2; g.strokeRect(court.x + 1, court.y + 1, court.w - 2, court.h - 2);
        g.strokeStyle = "#fffa"; g.beginPath(); g.arc(start.x, start.y, 16, 0, 7); g.stroke();
        trail.forEach(function (p, k) { g.fillStyle = "rgba(90,60,30," + (0.1 + k / trail.length * 0.2) + ")"; g.fillRect(p.x - 1, p.y - 1, 3, 3); });
        drawBall(g, jack); balls.forEach(function (b) { drawBall(g, b); });
        // closest ball marker
        var close = balls.filter(function (b) { return !b.out; }).sort(function (a, b) { return dist(a) - dist(b); })[0];
        if (close && phase !== "roll") { g.strokeStyle = teams[close.team].color; g.setLineDash([4, 4]); g.beginPath(); g.moveTo(close.x, close.y); g.lineTo(jack.x, jack.y); g.stroke(); g.setLineDash([]); }
        if (phase === "aim" && !teams[turn].bot) {
          var len = 30 + charge * 120;
          g.strokeStyle = teams[turn].color; g.lineWidth = 4; g.beginPath(); g.moveTo(start.x, start.y); g.lineTo(start.x + Math.cos(aimA) * len, start.y - Math.sin(aimA) * len); g.stroke();
          g.fillStyle = teams[turn].color; g.beginPath(); g.arc(start.x + Math.cos(aimA) * len, start.y - Math.sin(aimA) * len, 5, 0, 7); g.fill();
          drawBall(g, { x: start.x, y: start.y, r: R, team: turn });
        }
        // scoreboard
        [0, 1].forEach(function (k) {
          var x = k ? W - 136 : 8, y = top;
          g.fillStyle = k === turn && phase === "aim" ? teams[k].color : "rgba(0,0,0,.45)"; g.fillRect(x, y, 128, 52);
          g.fillStyle = "#fff"; g.font = "bold 14px system-ui"; g.textAlign = "left"; g.fillText(teams[k].name.slice(0, 12), x + 8, y + 18);
          g.font = "bold 22px system-ui"; g.fillText(teams[k].score + "/" + TARGET, x + 8, y + 44);
          for (var b = 0; b < left[k]; b++) { g.fillStyle = "#c8ccd2"; g.beginPath(); g.arc(x + 82 + b * 14, y + 37, 5, 0, 7); g.fill(); }
        });
        g.textAlign = "center"; g.fillStyle = "#fff"; g.font = "bold 14px system-ui";
        if (phase === "aim") g.fillText(teams[turn].bot ? api.t("Robotas taikosi…", "Bot is aiming…") : teams[turn].name + api.t(" meta", " throws"), W / 2, H - 4);
        if (endMsg) { g.fillStyle = "rgba(0,0,0,.55)"; g.fillRect(W / 2 - 150, H / 2 - 30, 300, 56); g.fillStyle = teams[endMsg.team].color; g.font = "bold 22px system-ui"; g.fillText(teams[endMsg.team].name + " +" + endMsg.pts, W / 2, H / 2 + 6); }
        if (over) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); g.fillStyle = "#fff"; g.font = "bold 30px system-ui"; g.fillText("🏆 " + teams[over.team].name, W / 2, H / 2); g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34); }
        g.textAlign = "left";
      }
      return { update: update, draw: draw };
    },
  });
})();
