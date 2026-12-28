// Šviesos takai (Light Trails) — four glowing bikes leave walls behind them; turn with the D-pad
// or stick and make the others crash first. Robots fill the empty seats. First to 3 rounds.
(function () {
  var CELL = 8, DIRS = [[1, 0], [0, 1], [-1, 0], [0, -1]], WINS = 3;
  PlayConsole.register({
    id: "light-trails", icon: "🏍️", color: "#00b8d9", min: 1, max: 2,
    title: { lt: "Šviesos takai", en: "Light Trails" },
    layout: "classic", layouts: ["classic", "stick"], labels: {},
    create: function (api) {
      var W = api.W, H = api.H, top = window.Ponas ? 80 : 24;
      var cols = Math.floor(W / CELL), rows = Math.floor((H - top) / CELL), oy = top;
      var speed = window.Ponas ? 9 : 13; // cells per second
      var pl = api.players();
      var riders = [
        { name: pl[0].name || "P1", color: pl[0].color, human: 0 },
        { name: pl[1].joined ? (pl[1].name || "P2") : api.t("Robotas 1", "Bot 1"), color: pl[1].color, human: pl[1].joined ? 1 : null },
        { name: api.t("Robotas", "Bot") + (pl[1].joined ? " 1" : " 2"), color: "#30a46c", human: null },
        { name: api.t("Robotas", "Bot") + (pl[1].joined ? " 2" : " 3"), color: "#f5a524", human: null },
      ];
      riders.forEach(function (r) { r.wins = 0; });
      var grid, trail, acc, state, msg, over = null, t = 0;
      trail = document.createElement("canvas"); trail.width = W * 2; trail.height = H * 2;
      var tg = trail.getContext("2d"); tg.scale(2, 2);
      function round() {
        grid = new Int8Array(cols * rows); tg.clearRect(0, 0, W, H);
        var starts = [[0.2, 0.3, 0], [0.8, 0.7, 2], [0.2, 0.75, 0], [0.8, 0.25, 2]];
        riders.forEach(function (r, i) { r.x = Math.floor(cols * starts[i][0]); r.y = Math.floor(rows * starts[i][1]); r.d = starts[i][2]; r.next = r.d; r.alive = true; r.boom = 0; mark(r, i); });
        acc = 0; state = "ready"; msg = { t: 0 };
      }
      function free(x, y) { return x >= 0 && y >= 0 && x < cols && y < rows && !grid[y * cols + x]; }
      function mark(r, i) { grid[r.y * cols + r.x] = i + 1; tg.fillStyle = r.color; tg.fillRect(r.x * CELL + 1, oy + r.y * CELL + 1, CELL - 2, CELL - 2); }
      function run(x, y, d, max) { var n = 0; for (var k = 1; k <= max; k++) { if (!free(x + DIRS[d][0] * k, y + DIRS[d][1] * k)) break; n++; } return n; }
      function botTurn(r) {
        var opts = [r.d, (r.d + 1) % 4, (r.d + 3) % 4];
        var ahead = run(r.x, r.y, r.d, 12);
        if (ahead > 4 && Math.random() > 0.03) return;
        var best = r.d, bs = -1;
        opts.forEach(function (d) { var sc = run(r.x, r.y, d, 30) + Math.random() * 2; if (sc > bs) { bs = sc; best = d; } });
        r.next = best;
      }
      round();
      function step() {
        riders.forEach(function (r, i) {
          if (!r.alive) return;
          if (r.human == null) botTurn(r);
          if ((r.next + 2) % 4 !== r.d) r.d = r.next;
          r.x += DIRS[r.d][0]; r.y += DIRS[r.d][1];
        });
        // crashes (walls, trails, head-on)
        riders.forEach(function (r, i) {
          if (!r.alive) return;
          var hit = !free(r.x, r.y) || riders.some(function (o, j) { return j !== i && o.alive && o.x === r.x && o.y === r.y; });
          if (hit) { r.alive = false; r.boom = 0.01; api.sfx("boom"); if (r.human != null) api.buzz(r.human, 250); }
        });
        riders.forEach(function (r, i) { if (r.alive) mark(r, i); });
        var alive = riders.filter(function (r) { return r.alive; }), humans = riders.filter(function (r) { return r.human != null && r.alive; });
        if (alive.length <= 1 || !humans.length) {
          var win = alive.length === 1 ? alive[0] : null;
          if (!humans.length && alive.length > 1) win = null;
          if (win) win.wins++;
          state = "done"; msg = { t: 0, win: win, you: !humans.length && alive.length > 1 };
          api.sfx(win && win.human != null ? "win" : "lose");
          if (win && win.wins >= WINS) over = { win: win, t: 0 };
        }
      }
      function update(dt) {
        t += dt;
        if (over) { over.t += dt; for (var n = 0; n < 2; n++) { var ii = api.input(n); if (over.t > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        riders.forEach(function (r) {
          if (r.boom) r.boom += dt;
          if (r.human == null || !r.alive) return;
          var inp = api.input(r.human), p = inp.pressed;
          if (p.right || inp.x > 0.6) r.next = 0; else if (p.left || inp.x < -0.6) r.next = 2;
          else if (p.down || inp.y > 0.6) r.next = 1; else if (p.up || inp.y < -0.6) r.next = 3;
        });
        if (state === "ready") { msg.t += dt; if (msg.t > 1.6) state = "run"; return; }
        if (state === "done") { msg.t += dt; if (msg.t > 2.4) round(); return; }
        acc += dt * speed;
        while (acc >= 1 && state === "run") { acc -= 1; step(); }
      }
      function draw(g) {
        g.fillStyle = "#07091a"; g.fillRect(0, 0, W, H);
        g.strokeStyle = "#141a3a"; g.lineWidth = 1; g.beginPath();
        for (var x = 0; x <= cols; x += 4) { g.moveTo(x * CELL + 0.5, oy); g.lineTo(x * CELL + 0.5, oy + rows * CELL); }
        for (var y = 0; y <= rows; y += 4) { g.moveTo(0, oy + y * CELL + 0.5); g.lineTo(cols * CELL, oy + y * CELL + 0.5); }
        g.stroke();
        g.strokeStyle = "#3a4aa0"; g.lineWidth = 2; g.strokeRect(1, oy, cols * CELL - 2, rows * CELL);
        g.drawImage(trail, 0, 0, W, H);
        riders.forEach(function (r) {
          var cx = r.x * CELL + CELL / 2, cy = oy + r.y * CELL + CELL / 2;
          if (r.alive) { g.fillStyle = "#fff"; g.beginPath(); g.arc(cx, cy, CELL * 0.7, 0, 7); g.fill(); g.strokeStyle = r.color; g.lineWidth = 3; g.stroke(); }
          else if (r.boom && r.boom < 0.6) { g.strokeStyle = r.color; g.lineWidth = 3; g.beginPath(); g.arc(cx, cy, r.boom * 60, 0, 7); g.stroke(); }
        });
        g.font = "bold 13px system-ui"; g.textAlign = "left";
        var hx = 8; riders.forEach(function (r) { g.fillStyle = r.color; g.globalAlpha = r.alive ? 1 : 0.45; var s = r.name.slice(0, 10) + " " + "★".repeat(r.wins); g.fillText(s, hx, oy - 7); hx += g.measureText(s).width + 18; g.globalAlpha = 1; });
        g.textAlign = "center";
        if (state === "ready") { g.fillStyle = "#fff"; g.font = "bold 40px system-ui"; g.fillText(msg.t < 0.8 ? "3… 2…" : api.t("Važiuojam!", "Go!"), W / 2, H / 2); g.font = "14px system-ui"; g.fillText(api.t("Suk ◀ ▶ ▲ ▼ ir nesitrenk!", "Turn with ◀ ▶ ▲ ▼ and don't crash!"), W / 2, H / 2 + 28); }
        if (state === "done" && !over) { g.fillStyle = "rgba(0,0,0,.55)"; g.fillRect(0, H / 2 - 30, W, 48); g.fillStyle = msg.win ? msg.win.color : "#fff"; g.font = "bold 26px system-ui"; g.fillText(msg.win ? "★ " + msg.win.name : msg.you ? api.t("Sudužai! Bandom dar", "You crashed! Again") : api.t("Visi sudužo!", "Everybody crashed!"), W / 2, H / 2 + 4); }
        if (over) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); g.fillStyle = over.win.color; g.font = "bold 30px system-ui"; g.fillText("🏆 " + over.win.name, W / 2, H / 2); g.fillStyle = "#fff"; g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34); }
        g.textAlign = "left";
      }
      return { update: update, draw: draw };
    },
  });
})();
