// Žvejyba (Fishing) — point the wand phone where to drop the hook, flick (or tap CAST) to cast.
// When a fish bites, flick or tap again quickly to hook it, then HOLD cast to reel it in — let go
// when the line goes red or it snaps. Classic pad: ◀ ▶ move the hook, ▲ ▼ depth, A casts / reels.
// 90 s match for 1–2 boats; the kid tablet has no clock and the line never snaps.
(function () {
  var KINDS = [
    { icon: "🐟", pts: 1, depth: [0.05, 0.45], speed: 60, pull: 0.5, w: 5, name: { lt: "Sardinė", en: "Sardine" } },
    { icon: "🐠", pts: 3, depth: [0.3, 0.75], speed: 45, pull: 0.8, w: 3, name: { lt: "Dorada", en: "Sea bream" } },
    { icon: "🦀", pts: 2, depth: [0.85, 0.97], speed: 18, pull: 0.6, w: 2, name: { lt: "Krabas", en: "Crab" } },
    { icon: "🐙", pts: 5, depth: [0.6, 0.95], speed: 30, pull: 1.1, w: 1.6, name: { lt: "Aštuonkojis", en: "Octopus" } },
    { icon: "👢", pts: 0, depth: [0.4, 0.9], speed: 8, pull: 0.3, w: 1, name: { lt: "Senas batas", en: "Old boot" } },
    { icon: "💰", pts: 10, depth: [0.93, 0.98], speed: 0, pull: 1.4, w: 0.35, name: { lt: "Lobis!", en: "Treasure!" } },
  ];
  PlayConsole.register({
    id: "fishing", icon: "🎣", color: "#1e88c9", min: 1, max: 2,
    title: { lt: "Žvejyba", en: "Fishing" },
    layout: "wand", layouts: ["wand", "classic"], labels: { a: "Cast" },
    create: function (api) {
      var W = api.W, H = api.H, kid = !!window.Ponas, t = 0, time = kid ? null : 90;
      var SEA = (kid ? 74 : 20) + 80, BOT = H - 8;
      var pl = api.players();
      var boats = [0, 1].filter(function (i) { return i === 0 || pl[i].joined; }).map(function (i, k, arr) {
        var bx = arr.length === 1 ? W / 2 : W * (0.3 + k * 0.4);
        return { i: i, color: pl[i].color, name: pl[i].name || "P" + (i + 1), bx: bx, hx: bx, hy: SEA - 30, tx: bx, ty: SEA + 60, st: "idle", fish: null, tension: 0, bite: 0, score: 0, caught: [], show: null };
      });
      var fish = [], spawn = 0, bubbles = [], over = null;
      function pick() { var tot = KINDS.reduce(function (s, k) { return s + k.w; }, 0), r = Math.random() * tot; for (var i = 0; i < KINDS.length; i++) { r -= KINDS[i].w; if (r <= 0) return KINDS[i]; } return KINDS[0]; }
      function addFish() {
        var k = pick(), d = k.depth[0] + Math.random() * (k.depth[1] - k.depth[0]), dir = Math.random() < 0.5 ? 1 : -1;
        fish.push({ k: k, x: k.speed ? (dir > 0 ? -20 : W + 20) : 40 + Math.random() * (W - 80), y: SEA + d * (BOT - SEA), dir: dir, ph: Math.random() * 6, hooked: null });
      }
      for (var n = 0; n < 7; n++) { addFish(); fish[n].x = Math.random() * W; }
      function castNow(b) { if (b.st !== "idle") return; b.st = "sink"; b.hx = b.bx; b.hy = SEA; api.tone(300, 0.2, "triangle", 0.12, 0, 120); }
      function action(b, inp) {
        var flick = inp.events.some(function (e) { return e.k === "cast"; }) || (inp.layout !== "wand" && inp.pressed.a);
        return flick;
      }
      function update(dt) {
        t += dt;
        bubbles.forEach(function (p) { p.y -= 30 * dt; p.t -= dt; }); bubbles = bubbles.filter(function (p) { return p.t > 0 && p.y > SEA; });
        if (Math.random() < dt * 3) bubbles.push({ x: Math.random() * W, y: BOT, t: 4 });
        if (over) { over += dt; for (var q = 0; q < 2; q++) { var ii = api.input(q); if (over > 1.5 && (ii.pressed.a || ii.pressed.start)) api.quit(); } return; }
        if (time != null) { time -= dt; if (time <= 0) { over = 0.01; api.sfx("win"); return; } }
        spawn -= dt; if (spawn <= 0 && fish.length < 12) { addFish(); spawn = 0.8 + Math.random(); }
        fish.forEach(function (f) { if (f.hooked) return; f.x += f.dir * f.k.speed * dt; f.y += Math.sin(t * 2 + f.ph) * 6 * dt; });
        fish = fish.filter(function (f) { return f.hooked || (f.x > -40 && f.x < W + 40); });
        boats.forEach(function (b) {
          var inp = api.input(b.i);
          if (b.show) { b.show.t -= dt; if (b.show.t <= 0) b.show = null; }
          // where the hook should go
          if (inp.layout === "wand") { b.tx = inp.px * W; b.ty = SEA + 20 + inp.py * (BOT - SEA - 24); }
          else { b.tx += (inp.x || 0) * 200 * dt; b.ty += (inp.y || 0) * 160 * dt; }
          b.tx = Math.max(b.bx - 170, Math.min(b.bx + 170, b.tx)); b.ty = Math.max(SEA + 20, Math.min(BOT - 6, b.ty));
          if (b.st === "idle") { b.hx = b.bx + 30; b.hy = SEA - 30; if (action(b, inp)) castNow(b); return; }
          if (b.st === "sink" || b.st === "wait") {
            b.hx += (b.tx - b.hx) * Math.min(1, dt * 3); b.hy += (b.ty - b.hy) * Math.min(1, dt * 2.5); b.st = "wait";
            // a fish nearby comes to look and bites
            fish.forEach(function (f) {
              if (f.hooked || b.st !== "wait") return;
              var d = Math.hypot(f.x - b.hx, f.y - b.hy);
              if (d < 70 && Math.random() < dt * (kid ? 1.6 : 1)) { f.x += (b.hx - f.x) * 0.5; f.y += (b.hy - f.y) * 0.5; }
              if (d < 16) { b.st = "bite"; b.bite = kid ? 1.6 : 0.9; b.fish = f; f.hooked = b; api.buzz(b.i, 120); api.tone(1200, 0.08, "square", 0.12); api.tone(1200, 0.08, "square", 0.12, 0.12); }
            });
            if (inp.b.b || (inp.layout !== "wand" && inp.pressed.b)) { b.st = "idle"; }
            return;
          }
          if (b.st === "bite") {
            b.bite -= dt; b.fish.x = b.hx + Math.sin(t * 30) * 3;
            if (action(b, inp)) { b.st = "reel"; b.tension = 0.2; api.sfx("ok"); return; }
            if (b.bite <= 0) { b.fish.hooked = null; b.fish.dir *= -1; b.fish = null; b.st = "wait"; api.tone(200, 0.15, "triangle", 0.1); }
            return;
          }
          if (b.st === "reel") {
            var f = b.fish, pulling = Math.sin(t * (2 + f.k.pull) + f.ph) > 0.2;
            var reel = inp.b.a;
            if (reel) { b.hy -= (pulling ? 18 : 55) * dt; b.hx += (b.bx - b.hx) * dt * 0.8; b.tension += (pulling ? 0.55 * f.k.pull : -0.1) * dt; if (t % 0.1 < dt) api.tone(500 + (SEA - b.hy), 0.03, "square", 0.03); }
            else { b.tension -= 0.35 * dt; b.hy += (pulling ? 26 * f.k.pull : 4) * dt; }
            b.tension = Math.max(0, kid ? Math.min(0.95, b.tension) : b.tension);
            b.hy = Math.min(BOT - 6, b.hy); f.x = b.hx; f.y = b.hy + 8;
            if (pulling && reel && b.tension > 0.7) api.buzz(b.i, 30);
            if (b.tension >= 1) { b.st = "idle"; f.hooked = null; f.dir = Math.random() < 0.5 ? 1 : -1; b.fish = null; b.show = { text: api.t("Valas nutrūko!", "Snap! It got away"), t: 1.6 }; api.sfx("lose"); return; }
            if (b.hy <= SEA - 4) {
              b.score += f.k.pts; b.caught.push(f.k.icon); fish.splice(fish.indexOf(f), 1); b.fish = null; b.st = "idle";
              b.show = { text: f.k.icon + " " + (f.k.name[api.lang] || f.k.name.en) + (f.k.pts ? " +" + f.k.pts : ""), t: 2 };
              api.sfx(f.k.pts >= 5 ? "win" : f.k.pts ? "coin" : "hit"); api.buzz(b.i, 60);
            }
          }
        });
      }
      function draw(g) {
        var sky = g.createLinearGradient(0, 0, 0, SEA); sky.addColorStop(0, "#7ec8f2"); sky.addColorStop(1, "#ffe7b8"); g.fillStyle = sky; g.fillRect(0, 0, W, SEA);
        g.fillStyle = "#ffd36b"; g.beginPath(); g.arc(W - 70, SEA - 40, 22, 0, 7); g.fill();
        g.fillStyle = "#c79a62"; g.beginPath(); g.moveTo(0, SEA); g.lineTo(0, SEA - 26); g.quadraticCurveTo(40, SEA - 40, 90, SEA); g.fill(); // cliff
        var sea = g.createLinearGradient(0, SEA, 0, H); sea.addColorStop(0, "#1f9bd1"); sea.addColorStop(1, "#06324f"); g.fillStyle = sea; g.fillRect(0, SEA, W, H - SEA);
        for (var i = 0; i < 6; i++) { g.fillStyle = "rgba(255,255,255,.05)"; g.beginPath(); g.moveTo(80 + i * 110 + Math.sin(t + i) * 10, SEA); g.lineTo(40 + i * 110, H); g.lineTo(90 + i * 110, H); g.fill(); }
        g.fillStyle = "#d9c08a"; g.beginPath(); g.moveTo(0, H); for (var x = 0; x <= W; x += 32) g.lineTo(x, BOT - 4 - Math.sin(x / 50) * 5); g.lineTo(W, H); g.fill();
        for (i = 0; i < 9; i++) { var sx = 30 + i * 72; g.strokeStyle = "#2e7d32"; g.lineWidth = 4; g.beginPath(); g.moveTo(sx, BOT); g.quadraticCurveTo(sx + Math.sin(t + i) * 12, BOT - 30, sx + Math.sin(t * 1.3 + i) * 8, BOT - 50 - (i % 3) * 14); g.stroke(); }
        g.fillStyle = "rgba(255,255,255,.4)"; bubbles.forEach(function (p) { g.beginPath(); g.arc(p.x, p.y, 2, 0, 7); g.fill(); });
        g.font = "24px system-ui"; g.textAlign = "center";
        fish.forEach(function (f) { g.save(); g.translate(f.x, f.y + 8); if (f.dir > 0 && f.k.speed) g.scale(-1, 1); g.fillText(f.k.icon, 0, 0); g.restore(); });
        boats.forEach(function (b) {
          var by = SEA - 6 + Math.sin(t * 1.5 + b.i) * 2;
          g.fillStyle = "#8b4a2b"; g.beginPath(); g.moveTo(b.bx - 40, by - 10); g.lineTo(b.bx + 40, by - 10); g.lineTo(b.bx + 28, by + 8); g.lineTo(b.bx - 28, by + 8); g.fill();
          g.fillStyle = b.color; g.fillRect(b.bx - 40, by - 14, 80, 5);
          g.fillStyle = b.color; g.beginPath(); g.arc(b.bx - 6, by - 26, 8, 0, 7); g.fill(); g.fillRect(b.bx - 12, by - 20, 12, 12);
          var tipx = b.bx + 30, tipy = by - 46;
          g.strokeStyle = "#5b3a1e"; g.lineWidth = 3; g.beginPath(); g.moveTo(b.bx, by - 18); g.lineTo(tipx, tipy); g.stroke();
          var col = b.st === "reel" ? (b.tension > 0.75 ? "#ff3b3b" : b.tension > 0.45 ? "#ffd400" : "#fff") : "#fff";
          g.strokeStyle = col; g.lineWidth = 1.5; g.beginPath(); g.moveTo(tipx, tipy); g.lineTo(b.hx, b.hy); g.stroke();
          g.strokeStyle = "#ddd"; g.lineWidth = 2; g.beginPath(); g.arc(b.hx, b.hy + 4, 4, 0, 3.4); g.stroke();
          if (b.st === "wait") { g.strokeStyle = b.color; g.globalAlpha = 0.6; g.setLineDash([3, 4]); g.beginPath(); g.arc(b.tx, b.ty, 10, 0, 7); g.stroke(); g.setLineDash([]); g.globalAlpha = 1; }
          if (b.st === "bite") { g.fillStyle = "#ffd400"; g.font = "bold 20px system-ui"; g.fillText(api.t("KIMBA! Spausk!", "BITE! Tap now!"), b.hx, b.hy - 18); g.font = "24px system-ui"; }
          if (b.st === "reel") {
            g.fillStyle = "rgba(0,0,0,.5)"; g.fillRect(b.bx - 50, by - 70, 100, 10);
            g.fillStyle = col; g.fillRect(b.bx - 50, by - 70, 100 * Math.min(1, b.tension), 10);
            g.fillStyle = "#fff"; g.font = "bold 12px system-ui"; g.fillText(api.t("laikyk — suk", "hold — reel"), b.bx, by - 76); g.font = "24px system-ui";
          }
          if (b.st === "idle" && !b.show) { g.fillStyle = "#fff"; g.font = "bold 13px system-ui"; g.fillText(api.t("Mesk!", "Cast!"), b.bx, by - 58); g.font = "24px system-ui"; }
          if (b.show) { g.fillStyle = "#fff"; g.font = "bold 16px system-ui"; g.fillText(b.show.text, b.bx, by - 62); g.font = "24px system-ui"; }
        });
        var top = window.Ponas ? 74 : 6;
        g.font = "bold 15px system-ui";
        boats.forEach(function (b, k) { g.textAlign = k ? "right" : "left"; g.fillStyle = "#06324f"; g.fillText(b.name.slice(0, 10) + ": " + b.score + " " + b.caught.slice(-5).join(""), k ? W - 10 : 10, top + 16); });
        g.textAlign = "center"; if (time != null) { g.fillStyle = "#06324f"; g.fillText("⏱ " + Math.max(0, Math.ceil(time)), W / 2, top + 16); }
        if (over) { g.fillStyle = "rgba(0,0,0,.6)"; g.fillRect(0, 0, W, H); var best = boats.slice().sort(function (a, b) { return b.score - a.score; }); g.fillStyle = "#fff"; g.font = "bold 28px system-ui"; g.fillText(boats.length > 1 ? (best[0].score === best[1].score ? api.t("Lygiosios!", "A draw!") : "🏆 " + best[0].name + " · " + best[0].score) : "🎣 " + best[0].score + api.t(" taškų", " points"), W / 2, H / 2); g.font = "16px system-ui"; g.fillText(api.t("A — į meniu", "A — back to menu"), W / 2, H / 2 + 34); }
        g.textAlign = "left";
      }
      return { update: update, draw: draw };
    },
  });
})();
