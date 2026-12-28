// Wand Duel — point the phone like a magic wand and flick (or tap CAST) to zap floating
// creatures. 1–2 players race for points in 60 s. Stars +3, bats +1, bombs −2.
(function () {
  var KINDS = [{ k: "bat", icon: "🦇", pts: 1, w: 6 }, { k: "ghost", icon: "👻", pts: 2, w: 3 }, { k: "star", icon: "⭐", pts: 3, w: 1.5 }, { k: "bomb", icon: "💣", pts: -2, w: 1.5 }];
  PlayConsole.register({
    id: "wand-duel", icon: "🪄", color: "#9b5cff", min: 1, max: 2,
    title: { lt: "Burtų lazdelė", en: "Wand Duel" },
    layout: "wand", layouts: ["wand", "stick", "classic"], labels: { a: "Cast" },
    create: function (api) {
      var W = api.W, H = api.H, time = 60, t = 0, things = [], zaps = [], spawn = 0, over = null;
      var pl = api.players();
      var wiz = [0, 1].filter(function (i) { return i === 0 || pl[i].joined; }).map(function (i) { return { i: i, color: pl[i].color, name: pl[i].name || "P" + (i + 1), x: W * (0.35 + i * 0.3), y: H / 2, score: 0, cool: 0 }; });
      function pick() { var tot = KINDS.reduce(function (s, k) { return s + k.w; }, 0), r = Math.random() * tot; for (var i = 0; i < KINDS.length; i++) { r -= KINDS[i].w; if (r <= 0) return KINDS[i]; } return KINDS[0]; }
      function cast(w) {
        if (w.cool > 0) return; w.cool = 0.25;
        zaps.push({ x: w.x, y: w.y, c: w.color, t: 0 }); api.sfx("zap");
        things.forEach(function (o) {
          if (o.dead || Math.hypot(o.x - w.x, o.y - w.y) > 34) return;
          o.dead = 0.4; w.score += o.kind.pts; o.by = w.color;
          if (o.kind.pts < 0) { api.sfx("boom"); api.buzz(w.i, 200); } else { api.sfx("coin"); api.buzz(w.i, 40); }
        });
      }
      function update(dt) {
        t += dt;
        if (over) { over += dt; for (var n = 0; n < 2; n++) { var ii = api.input(n); if (over > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        if (!window.Ponas) { time -= dt; if (time <= 0) { over = 0.01; api.sfx("win"); return; } } // kid tablet: no clock
        spawn -= dt;
        if (spawn <= 0) { spawn = 0.5 + Math.random() * 0.5 - Math.min(0.3, (60 - time) / 200); var side = Math.random() < 0.5; things.push({ kind: pick(), x: side ? -20 : W + 20, y: 90 + Math.random() * (H - 130), vx: (side ? 1 : -1) * (50 + Math.random() * 70), ph: Math.random() * 6 }); }
        things.forEach(function (o) { if (o.dead) { o.dead -= dt; return; } o.x += o.vx * dt; o.y += Math.sin(t * 3 + o.ph) * 40 * dt; });
        things = things.filter(function (o) { return (o.dead == null || o.dead > 0) && o.x > -40 && o.x < W + 40; });
        zaps.forEach(function (z) { z.t += dt; }); zaps = zaps.filter(function (z) { return z.t < 0.35; });
        wiz.forEach(function (w) {
          var inp = api.input(w.i); w.cool -= dt;
          if (inp.layout === "wand") { w.x += (inp.px * W - w.x) * Math.min(1, dt * 18); w.y += (inp.py * H - w.y) * Math.min(1, dt * 18); }
          else { var dx = inp.x || ((inp.b.right ? 1 : 0) - (inp.b.left ? 1 : 0)), dy = inp.y || ((inp.b.down ? 1 : 0) - (inp.b.up ? 1 : 0)); w.x += dx * 320 * dt; w.y += dy * 320 * dt; }
          w.x = Math.max(0, Math.min(W, w.x)); w.y = Math.max(0, Math.min(H, w.y));
          if (inp.events.some(function (e) { return e.k === "cast"; }) || (inp.layout !== "wand" && inp.pressed.a)) cast(w);
        });
      }
      function draw(g) {
        var sky = g.createLinearGradient(0, 0, 0, H); sky.addColorStop(0, "#0f0a2e"); sky.addColorStop(1, "#3b1f5e"); g.fillStyle = sky; g.fillRect(0, 0, W, H);
        for (var i = 0; i < 50; i++) { g.fillStyle = "rgba(255,255,255," + (0.3 + 0.3 * Math.sin(t * 2 + i)) + ")"; g.fillRect((i * 83) % W, (i * 47) % H, 2, 2); }
        g.fillStyle = "#1c1238"; g.beginPath(); g.moveTo(0, H); for (var x = 0; x <= W; x += 40) g.lineTo(x, H - 30 - ((x * 7) % 50)); g.lineTo(W, H); g.fill();
        g.font = "26px system-ui"; g.textAlign = "center";
        things.forEach(function (o) { g.globalAlpha = o.dead ? o.dead / 0.4 : 1; g.fillText(o.kind.icon, o.x, o.y + 9 - (o.dead ? (0.4 - o.dead) * 60 : 0)); if (o.dead) { g.font = "bold 14px system-ui"; g.fillStyle = o.kind.pts < 0 ? "#ff5a5a" : "#ffd400"; g.fillText((o.kind.pts > 0 ? "+" : "") + o.kind.pts, o.x, o.y - 18); g.font = "26px system-ui"; } g.globalAlpha = 1; });
        zaps.forEach(function (z) { g.strokeStyle = z.c; g.lineWidth = 3; g.beginPath(); g.arc(z.x, z.y, 10 + z.t * 90, 0, 7); g.stroke(); });
        wiz.forEach(function (w) { g.strokeStyle = w.color; g.lineWidth = 3; g.beginPath(); g.arc(w.x, w.y, 14, 0, 7); g.moveTo(w.x - 20, w.y); g.lineTo(w.x - 8, w.y); g.moveTo(w.x + 8, w.y); g.lineTo(w.x + 20, w.y); g.moveTo(w.x, w.y - 20); g.lineTo(w.x, w.y - 8); g.moveTo(w.x, w.y + 8); g.lineTo(w.x, w.y + 20); g.stroke(); g.fillStyle = w.color; g.beginPath(); g.arc(w.x, w.y, 3, 0, 7); g.fill(); });
        var top = window.Ponas ? 74 : 8;
        g.font = "bold 16px system-ui"; wiz.forEach(function (w, i) { g.fillStyle = w.color; g.textAlign = i ? "right" : "left"; g.fillText(w.name.slice(0, 10) + ": " + w.score, i ? W - 14 : 14, top + 18); });
        g.textAlign = "center"; g.fillStyle = "#fff"; if (!window.Ponas) g.fillText("⏱ " + Math.max(0, Math.ceil(time)), W / 2, top + 18);
        if (over) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); var best = wiz.slice().sort(function (a, b) { return b.score - a.score; }); g.fillStyle = "#fff"; g.font = "bold 30px system-ui"; g.fillText(wiz.length > 1 ? (best[0].score === best[1].score ? api.t("Lygiosios!", "A draw!") : "🏆 " + best[0].name) : "✨ " + best[0].score + api.t(" taškų", " points"), W / 2, H / 2); g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34); }
        g.textAlign = "left";
      }
      return { update: update, draw: draw };
    },
  });
})();
