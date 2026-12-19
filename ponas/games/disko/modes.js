/* Disko modes: from simple colour lights to sound-controlled games. */
(function () {
  'use strict';
  var D = window.Disko, S = window.DiskoSound, M = window.DiskoMusic, P = window.Ponas;
  var TAU = Math.PI * 2;

  // 1. Spalvos — the whole screen glows with the sound, colours jump on every beat.
  (function () {
    var hue = 0, pulse = 0;
    D.add({
      id: 'spalvos', icon: '🌈', color: '#FF4081',
      enter: function () { hue = Math.random() * 360; },
      frame: function (g, dt) {
        if (S.beat) { hue += 70; pulse = 1; }
        hue += dt * 25; pulse *= 0.88;
        g.fillStyle = D.hsl(hue, 85, 8 + S.level * 42); g.fillRect(0, 0, D.W, D.H);
        var cx = D.W / 2, cy = D.T + D.PH / 2, R = Math.min(D.W, D.PH) * 0.5;
        D.circle(g, cx, cy, R * (0.55 + S.bass * 0.45 + pulse * 0.1), D.hsl(hue + 120, 90, 55, 0.85));
        D.circle(g, cx, cy, R * (0.35 + S.mid * 0.35), D.hsl(hue + 240, 90, 60, 0.9));
        D.circle(g, cx, cy, R * (0.12 + S.high * 0.25), D.hsl(hue + 60, 100, 75, 1));
      }
    });
  })();

  // 2. Lempos — the LED equalizer from the supermarket: green, yellow, red lights and falling peaks.
  (function () {
    var disp = new Float32Array(16), peak = new Float32Array(16);
    D.add({
      id: 'lempos', icon: 'eq', color: '#00C853',
      enter: function () { disp.fill(0); peak.fill(0); },
      frame: function (g, dt) {
        g.fillStyle = '#05050C'; g.fillRect(0, 0, D.W, D.H);
        var cols = D.portrait ? 10 : 16, rows = D.portrait ? 18 : 12;
        var x0 = 14, y0 = D.T + 4, w = D.W - 28, h = D.PH - (D.portrait ? 100 : 14);
        if (!D.portrait) { x0 = 96; w = D.W - 192; }
        var cw = w / cols, ch = h / rows, gap = Math.max(2, cw * 0.14);
        var paths = [[], [], [], []]; // dim, green, yellow, red
        for (var c = 0; c < cols; c++) {
          var b = Math.floor(c * 16 / cols), v = S.bands[b];
          disp[c] = Math.max(v, disp[c] - dt * 1.6);
          peak[c] = Math.max(disp[c], peak[c] - dt * 0.45);
          var lit = Math.round(disp[c] * rows), pk = Math.min(rows - 1, Math.round(peak[c] * rows));
          for (var r = 0; r < rows; r++) {
            var f = r / rows, k = r < lit ? (f < 0.6 ? 1 : f < 0.85 ? 2 : 3) : 0;
            if (r === pk && pk > 0) k = f < 0.6 ? 1 : f < 0.85 ? 2 : 3;
            paths[k].push(x0 + c * cw + gap / 2, y0 + h - (r + 1) * ch + gap / 2);
          }
        }
        var colors = ['#1A1A2E', '#00E676', '#FFEA00', '#FF1744'];
        for (var k2 = 0; k2 < 4; k2++) {
          var a = paths[k2]; g.fillStyle = colors[k2]; g.beginPath();
          for (var i = 0; i < a.length; i += 2) g.rect(a[i], a[i + 1], cw - gap, ch - gap);
          g.fill();
        }
      }
    });
  })();

  // 3. Gėlė — a sound flower: petals grow with each pitch, it spins faster when it's loud.
  (function () {
    var rot = 0, hue = 0;
    D.add({
      id: 'gele', icon: '🌸', color: '#E040FB',
      frame: function (g, dt) {
        g.fillStyle = 'rgba(16,6,40,.45)'; g.fillRect(0, 0, D.W, D.H);
        rot += dt * (0.25 + S.level * 1.5); hue += dt * 30 + (S.beat ? 40 : 0);
        var cx = D.W / 2, cy = D.T + D.PH / 2, R = Math.min(D.W, D.PH) * 0.15, n = 32;
        g.lineCap = 'round'; g.lineWidth = Math.max(4, TAU * R / n * 0.7);
        for (var i = 0; i < n; i++) {
          var v = S.bands[i < 16 ? i : 31 - i], a = rot + i * TAU / n, L = R * (1.1 + v * 2.1);
          g.strokeStyle = D.hsl(hue + i * 360 / n, 95, 50 + v * 20);
          g.beginPath();
          g.moveTo(cx + Math.cos(a) * R, cy + Math.sin(a) * R);
          g.lineTo(cx + Math.cos(a) * L, cy + Math.sin(a) * L);
          g.stroke();
        }
        D.circle(g, cx, cy, R * (0.85 + S.bass * 0.35), D.hsl(hue + 180, 100, 60));
        D.circle(g, cx, cy, R * 0.45, '#FFF59D');
      }
    });
  })();

  // 4. Disko — disco ball, coloured light beams and a dance floor that changes on every beat.
  (function () {
    var spin = 0, flash = 0, tiles = [], ball = null, ballR = 0;
    function shuffle() { for (var i = 0; i < 24; i++) tiles[i] = Math.random() < 0.45 ? (Math.random() * 6) | 0 : -1; }
    function makeBall() {
      ballR = Math.min(D.W, D.PH) * 0.13;
      ball = D.sprite(ballR * 2 + 4, ballR * 2 + 4, function (g, w) {
        var r = ballR, c = w / 2;
        g.save(); g.beginPath(); g.arc(c, c, r, 0, TAU); g.clip();
        g.fillStyle = '#9FA8DA'; g.fillRect(0, 0, w, w);
        var s = r / 4.5;
        for (var y = c - r; y < c + r; y += s) for (var x = c - r; x < c + r; x += s) {
          var l = 55 + Math.random() * 40 - Math.hypot(x - c + r * 0.3, y - c + r * 0.3) / r * 30;
          g.fillStyle = 'hsl(230,20%,' + l + '%)'; g.fillRect(x + 1, y + 1, s - 2, s - 2);
        }
        g.restore();
      });
    }
    D.add({
      id: 'disko', icon: '🪩', color: '#651FFF',
      enter: function () { shuffle(); makeBall(); },
      resize: makeBall,
      frame: function (g, dt) {
        if (S.beat) { flash = 1; shuffle(); }
        flash *= 0.85; spin += dt * (0.4 + S.level * 1.2);
        g.fillStyle = '#0B0620'; g.fillRect(0, 0, D.W, D.H);
        var bx = D.W / 2, by = D.T + ballR + 6;
        // beams
        for (var i = 0; i < 6; i++) {
          var a = spin + i * TAU / 6, len = Math.max(D.W, D.H);
          g.fillStyle = D.hsl(i * 60 + spin * 40, 100, 60, 0.12 + S.level * 0.22);
          g.beginPath(); g.moveTo(bx, by);
          g.lineTo(bx + Math.cos(a - 0.12) * len, by + Math.sin(a - 0.12) * len);
          g.lineTo(bx + Math.cos(a + 0.12) * len, by + Math.sin(a + 0.12) * len);
          g.fill();
        }
        // dance floor
        var cols = D.portrait ? 4 : 8, rows = 24 / cols, fy = D.T + D.PH * 0.55, fh = D.H - fy, fw = D.W;
        var tw = fw / cols, th = fh / rows;
        for (var k = 0; k < 24; k++) {
          var c = k % cols, r = (k / cols) | 0, on = tiles[k];
          g.fillStyle = on >= 0 ? D.PARTY[on] : '#1D1240';
          g.globalAlpha = on >= 0 ? 0.55 + 0.45 * flash : 1;
          g.fillRect(c * tw + 2, fy + r * th + 2, tw - 4, th - 4);
        }
        g.globalAlpha = 1;
        g.drawImage(ball, bx - ball.width / D.q / 2, by - ball.height / D.q / 2, ball.width / D.q, ball.height / D.q);
        // sparkles on the ball
        for (var s = 0; s < 4; s++) {
          var sa = spin * 2 + s * 1.7;
          D.star5(g, bx + Math.cos(sa) * ballR * 0.6, by + Math.sin(sa * 1.3) * ballR * 0.6, 4 + S.high * 8, '#fff');
        }
        if (flash > 0.05) { g.fillStyle = 'rgba(255,255,255,' + (flash * 0.12) + ')'; g.fillRect(0, 0, D.W, D.H); }
      }
    });
  })();

  // 5. Šokėjas — a robot that dances to the beat: a new move on every kick, bigger moves when it's loud.
  (function () {
    // arm angle from horizontal, outwards: -1.5 straight up, 0 sideways, 1.2 down
    var POSES = [[-1.3, -0.2], [-0.2, -1.3], [-1.3, -1.3], [0.9, 0.9], [-0.6, 0.8], [0.8, -0.6], [-1.5, 0.3], [0, 0]];
    var pose = 0, la = 1, ra = 1, notes = [], hue = 200, legs = 0;
    D.add({
      id: 'sokejas', icon: '🤖', color: '#00B0FF',
      enter: function () { notes = []; },
      frame: function (g, dt, t) {
        if (S.beat) { pose = (pose + 1 + ((Math.random() * 3) | 0)) % POSES.length; hue += 50; legs = 1 - legs; }
        var p = POSES[pose], k = Math.min(1, dt * 14);
        la += (p[0] - la) * k; ra += (p[1] - ra) * k;
        g.fillStyle = '#140A33'; g.fillRect(0, 0, D.W, D.H);
        // spotlights
        D.circle(g, D.W * 0.5, D.H - 30, Math.min(D.W, D.PH) * (0.35 + S.bass * 0.15), D.hsl(hue, 90, 50, 0.35));
        var s = Math.min(D.W * 0.8, D.PH) / 300;
        var bounce = Math.sin(S.phase * Math.PI) * (8 + S.level * 18) * s;
        var cx = D.W / 2, base = D.H - (D.portrait ? 110 : 20), hip = base - 70 * s;
        var by = hip - 80 * s + bounce * 0.3, sh = by + 14 * s;
        g.lineCap = 'round';
        // legs
        g.strokeStyle = '#90A4AE'; g.lineWidth = 14 * s;
        var spread = legs ? 30 : 18;
        g.beginPath(); g.moveTo(cx - 14 * s, hip + bounce * 0.3); g.lineTo(cx - spread * s, base); g.stroke();
        g.beginPath(); g.moveTo(cx + 14 * s, hip + bounce * 0.3); g.lineTo(cx + (48 - spread) * s, base); g.stroke();
        // arms (shoulder → hand)
        g.lineWidth = 12 * s; g.strokeStyle = '#B0BEC5';
        var ax = 40 * s, al = 70 * s * (0.85 + S.level * 0.3);
        var lx = cx - ax - Math.cos(la) * al, ly = sh + Math.sin(la) * al;
        var rx = cx + ax + Math.cos(ra) * al, ry = sh + Math.sin(ra) * al;
        g.beginPath(); g.moveTo(cx - ax, sh); g.lineTo(lx, ly); g.stroke();
        g.beginPath(); g.moveTo(cx + ax, sh); g.lineTo(rx, ry); g.stroke();
        D.circle(g, lx, ly, 10 * s, '#FFC400');
        D.circle(g, rx, ry, 10 * s, '#FFC400');
        // body
        D.rr(g, cx - 45 * s, by, 90 * s, 85 * s, 16 * s); g.fillStyle = D.hsl(hue, 70, 55); g.fill();
        D.rr(g, cx - 22 * s, by + 22 * s, 44 * s, 36 * s, 8 * s); g.fillStyle = '#263238'; g.fill();
        for (var i = 0; i < 4; i++) { // little equalizer on the chest
          var v = S.bands[i * 4 + 1];
          g.fillStyle = D.PARTY[i]; g.fillRect(cx - 18 * s + i * 9.5 * s, by + 54 * s - v * 30 * s, 7 * s, v * 30 * s);
        }
        // head
        var hy = by - 62 * s + bounce * 0.15, tilt = Math.sin(S.phase * TAU) * 0.12;
        g.save(); g.translate(cx, hy + 28 * s); g.rotate(tilt);
        D.rr(g, -36 * s, -30 * s, 72 * s, 56 * s, 14 * s); g.fillStyle = '#CFD8DC'; g.fill();
        var blink = (t % 3.5) < 0.12;
        D.circle(g, -15 * s, -6 * s, blink ? 2 * s : 9 * s, '#00E5FF');
        D.circle(g, 15 * s, -6 * s, blink ? 2 * s : 9 * s, '#00E5FF');
        g.strokeStyle = '#37474F'; g.lineWidth = 4 * s;
        g.beginPath(); g.arc(0, 8 * s, 12 * s, 0.2, Math.PI - 0.2); g.stroke();
        g.lineWidth = 4 * s; g.beginPath(); g.moveTo(0, -30 * s); g.lineTo(0, -46 * s); g.stroke();
        D.circle(g, 0, -50 * s, 7 * s, S.phase < 0.25 ? '#FF1744' : '#880E4F');
        g.restore();
        // notes float up when it's loud
        if (S.level > 0.5 && notes.length < 12 && Math.random() < 0.15) notes.push({ x: D.rand(0.1, 0.9) * D.W, y: D.H - 40, c: D.PARTY[(Math.random() * 6) | 0] });
        g.font = Math.round(30 * s) + 'px sans-serif'; g.textAlign = 'center';
        for (var n = notes.length - 1; n >= 0; n--) {
          var no = notes[n]; no.y -= dt * 60; if (no.y < D.T) { notes.splice(n, 1); continue; }
          g.fillStyle = no.c; g.fillText('♪', no.x + Math.sin(no.y / 20) * 8, no.y);
        }
      }
    });
  })();

  // 6. Gyvatė — snake: every clap turns it (clockwise). Eat apples; bumping into itself only makes it shorter.
  (function () {
    var cols, rows, cell, ox, oy, snake, dir, turns, apple, acc, grow, bg;
    var DX = [1, 0, -1, 0], DY = [0, 1, 0, -1];
    function layout() {
      var areaH = D.PH - 6;
      cell = Math.floor(Math.min(D.W / (D.portrait ? 9 : 16), areaH / (D.portrait ? 14 : 8)));
      cols = Math.floor(D.W / cell); rows = Math.floor(areaH / cell);
      ox = (D.W - cols * cell) / 2; oy = D.T + (areaH - rows * cell) / 2;
      bg = D.sprite(D.W, D.H, function (g) {
        g.fillStyle = '#1B5E20'; g.fillRect(0, 0, D.W, D.H);
        for (var y = 0; y < rows; y++) for (var x = 0; x < cols; x++) {
          g.fillStyle = (x + y) % 2 ? '#66BB6A' : '#5CB860'; g.fillRect(ox + x * cell, oy + y * cell, cell, cell);
        }
      });
    }
    function placeApple() {
      for (var tries = 0; tries < 200; tries++) {
        var a = { x: (Math.random() * cols) | 0, y: (Math.random() * rows) | 0 };
        if (!snake.some(function (s) { return s.x === a.x && s.y === a.y; })) { apple = a; return; }
      }
    }
    function reset() {
      layout();
      var cx = (cols / 2) | 0, cy = (rows / 2) | 0;
      snake = [{ x: cx, y: cy }, { x: cx - 1, y: cy }, { x: cx - 2, y: cy }];
      dir = 0; turns = 0; acc = 0; grow = 0; placeApple();
    }
    function stepSnake() {
      if (turns > 0) { dir = (dir + 1) % 4; turns--; }
      var h = snake[0], n = { x: (h.x + DX[dir] + cols) % cols, y: (h.y + DY[dir] + rows) % rows };
      for (var i = 0; i < snake.length - 1; i++) {
        if (snake[i].x === n.x && snake[i].y === n.y) { // bumped into itself: just get shorter
          snake.length = Math.max(3, i); D.sfx.oops(); break;
        }
      }
      snake.unshift(n);
      if (grow > 0) grow--; else snake.pop();
      if (n.x === apple.x && n.y === apple.y) {
        grow += 2; D.addStar(ox + (n.x + 0.5) * cell, oy + (n.y + 0.5) * cell); placeApple();
      }
    }
    D.add({
      id: 'gyvate', icon: '🐍', color: '#43A047', game: true,
      enter: reset, resize: reset,
      clap: function () { if (turns < 2) turns++; },
      frame: function (g, dt) {
        acc += dt;
        var speed = 0.5;
        while (acc > speed) { acc -= speed; stepSnake(); }
        g.drawImage(bg, 0, 0, D.W, D.H);
        // apple
        var ax = ox + (apple.x + 0.5) * cell, ay = oy + (apple.y + 0.5) * cell;
        D.circle(g, ax, ay + 1, cell * 0.38, '#E53935');
        g.fillStyle = '#2E7D32'; g.beginPath(); g.ellipse(ax + cell * 0.12, ay - cell * 0.36, cell * 0.14, cell * 0.07, -0.5, 0, TAU); g.fill();
        // snake, tail to head
        for (var i = snake.length - 1; i >= 0; i--) {
          var s = snake[i];
          D.rr(g, ox + s.x * cell + 2, oy + s.y * cell + 2, cell - 4, cell - 4, cell * 0.35);
          g.fillStyle = i === 0 ? '#FFB300' : (i % 2 ? '#FFCA28' : '#FFD54F'); g.fill();
        }
        var h = snake[0], hx = ox + (h.x + 0.5) * cell, hy = oy + (h.y + 0.5) * cell;
        var ex = DX[dir], ey = DY[dir];
        for (var e = -1; e <= 1; e += 2) {
          var px = hx + ex * cell * 0.15 - ey * e * cell * 0.2, py = hy + ey * cell * 0.15 + ex * e * cell * 0.2;
          D.circle(g, px, py, cell * 0.13, '#fff'); D.circle(g, px + ex * 2, py + ey * 2, cell * 0.06, '#000');
        }
        // where the next clap will point: a little arrow
        var nd = (dir + 1 + turns) % 4;
        g.fillStyle = 'rgba(255,255,255,.55)';
        var ax2 = hx + DX[nd] * cell * 0.9, ay2 = hy + DY[nd] * cell * 0.9;
        g.beginPath();
        g.moveTo(ax2 + DX[nd] * cell * 0.3, ay2 + DY[nd] * cell * 0.3);
        g.lineTo(ax2 - DY[nd] * cell * 0.22, ay2 + DX[nd] * cell * 0.22);
        g.lineTo(ax2 + DY[nd] * cell * 0.22, ay2 - DX[nd] * cell * 0.22);
        g.fill();
      }
    });
  })();

  // 7. Zuikis — clap or shout and the bunny jumps over bushes. Every bush cleared is a star.
  (function () {
    var y, vy, obs, next, ground, bx, bs, wobble, bg, clouds;
    function layout() {
      ground = D.T + D.PH * (D.portrait ? 0.72 : 0.8); bs = Math.min(D.PH * 0.16, D.W * 0.14); bx = D.W * 0.22;
      bg = D.sprite(D.W, D.H, function (g) {
        var gr = g.createLinearGradient(0, 0, 0, ground); gr.addColorStop(0, '#4FC3F7'); gr.addColorStop(1, '#E1F5FE');
        g.fillStyle = gr; g.fillRect(0, 0, D.W, ground);
        g.fillStyle = '#7CB342'; g.fillRect(0, ground, D.W, D.H - ground);
        g.fillStyle = '#8BC34A'; g.fillRect(0, ground, D.W, 8);
      });
    }
    function reset() { layout(); y = ground; vy = 0; obs = []; next = 1.5; wobble = 0; clouds = [0.2, 0.6, 0.9]; }
    function drawBunny(g, x, yy, s, squash) {
      g.save(); g.translate(x, yy); g.rotate(wobble * Math.sin(wobble * 30) * 0.3);
      g.fillStyle = '#F5F5F5';
      g.beginPath(); g.ellipse(-s * 0.18, -s * 1.05, s * 0.12, s * 0.38, -0.15, 0, TAU); g.fill();
      g.beginPath(); g.ellipse(s * 0.12, -s * 1.08, s * 0.12, s * 0.38, 0.15, 0, TAU); g.fill();
      g.fillStyle = '#F8BBD0';
      g.beginPath(); g.ellipse(s * 0.12, -s * 1.08, s * 0.05, s * 0.26, 0.15, 0, TAU); g.fill();
      g.fillStyle = '#F5F5F5';
      g.beginPath(); g.ellipse(0, -s * 0.38 * squash, s * 0.48, s * 0.4 * squash, 0, 0, TAU); g.fill();
      D.circle(g, s * 0.25, -s * 0.66, s * 0.3, '#FAFAFA');
      D.circle(g, s * 0.34, -s * 0.72, s * 0.06, '#212121');
      D.circle(g, s * 0.53, -s * 0.62, s * 0.05, '#F06292');
      D.circle(g, -s * 0.48, -s * 0.42, s * 0.12, '#fff');
      g.restore();
    }
    D.add({
      id: 'zuikis', icon: '🐰', color: '#26C6DA', game: true,
      enter: reset, resize: reset,
      clap: function () { if (y >= ground - 1) { vy = -Math.sqrt(2 * 1500 * bs * 1.9); D.sfx.hop(); } },
      frame: function (g, dt) {
        var speed = D.W * 0.3;
        vy += 1500 * dt; y = Math.min(ground, y + vy * dt); if (y >= ground) vy = 0;
        wobble = Math.max(0, wobble - dt);
        next -= dt;
        if (next <= 0) { obs.push({ x: D.W + 20, w: bs * D.rand(0.7, 1.0), h: bs * D.rand(0.55, 0.8), hit: false, done: false }); next = D.rand(2.4, 3.6); }
        g.drawImage(bg, 0, 0, D.W, D.H);
        for (var c = 0; c < clouds.length; c++) {
          clouds[c] -= dt * 0.03; if (clouds[c] < -0.2) clouds[c] = 1.1;
          var cx = clouds[c] * D.W, cy = D.T + 20 + c * 22;
          D.circle(g, cx, cy, 18, '#fff'); D.circle(g, cx + 20, cy - 6, 22, '#fff'); D.circle(g, cx + 42, cy, 16, '#fff');
        }
        var near = false;
        for (var i = obs.length - 1; i >= 0; i--) {
          var o = obs[i]; o.x -= speed * dt;
          if (o.x + o.w < -10) { obs.splice(i, 1); continue; }
          // bush
          D.circle(g, o.x + o.w * 0.3, ground - o.h * 0.45, o.h * 0.5, '#2E7D32');
          D.circle(g, o.x + o.w * 0.7, ground - o.h * 0.45, o.h * 0.5, '#2E7D32');
          D.circle(g, o.x + o.w * 0.5, ground - o.h * 0.7, o.h * 0.45, '#388E3C');
          D.circle(g, o.x + o.w * 0.4, ground - o.h * 0.6, o.h * 0.08, '#E53935');
          var bl = bx - bs * 0.4, br = bx + bs * 0.4;
          if (!o.hit && !o.done && o.x < br && o.x + o.w > bl && y > ground - o.h * 0.9) { o.hit = true; wobble = 0.5; D.sfx.oops(); }
          if (!o.hit && !o.done && o.x + o.w < bl) { o.done = true; D.addStar(bx, y - bs); }
          if (!o.done && !o.hit && o.x > br && o.x < br + speed * 0.9) near = true;
        }
        drawBunny(g, bx, y, bs, y < ground ? 1.08 : 1);
        if (near && y >= ground - 1) D.cue(bx + bs * 0.2, y - bs * 2.2); else D.cue();
      },
      leave: function () { D.cue(); }
    });
  })();

  // 8. Raketa — hum or sing to fly the rocket up; quiet and it sinks. Catch the stars.
  (function () {
    var y, lv, items, next, sky;
    function layout() {
      sky = D.sprite(D.W, D.H, function (g) {
        g.fillStyle = '#0D1B4C'; g.fillRect(0, 0, D.W, D.H);
        for (var i = 0; i < 60; i++) D.circle(g, Math.random() * D.W, Math.random() * D.H, Math.random() * 1.6 + 0.4, 'rgba(255,255,255,' + D.rand(0.3, 0.9) + ')');
        D.circle(g, D.W * 0.85, D.T + D.PH * 0.25, Math.min(D.W, D.PH) * 0.08, '#FFF59D');
      });
    }
    var hold = false;
    D.add({
      id: 'raketa', icon: '🚀', color: '#3D5AFE', game: true, meter: false,   // has its own bar
      enter: function () { layout(); y = 0; lv = 0; items = []; next = 1; },
      resize: layout,
      down: function () { hold = true; }, up: function () { hold = false; },
      frame: function (g, dt, t) {
        var target = hold ? 1 : Math.min(1, S.level * 1.25);
        lv += (target - lv) * Math.min(1, dt * (target > lv ? 4 : 1.5));
        var top = D.T + 30, bottom = D.H - 50, rs = Math.min(D.PH * 0.12, 46);
        y = bottom - lv * (bottom - top);
        var rx = D.W * 0.2;
        next -= dt;
        if (next <= 0) { items.push({ x: D.W + 20, y: D.rand(top, bottom), r: rs * 0.55 }); next = D.rand(1.2, 2.2); }
        g.drawImage(sky, 0, 0, D.W, D.H);
        for (var i = items.length - 1; i >= 0; i--) {
          var it = items[i]; it.x -= D.W * 0.2 * dt;
          if (it.x < -30) { items.splice(i, 1); continue; }
          if (Math.hypot(it.x - rx, it.y - y) < rs + it.r * 0.5) { items.splice(i, 1); D.addStar(it.x, it.y); continue; }
          D.star5(g, it.x, it.y, it.r * (1 + 0.1 * Math.sin(t * 6 + i)), '#FFD600');
        }
        // rocket (pointing right), flame grows with the sound
        g.save(); g.translate(rx, y); g.rotate(-0.15 + (lv - 0.5) * -0.3);
        var fl = rs * (0.4 + lv * 1.2 + Math.random() * 0.2);
        g.fillStyle = '#FF6D00'; g.beginPath(); g.moveTo(-rs * 0.8, -rs * 0.25); g.lineTo(-rs * 0.8 - fl, 0); g.lineTo(-rs * 0.8, rs * 0.25); g.fill();
        g.fillStyle = '#FFEA00'; g.beginPath(); g.moveTo(-rs * 0.8, -rs * 0.13); g.lineTo(-rs * 0.8 - fl * 0.6, 0); g.lineTo(-rs * 0.8, rs * 0.13); g.fill();
        g.fillStyle = '#E53935';
        g.beginPath(); g.moveTo(-rs * 0.5, -rs * 0.35); g.lineTo(-rs * 0.95, -rs * 0.7); g.lineTo(-rs * 0.75, -rs * 0.3); g.fill();
        g.beginPath(); g.moveTo(-rs * 0.5, rs * 0.35); g.lineTo(-rs * 0.95, rs * 0.7); g.lineTo(-rs * 0.75, rs * 0.3); g.fill();
        g.fillStyle = '#ECEFF1'; g.beginPath(); g.ellipse(0, 0, rs * 0.85, rs * 0.36, 0, 0, TAU); g.fill();
        g.fillStyle = '#E53935'; g.beginPath(); g.moveTo(rs * 0.55, -rs * 0.28); g.quadraticCurveTo(rs * 1.2, 0, rs * 0.55, rs * 0.28); g.fill();
        D.circle(g, rs * 0.1, 0, rs * 0.17, '#29B6F6');
        g.restore();
        // loudness bar on the left so the child sees the sound
        g.fillStyle = 'rgba(255,255,255,.15)'; D.rr(g, 8, top, 14, bottom - top, 7); g.fill();
        g.fillStyle = '#76FF03'; D.rr(g, 8, bottom - lv * (bottom - top), 14, lv * (bottom - top), 7); g.fill();
      },
      leave: function () { hold = false; }
    });
  })();

  // 9. DJ — the child makes their own house track: each pad switches an instrument on or off.
  (function () {
    var PADS = [['kick', '🥁', '#FF4081'], ['clap', '👏', '#FFC400'], ['hat', '✨', '#00E5FF'], ['bass', '🎸', '#76FF03'],
      ['chords', '🎹', '#E040FB'], ['melody', '🎵', '#FF6E40'], ['jingle', '🔔', '#FF1744']];
    var padsEl = document.getElementById('pads'), els = {}, hue = 0, rings = [];
    function build() {
      padsEl.innerHTML = '';
      PADS.forEach(function (p) {
        var e = document.createElement('div');
        e.className = 'pad'; e.style.setProperty('--c', p[2]); e.textContent = p[1];
        e.addEventListener('pointerdown', function (ev) {
          ev.preventDefault(); ev.stopPropagation();
          if (P.paused) return;
          M.layers[p[0]] = !M.layers[p[0]];
          if (p[0] === 'jingle' && M.layers.jingle) M.xmas(true);
          sync();
        });
        els[p[0]] = e; padsEl.appendChild(e);
      });
    }
    function sync() { PADS.forEach(function (p) { els[p[0]].classList.toggle('on', !!M.layers[p[0]]); }); }
    var HITS = { kick: [0, 4, 8, 12], clap: [4, 12], hat: [2, 6, 10, 14], bass: [2, 6, 7, 10, 14, 15], chords: [3, 6, 10, 14], melody: [0, 2, 4, 6, 8, 10, 12, 14], jingle: [0, 4, 8, 12] };
    var lastStep = -1;
    D.add({
      id: 'dj', icon: '🎧', color: '#FF6D00', music: true,
      enter: function () { if (!padsEl.firstChild) build(); padsEl.classList.remove('hidden'); sync(); rings = []; },
      leave: function () { padsEl.classList.add('hidden'); },
      frame: function (g, dt) {
        g.fillStyle = '#100828'; g.fillRect(0, 0, D.W, D.H);
        hue += dt * 30;
        if (S.beat) rings.push({ r: 10, c: D.hsl(hue, 100, 60) });
        var cx = D.W / 2, cy = D.T + D.PH / 2;
        g.lineWidth = 10;
        for (var i = rings.length - 1; i >= 0; i--) {
          var r = rings[i]; r.r += dt * 380;
          if (r.r > Math.max(D.W, D.H)) { rings.splice(i, 1); continue; }
          g.strokeStyle = r.c; g.globalAlpha = Math.max(0, 1 - r.r / Math.max(D.W, D.H));
          g.beginPath(); g.arc(cx, cy, r.r, 0, TAU); g.stroke();
        }
        g.globalAlpha = 1;
        var st = M.step();
        if (st !== lastStep) {
          lastStep = st;
          PADS.forEach(function (p) { els[p[0]].classList.toggle('hit', !!M.layers[p[0]] && HITS[p[0]].indexOf(st) >= 0); });
        }
      }
    });
  })();
})();
