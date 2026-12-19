/* Disko Christmas modes: a tree whose lights dance, a snowman built by claps, Santa's presents. */
(function () {
  'use strict';
  var D = window.Disko, S = window.DiskoSound;
  var TAU = Math.PI * 2;
  var BULB = ['#FF1744', '#FFD600', '#2979FF', '#FF4081', '#FFFFFF', '#00E676'];

  // 10. Eglutė — Christmas tree: every light listens to its own pitch, the star shines on the beat.
  (function () {
    var tree, bulbs, snow, flash = 0, tx, ty, tw, th;
    function layout() {
      th = D.PH * (D.portrait ? 0.62 : 0.86); tw = th * 0.78; tx = D.W / 2; ty = D.T + (D.PH - th) / 2 + 8;
      tree = D.sprite(tw, th, function (g, w, h) {
        g.fillStyle = '#6D4C41'; g.fillRect(w * 0.43, h * 0.86, w * 0.14, h * 0.14);
        var tiers = [[0.08, 0.42, 0.55], [0.26, 0.65, 0.78], [0.45, 0.88, 1.0]];
        tiers.forEach(function (t, i) {
          g.fillStyle = ['#2E7D32', '#388E3C', '#43A047'][i];
          g.beginPath(); g.moveTo(w / 2, h * t[0]); g.lineTo(w / 2 - w * t[2] / 2, h * t[1]); g.lineTo(w / 2 + w * t[2] / 2, h * t[1]); g.fill();
        });
      });
      bulbs = [];
      var rowsY = [0.3, 0.38, 0.52, 0.6, 0.73, 0.82], k = 0;
      rowsY.forEach(function (fy, r) {
        var half = (0.12 + fy * 0.42) * tw, n = 3 + r;
        for (var i = 0; i < n; i++) {
          bulbs.push({ x: tx - half + (2 * half) * (i + 0.5) / n, y: ty + th * fy, band: (k * 5) % 16, c: BULB[k % BULB.length] });
          k++;
        }
      });
    }
    D.add({
      id: 'egle', icon: '🎄', color: '#2E7D32', xmas: true,
      enter: function () { layout(); snow = D.makeSnow(50); },
      resize: layout,
      frame: function (g, dt, t) {
        if (S.beat) flash = 1; flash *= 0.9;
        g.fillStyle = '#0A1A3A'; g.fillRect(0, 0, D.W, D.H);
        g.fillStyle = '#E3F2FD'; g.fillRect(0, D.H - 26, D.W, 26);
        g.drawImage(tree, tx - tw / 2, ty, tw, th);
        var r = Math.max(5, tw * 0.03);
        for (var i = 0; i < bulbs.length; i++) {
          var b = bulbs[i], v = S.bands[b.band];
          if (v > 0.45) { g.globalAlpha = (v - 0.45) * 0.9; D.circle(g, b.x, b.y, r * 2.6, b.c); }
          g.globalAlpha = 0.25 + v * 0.75; D.circle(g, b.x, b.y, r, b.c);
        }
        g.globalAlpha = 1;
        var sr = tw * 0.09 * (1 + flash * 0.35);
        if (flash > 0.1) { g.globalAlpha = flash * 0.5; D.circle(g, tx, ty + th * 0.07, sr * 2, '#FFF59D'); g.globalAlpha = 1; }
        D.star5(g, tx, ty + th * 0.07, sr, '#FFD600');
        D.drawSnow(g, snow, dt, S.level * 0.3, t);
      }
    });
  })();

  // 11. Senis besmegenis — every clap adds a part to the snowman: balls, eyes, nose, smile, hat, scarf, buttons.
  (function () {
    var STEPS = 9, step = 0, popT = 0, done = 0, snow, idle = 0;
    D.add({
      id: 'senis', icon: '⛄', color: '#29B6F6', xmas: true, game: true,
      enter: function () { step = 0; done = 0; snow = D.makeSnow(40); idle = 0; },
      clap: function () {
        idle = 0;
        if (done > 0 || step >= STEPS) return;
        step++; popT = 0; D.sfx.pop(step);
        if (step === STEPS) { done = 2.8; D.addStar(D.W / 2, D.T + D.PH * 0.3); }
      },
      frame: function (g, dt, t) {
        popT += dt; idle += dt;
        if (done > 0) { done -= dt; if (done <= 0) { step = 0; idle = 0; } }
        g.fillStyle = '#1A237E'; g.fillRect(0, 0, D.W, D.H);
        var gy = D.H - (D.portrait ? 90 : 24);
        g.fillStyle = '#ECEFF1'; g.beginPath(); g.ellipse(D.W / 2, gy + 40, D.W * 0.7, 60, 0, 0, TAU); g.fill();
        g.fillRect(0, gy + 30, D.W, D.H);
        var s = Math.min(D.PH * 0.9, D.W * 0.9) / 300, cx = D.W / 2;
        function pop(n) { return step === n ? Math.min(1, popT * 5) * (1 + Math.max(0, 0.25 - popT) ) : 1; }
        var r1 = 52 * s, r2 = 40 * s, r3 = 30 * s;
        var y1 = gy - r1 * 0.9, y2 = y1 - r1 * 0.8 - r2 * 0.8, y3 = y2 - r2 * 0.8 - r3 * 0.85;
        if (step >= 1) D.circle(g, cx, y1, r1 * pop(1), '#FAFAFA');
        if (step >= 2) D.circle(g, cx, y2, r2 * pop(2), '#F5F5F5');
        if (step >= 3) D.circle(g, cx, y3, r3 * pop(3), '#FFFFFF');
        if (step >= 4) { var e = pop(4); D.circle(g, cx - 10 * s, y3 - 6 * s, 4.5 * s * e, '#212121'); D.circle(g, cx + 10 * s, y3 - 6 * s, 4.5 * s * e, '#212121'); }
        if (step >= 5) { var n = pop(5); g.fillStyle = '#FF6D00'; g.beginPath(); g.moveTo(cx, y3 - 1 * s); g.lineTo(cx + 26 * s * n, y3 + 3 * s); g.lineTo(cx, y3 + 6 * s); g.fill(); }
        if (step >= 6) { g.strokeStyle = '#212121'; g.lineWidth = 3 * s; g.beginPath(); g.arc(cx, y3 + 6 * s, 11 * s * pop(6), 0.4, Math.PI - 0.4); g.stroke(); }
        if (step >= 7) { var h = pop(7); g.fillStyle = '#263238'; g.fillRect(cx - 30 * s * h, y3 - r3 * 0.75, 60 * s * h, 7 * s); g.fillRect(cx - 19 * s * h, y3 - r3 * 0.75 - 32 * s * h, 38 * s * h, 34 * s * h); g.fillStyle = '#D50000'; g.fillRect(cx - 19 * s * h, y3 - r3 * 0.75 - 8 * s * h, 38 * s * h, 7 * s * h); }
        if (step >= 8) { var sc = pop(8); g.fillStyle = '#D50000'; D.rr(g, cx - r2 * 0.75 * sc, y2 - r2 * 0.95, r2 * 1.5 * sc, 11 * s, 5 * s); g.fill(); g.fillRect(cx + 10 * s, y2 - r2 * 0.95, 11 * s, 34 * s * sc); }
        if (step >= 9) { var b = pop(9); for (var i = 0; i < 3; i++) D.circle(g, cx, y2 - 8 * s + i * 15 * s, 4.5 * s * b, '#212121'); }
        // arms appear with the middle ball
        if (step >= 2) {
          g.strokeStyle = '#5D4037'; g.lineWidth = 4 * s; g.lineCap = 'round';
          var wave = done > 0 ? Math.sin(t * 10) * 0.4 : 0;
          g.beginPath(); g.moveTo(cx - r2 * 0.9, y2); g.lineTo(cx - r2 * 2, y2 - 22 * s - wave * 30 * s); g.stroke();
          g.beginPath(); g.moveTo(cx + r2 * 0.9, y2); g.lineTo(cx + r2 * 2, y2 - 22 * s + wave * 30 * s); g.stroke();
        }
        // progress: snowflake dots for each part
        for (var k = 0; k < STEPS; k++) D.circle(g, D.W / 2 + (k - 4) * 18, D.T + 10, 5, k < step ? '#FFFFFF' : 'rgba(255,255,255,.25)');
        D.drawSnow(g, snow, dt, 0, t);
        if (idle > 8 && done <= 0) D.cue(cx + r1 * 1.6, y2); else D.cue();
      },
      leave: function () { D.cue(); }
    });
  })();

  // 12. Rogės — Santa flies over the houses; a sound above the line on the side bar drops a present
  //     (or a tap). Santa carries 3 presents; a used one comes back after a moment. Chimney = a star.
  (function () {
    var sx, sy, vx, gifts, houses, snow, bob = 0, roofY, hw;
    var MAXG = 3, RELOAD = 1.8, ammo, reload, clock, lastDrop, armed, shakeT, emptyAt, popAt;
    function layout() {
      var n = D.portrait ? 2 : 3, W = D.W - 56;   // the right edge belongs to the sound bar
      hw = Math.min(W / (n + 1.2), D.PH * 0.42);
      roofY = D.H - (D.portrait ? 96 : 8) - hw * 0.95;
      houses = [];
      for (var i = 0; i < n; i++) houses.push({ x: W * (i + 0.5) / n, lit: 0, c: ['#8D6E63', '#A1887F', '#795548'][i % 3] });
      sy = D.T + D.PH * 0.18; vx = D.W * 0.17;
    }
    function chim(h) { return { x: h.x + hw * 0.18, w: hw * 0.2, y: roofY - hw * 0.12 }; }
    function drawHouse(g, h) {
      var x = h.x - hw / 2, top = roofY + hw * 0.35, c = chim(h);
      g.fillStyle = '#B71C1C'; g.fillRect(c.x - c.w / 2, c.y, c.w, hw * 0.4);
      g.fillStyle = '#FFFFFF'; g.fillRect(c.x - c.w / 2 - 3, c.y - 6, c.w + 6, 8);
      g.fillStyle = h.c; g.fillRect(x + hw * 0.08, top, hw * 0.84, D.H - top);
      g.fillStyle = '#4E342E'; g.beginPath(); g.moveTo(x - 6, top + 4); g.lineTo(h.x, roofY); g.lineTo(x + hw + 6, top + 4); g.fill();
      g.fillStyle = '#FFFFFF'; g.beginPath(); g.moveTo(x - 6, top + 4); g.lineTo(h.x, roofY); g.lineTo(x + hw + 6, top + 4); g.lineTo(h.x, roofY + 10); g.fill();
      g.fillStyle = h.lit > 0 ? '#FFEB3B' : '#FFE08255';
      g.fillRect(h.x - hw * 0.28, top + hw * 0.18, hw * 0.2, hw * 0.2);
      g.fillRect(h.x + hw * 0.08, top + hw * 0.18, hw * 0.2, hw * 0.2);
      g.fillStyle = '#3E2723'; g.fillRect(h.x - hw * 0.08, D.H - hw * 0.3, hw * 0.16, hw * 0.3);
    }
    function drawGift(g, x, y, sz, c) {
      g.fillStyle = c; g.fillRect(x - sz / 2, y - sz / 2, sz, sz);
      g.fillStyle = '#fff'; g.fillRect(x - sz * 0.1, y - sz / 2, sz * 0.2, sz); g.fillRect(x - sz / 2, y - sz * 0.1, sz, sz * 0.2);
    }
    function drop() {
      if (sx < 0 || sx > D.W - 40) return;
      if (ammo <= 0) { shakeT = 0.35; if (clock - emptyAt > 0.6) { emptyAt = clock; D.sfx.empty(); } return; }
      if (clock - lastDrop < 0.12) return;
      lastDrop = clock;
      gifts.push({ x: sx, y: sy + 10, vx: vx, vy: 0, c: GIFT[(ammo - 1) % GIFT.length], land: 0 });
      ammo--;
      D.sfx.drop(); D.meter.hit();
    }
    function drawSleigh(g, x, y, s) {
      // reindeer
      g.fillStyle = '#8D6E63'; g.beginPath(); g.ellipse(x + 62 * s, y + 2 * s, 18 * s, 9 * s, 0, 0, TAU); g.fill();
      D.circle(g, x + 80 * s, y - 10 * s, 7 * s, '#8D6E63');
      D.circle(g, x + 86 * s, y - 9 * s, 3 * s, '#FF1744');
      g.strokeStyle = '#5D4037'; g.lineWidth = 2.5 * s;
      g.beginPath(); g.moveTo(x + 76 * s, y - 16 * s); g.lineTo(x + 72 * s, y - 26 * s); g.moveTo(x + 79 * s, y - 16 * s); g.lineTo(x + 84 * s, y - 26 * s); g.stroke();
      g.beginPath(); for (var l = 0; l < 2; l++) { g.moveTo(x + (52 + l * 16) * s, y + 8 * s); g.lineTo(x + (50 + l * 16) * s, y + 20 * s); } g.stroke();
      g.strokeStyle = '#FFD600'; g.lineWidth = 1.5 * s; g.beginPath(); g.moveTo(x + 22 * s, y); g.lineTo(x + 50 * s, y); g.stroke();
      // Santa
      D.circle(g, x + 2 * s, y - 14 * s, 13 * s, '#D50000');
      D.circle(g, x + 4 * s, y - 30 * s, 9 * s, '#FFCCBC');
      D.circle(g, x + 5 * s, y - 24 * s, 7 * s, '#FFFFFF');
      g.fillStyle = '#D50000'; g.beginPath(); g.moveTo(x - 6 * s, y - 34 * s); g.lineTo(x + 14 * s, y - 36 * s); g.lineTo(x - 10 * s, y - 50 * s); g.fill();
      D.circle(g, x - 10 * s, y - 50 * s, 3.5 * s, '#fff');
      // sleigh
      g.fillStyle = '#C62828'; D.rr(g, x - 24 * s, y - 8 * s, 48 * s, 18 * s, 6 * s); g.fill();
      g.strokeStyle = '#FFD600'; g.lineWidth = 3 * s;
      g.beginPath(); g.moveTo(x - 26 * s, y + 16 * s); g.lineTo(x + 26 * s, y + 16 * s); g.quadraticCurveTo(x + 34 * s, y + 16 * s, x + 32 * s, y + 6 * s); g.stroke();
    }
    var GIFT = ['#FF4081', '#00E5FF', '#76FF03', '#FFC400', '#E040FB'];
    D.add({
      id: 'roges', icon: '🎅', color: '#D32F2F', xmas: true, game: true, meterIcon: '🎁',
      enter: function () {
        layout(); sx = -60; gifts = []; snow = D.makeSnow(40);
        ammo = MAXG; reload = 0; clock = 0; lastDrop = -1; armed = false; shakeT = 0; emptyAt = -1; popAt = [-9, -9, -9];
      },
      resize: layout,
      down: drop,          // a tap drops one too (works without a microphone)
      // no clap(): the line on the sound bar decides, so what he sees is what happens
      frame: function (g, dt, t) {
        clock += dt;
        // sound above the line → one present; it must get quiet again before the next one
        if (S.deafNow || S.mic !== 'on') armed = false;
        else if (!armed && S.meter < S.line * 0.6) armed = true;
        else if (armed && S.meter >= S.line) { armed = false; drop(); }
        if (ammo < MAXG) { reload += dt; if (reload >= RELOAD) { reload = 0; popAt[ammo] = clock; ammo++; } } else reload = 0;
        shakeT = Math.max(0, shakeT - dt);
        var s = Math.min(1.2, Math.min(D.W, D.H) / 375 * 0.95);
        sx += vx * dt; if (sx > D.W + 120 * s) sx = -110 * s;
        bob = Math.sin(t * 2.5) * 6;
        g.fillStyle = '#0D1440'; g.fillRect(0, 0, D.W, D.H);
        D.circle(g, D.W * 0.12, D.T + 30, 20, '#FFF9C4');
        houses.forEach(function (h) { h.lit = Math.max(0, h.lit - dt); drawHouse(g, h); });
        g.fillStyle = '#ECEFF1'; g.fillRect(0, D.H - 10, D.W, 10);
        // falling presents
        var gs = 16 * s, fallT = Math.sqrt(2 * (roofY - sy) / 700), cueOn = false;
        for (var i = gifts.length - 1; i >= 0; i--) {
          var p = gifts[i];
          if (p.land > 0) { p.land -= dt; if (p.land <= 0) { gifts.splice(i, 1); continue; } }
          else {
            p.vy += 700 * dt; p.y += p.vy * dt; p.x += p.vx * dt * 0.6;
            for (var k = 0; k < houses.length; k++) {
              var c = chim(houses[k]);
              if (p.y >= c.y && p.y - p.vy * dt < c.y && Math.abs(p.x - c.x) < c.w / 2 + gs * 0.6) {
                houses[k].lit = 3; D.burst(c.x, c.y, 14, ['#FFFFFF', '#FFD600', p.c]); D.sfx.bell(); D.addStar();
                gifts.splice(i, 1); p = null; break;
              }
            }
            if (!p) continue;
            if (p.y > D.H - 10 - gs / 2) { p.y = D.H - 10 - gs / 2; p.land = 0.8; }
          }
          g.fillStyle = p.c; g.fillRect(p.x - gs / 2, p.y - gs / 2, gs, gs);
          g.fillStyle = '#fff'; g.fillRect(p.x - 2, p.y - gs / 2, 4, gs); g.fillRect(p.x - gs / 2, p.y - 2, gs, 4);
        }
        // hint: a clap now would land in a chimney
        var landX = sx + vx * 0.35 + vx * 0.6 * fallT; // ~0.35 s for the child to react
        houses.forEach(function (h) { var c = chim(h); if (Math.abs(landX - c.x) < c.w / 2 + gs * 0.5) cueOn = true; });
        drawSleigh(g, sx, sy + bob, s);
        // the three presents at the top: full = ready, filling up = coming back
        var hs = 30, gap = 12, hx0 = (D.W - MAXG * hs - (MAXG - 1) * gap) / 2 + hs / 2, hy = D.T + 24;
        var shake = shakeT > 0 ? Math.sin(clock * 60) * 6 : 0;
        for (var a = 0; a < MAXG; a++) {
          var ax = hx0 + a * (hs + gap) + shake, c = GIFT[a % GIFT.length];
          var pz = Math.max(0, 0.3 - (clock - popAt[a])) * 1.5;
          D.rr(g, ax - hs / 2 - 4, hy - hs / 2 - 4, hs + 8, hs + 8, 8); g.fillStyle = 'rgba(255,255,255,.14)'; g.fill();
          if (a < ammo) drawGift(g, ax, hy, hs * (1 + pz), c);
          else if (a === ammo) {
            var f = reload / RELOAD;
            g.globalAlpha = 0.45; g.fillStyle = c; g.fillRect(ax - hs / 2, hy + hs / 2 - hs * f, hs, hs * f); g.globalAlpha = 1;
          }
        }
        if (cueOn && ammo > 0) D.cue(sx, sy + bob + 70 * s); else D.cue();
        D.drawSnow(g, snow, dt, 0.05, t);
      },
      leave: function () { D.cue(); }
    });
  })();
})();
