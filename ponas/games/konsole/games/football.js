// Futbolas — top-down 1 v 1 football with a robot goalkeeper on each side. Stick or D-pad runs,
// A kicks where you face, B sprints. One player plays the robot team. First to 5 goals
// (or most goals after 3 minutes; no clock on the kid tablet).
(function () {
  var SPEED = 150, KICK = 400, PR = 11, BR = 6, GOAL = 46, WIN = 5;
  PlayConsole.register({
    id: "football", icon: "⚽", color: "#2e9e4f", min: 1, max: 2,
    title: { lt: "Futbolas", en: "Football" },
    layout: "stick", layouts: ["stick", "classic"], labels: { a: "Kick", b: "Sprint" },
    create: function (api) {
      var W = api.W, H = api.H, top = window.Ponas ? 74 : 26, t = 0;
      var F = { x: 34, y: top + (window.Ponas ? 28 : 6), w: W - 68, h: H - top - (window.Ponas ? 34 : 14) }, cy = F.y + F.h / 2;
      var pl = api.players(), vsBot = !pl[1].joined, clock = window.Ponas ? null : 180;
      var teams = [{ name: pl[0].name || "P1", color: pl[0].color, score: 0 }, { name: vsBot ? api.t("Robotai", "Robots") : (pl[1].name || "P2"), color: pl[1].color, score: 0 }];
      var ball = { x: W / 2, y: cy, vx: 0, vy: 0, spin: 0 };
      function mk(team, keeper) { return { team: team, keeper: keeper, x: 0, y: 0, vx: 0, vy: 0, fx: team ? -1 : 1, fy: 0, sprint: 0, cool: 0, kickCool: 0 }; }
      var men = [mk(0, false), mk(1, false), mk(0, true), mk(1, true)];
      var pause = 0, goalMsg = null, over = null;
      function kickoff(toTeam) {
        ball.x = W / 2; ball.y = cy; ball.vx = ball.vy = 0;
        men[0].x = W / 2 - 60; men[0].y = cy; men[1].x = W / 2 + 60; men[1].y = cy;
        men[2].x = F.x + 18; men[2].y = cy; men[3].x = F.x + F.w - 18; men[3].y = cy;
        men.forEach(function (m) { m.vx = m.vy = 0; m.fx = m.team ? -1 : 1; m.fy = 0; });
        if (toTeam != null) men[toTeam].x = W / 2 + (toTeam ? 22 : -22);
        pause = 1;
      }
      kickoff(null);
      function kick(m, power) {
        var dx = ball.x - m.x, dy = ball.y - m.y, d = Math.hypot(dx, dy);
        if (d > PR + BR + 8 || m.kickCool > 0) return false;
        var fx = m.fx, fy = m.fy, n = Math.hypot(fx, fy) || 1;
        ball.vx = fx / n * KICK * power + m.vx * 0.4; ball.vy = fy / n * KICK * power + m.vy * 0.4; ball.spin = 8;
        m.kickCool = 0.3; api.tone(160, 0.08, "square", 0.2); api.noise(0.05, 0.2);
        if (!m.keeper && (m.team === 0 || !vsBot)) api.buzz(m.team, 30);
        return true;
      }
      function botField(m, dt) {
        var goalX = m.team ? F.x : F.x + F.w;
        var gx = goalX - ball.x, gy = cy - ball.y, gd = Math.hypot(gx, gy) || 1;
        var tx = ball.x - gx / gd * 16, ty = ball.y - gy / gd * 16;
        var dx = tx - m.x, dy = ty - m.y, d = Math.hypot(dx, dy) || 1;
        var sp = SPEED * (window.Ponas ? 0.7 : 0.88);
        m.vx = dx / d * sp; m.vy = dy / d * sp; m.fx = gx / gd; m.fy = gy / gd;
        if (Math.hypot(ball.x - m.x, ball.y - m.y) < PR + BR + 6 && Math.random() < dt * 4) kick(m, 0.8 + Math.random() * 0.3);
      }
      function keeper(m) {
        var gx = m.team ? F.x + F.w - 18 : F.x + 18;
        var ty = Math.max(cy - GOAL + 6, Math.min(cy + GOAL - 6, ball.y));
        var dy = ty - m.y, dx = gx - m.x;
        var near = Math.abs(ball.x - gx) < 70;
        if (near) dx = (ball.x - m.x) * 0.5;
        m.vx = Math.max(-90, Math.min(90, dx * 4)); m.vy = Math.max(-110, Math.min(110, dy * 5));
        m.fx = m.team ? -1 : 1; m.fy = (ball.y - m.y) / 80;
        kick(m, 0.9);
      }
      function update(dt) {
        t += dt;
        if (over) { over += dt; for (var n = 0; n < 2; n++) { var ii = api.input(n); if (over > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        if (goalMsg) { goalMsg.t += dt; if (goalMsg.t > 2) { var who = goalMsg.team; goalMsg = null; if (teams[who].score >= WIN) { over = 0.01; api.sfx("win"); } else kickoff(1 - who); } return; }
        if (clock != null) { clock -= dt; if (clock <= 0) { over = 0.01; api.sfx("win"); return; } }
        if (pause > 0) { pause -= dt; return; }
        men.forEach(function (m, idx) {
          m.cool -= dt; m.kickCool -= dt; m.sprint -= dt;
          if (m.keeper) keeper(m);
          else if (m.team === 1 && vsBot) botField(m, dt);
          else {
            var inp = api.input(m.team);
            var x = inp.x || ((inp.b.right ? 1 : 0) - (inp.b.left ? 1 : 0)), y = inp.y || ((inp.b.down ? 1 : 0) - (inp.b.up ? 1 : 0));
            var l = Math.hypot(x, y); if (l > 1) { x /= l; y /= l; }
            if (inp.pressed.b && m.cool <= 0) { m.sprint = 0.7; m.cool = 2; }
            var sp = SPEED * (m.sprint > 0 ? 1.6 : 1);
            m.vx = x * sp; m.vy = y * sp;
            if (l > 0.2) { m.fx = x; m.fy = y; }
            if (inp.pressed.a) kick(m, 1);
          }
          m.x += m.vx * dt; m.y += m.vy * dt;
          m.x = Math.max(F.x + PR, Math.min(F.x + F.w - PR, m.x)); m.y = Math.max(F.y + PR, Math.min(F.y + F.h - PR, m.y));
          // dribble: running into the ball pushes it
          var dx = ball.x - m.x, dy = ball.y - m.y, d = Math.hypot(dx, dy);
          if (d < PR + BR && d > 0) { var nx = dx / d, ny = dy / d; ball.x = m.x + nx * (PR + BR); ball.y = m.y + ny * (PR + BR); var rel = (m.vx - ball.vx) * nx + (m.vy - ball.vy) * ny; if (rel > 0) { ball.vx += nx * rel * 1.1; ball.vy += ny * rel * 1.1; } }
          for (var j = idx + 1; j < men.length; j++) { var o = men[j], ex = o.x - m.x, ey = o.y - m.y, ed = Math.hypot(ex, ey); if (ed < PR * 2 && ed > 0) { var px = ex / ed * (PR * 2 - ed) / 2, py = ey / ed * (PR * 2 - ed) / 2; m.x -= px; m.y -= py; o.x += px; o.y += py; } }
        });
        ball.x += ball.vx * dt; ball.y += ball.vy * dt;
        var f = Math.exp(-1.3 * dt); ball.vx *= f; ball.vy *= f; ball.spin *= f;
        if (ball.y < F.y + BR) { ball.y = F.y + BR; ball.vy = Math.abs(ball.vy) * 0.7; }
        if (ball.y > F.y + F.h - BR) { ball.y = F.y + F.h - BR; ball.vy = -Math.abs(ball.vy) * 0.7; }
        var inMouth = Math.abs(ball.y - cy) < GOAL - BR;
        if (ball.x < F.x + BR) { if (inMouth) return goal(1); ball.x = F.x + BR; ball.vx = Math.abs(ball.vx) * 0.7; }
        if (ball.x > F.x + F.w - BR) { if (inMouth) return goal(0); ball.x = F.x + F.w - BR; ball.vx = -Math.abs(ball.vx) * 0.7; }
      }
      function goal(team) {
        teams[team].score++; goalMsg = { team: team, t: 0 }; api.sfx("win"); api.buzz(team, 300);
      }
      function draw(g) {
        g.fillStyle = "#2c8a43"; g.fillRect(0, 0, W, H);
        for (var i = 0; i < 10; i++) { g.fillStyle = i % 2 ? "#2f9248" : "#2a8440"; g.fillRect(F.x + i * F.w / 10, F.y, F.w / 10 + 1, F.h); }
        g.strokeStyle = "#e8ffe8"; g.lineWidth = 2; g.strokeRect(F.x, F.y, F.w, F.h);
        g.beginPath(); g.moveTo(W / 2, F.y); g.lineTo(W / 2, F.y + F.h); g.stroke();
        g.beginPath(); g.arc(W / 2, cy, 40, 0, 7); g.stroke();
        g.strokeRect(F.x, cy - 70, 56, 140); g.strokeRect(F.x + F.w - 56, cy - 70, 56, 140);
        // goals
        [0, 1].forEach(function (k) { var x = k ? F.x + F.w : F.x - 18; g.fillStyle = "rgba(255,255,255,.25)"; g.fillRect(x, cy - GOAL, 18, GOAL * 2); g.strokeStyle = "#fff"; g.lineWidth = 3; g.strokeRect(x, cy - GOAL, 18, GOAL * 2); });
        men.forEach(function (m) {
          g.fillStyle = "rgba(0,0,0,.25)"; g.beginPath(); g.ellipse(m.x + 3, m.y + 5, PR, PR * 0.6, 0, 0, 7); g.fill();
          g.fillStyle = teams[m.team].color; g.beginPath(); g.arc(m.x, m.y, PR, 0, 7); g.fill();
          if (m.keeper) { g.strokeStyle = "#ffd400"; g.lineWidth = 3; g.beginPath(); g.arc(m.x, m.y, PR - 2, 0, 7); g.stroke(); }
          g.fillStyle = "#ffe0bd"; g.beginPath(); g.arc(m.x + m.fx * 4, m.y + m.fy * 4, 5, 0, 7); g.fill();
          if (m.sprint > 0) { g.strokeStyle = "#fff8"; g.beginPath(); g.moveTo(m.x - m.fx * 14, m.y - m.fy * 14); g.lineTo(m.x - m.fx * 24, m.y - m.fy * 24); g.stroke(); }
        });
        g.fillStyle = "rgba(0,0,0,.3)"; g.beginPath(); g.arc(ball.x + 2, ball.y + 3, BR, 0, 7); g.fill();
        g.fillStyle = "#fff"; g.beginPath(); g.arc(ball.x, ball.y, BR, 0, 7); g.fill();
        g.fillStyle = "#222"; var sa = t * ball.spin; g.beginPath(); g.arc(ball.x + Math.cos(sa) * 2.5, ball.y + Math.sin(sa) * 2.5, 2, 0, 7); g.fill();
        var hy = window.Ponas ? top : 4;
        g.fillStyle = "rgba(0,0,0,.5)"; g.fillRect(W / 2 - 120, hy, 240, 22);
        g.font = "bold 15px system-ui"; g.textAlign = "right"; g.fillStyle = teams[0].color; g.fillText(teams[0].name.slice(0, 10) + " " + teams[0].score, W / 2 - 22, hy + 16);
        g.textAlign = "left"; g.fillStyle = teams[1].color; g.fillText(teams[1].score + " " + teams[1].name.slice(0, 10), W / 2 + 22, hy + 16);
        g.textAlign = "center"; g.fillStyle = "#fff"; g.fillText(clock != null ? Math.floor(Math.max(0, clock) / 60) + ":" + ("0" + Math.floor(Math.max(0, clock) % 60)).slice(-2) : ":", W / 2, hy + 16);
        if (goalMsg) { g.fillStyle = "rgba(0,0,0,.5)"; g.fillRect(0, H / 2 - 34, W, 60); g.fillStyle = teams[goalMsg.team].color; g.font = "bold 34px system-ui"; g.fillText(api.t("ĮVARTIS!", "GOAL!") + " " + teams[goalMsg.team].name, W / 2, H / 2 + 8); }
        if (over) {
          g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); g.fillStyle = "#fff"; g.font = "bold 30px system-ui";
          var a = teams[0].score, b = teams[1].score; g.fillText(a === b ? api.t("Lygiosios!", "A draw!") : "🏆 " + teams[a > b ? 0 : 1].name + "  " + a + ":" + b, W / 2, H / 2);
          g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34);
        }
        g.textAlign = "left";
      }
      return { update: update, draw: draw };
    },
  });
})();
