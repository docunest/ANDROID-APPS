/* Disko modes that recognise WHICH sound the child makes: a train game and an "I hear you" screen. */
(function () {
  'use strict';
  var D = window.Disko, S = window.DiskoSound, P = window.Ponas;
  var TAU = Math.PI * 2;

  // 13. Traukinys — "tū-tū!" (or "čiu-čiu") and the train leaves the station; at the next one an animal
  //     gets on: a star. "čiu-čiu" while it runs makes it go faster, "sss" lets off steam.
  (function () {
    var ANIMALS = ['🐶', '🐱', '🐰', '🐻', '🦊', '🐷', '🐸', '🐵', '🐮', '🐧'];
    var boarded, phase, scroll, speed, boost, station, riders, waitT, board, puffs, hills, gy, s, whistleT, heard, heardT;
    var GAP = 900; // world px between stations
    function layout() {
      gy = D.T + D.PH * (D.portrait ? 0.62 : 0.74);
      s = D.portrait ? D.W / 400 : Math.min(D.W / 640, D.PH / 303);
      hills = D.sprite(D.W * 2, D.H, function (g) {
        for (var k = 0; k < 2; k++) {
          g.fillStyle = k ? '#81C784' : '#A5D6A7';
          g.beginPath(); g.moveTo(0, gy);
          // period divides the screen width, so the picture repeats without a seam
          for (var x = 0; x <= D.W * 2; x += 10) g.lineTo(x, gy - (k ? 30 : 60) * s - Math.sin(x / D.W * TAU * (k ? 3 : 2)) * (k ? 18 : 34) * s);
          g.lineTo(D.W * 2, gy); g.fill();
        }
      });
    }
    function reset() {
      layout(); boarded = 0; phase = 'wait'; scroll = 0; speed = 0; boost = 0; station = 0; riders = []; waitT = 0;
      board = null; puffs = []; whistleT = 0; heard = ''; heardT = 0;
    }
    function go(kind) {
      if (phase !== 'wait') return;
      phase = 'go'; station++; whistleT = 1;
      if (kind === 'chug') D.sfx.chuff(); else D.sfx.whistle();
      for (var i = 0; i < 4; i++) puff();
    }
    function puff() { if (puffs.length < 14) puffs.push({ x: locoX() + 34 * s, y: gy - 92 * s, r: 8 * s, a: 1 }); }
    function locoX() { return D.W * (D.portrait ? 0.62 : 0.52); }
    function show(icon) { heard = icon; heardT = 1.4; }
    function drawTrain(g, x, wheelA) {
      var y = gy - 8 * s;
      // wagons (behind the loco, to the left)
      for (var w = 0; w < 3; w++) {
        var wx = x - (78 + w * 78) * s;
        if (wx < -80 * s) break;
        D.rr(g, wx - 34 * s, y - 52 * s, 68 * s, 40 * s, 6 * s); g.fillStyle = ['#42A5F5', '#FFCA28', '#AB47BC'][w]; g.fill();
        g.fillStyle = '#ffffffcc'; g.fillRect(wx - 26 * s, y - 46 * s, 52 * s, 18 * s);
        for (var r = 0; r < 2; r++) {
          var who = riders[w * 2 + r];
          if (who) { g.font = Math.round(22 * s) + 'px sans-serif'; g.textAlign = 'center'; g.fillStyle = '#000'; g.fillText(who, wx + (r ? 13 : -13) * s, y - 30 * s); }
        }
        wheel(g, wx - 18 * s, y - 6 * s, 9 * s, wheelA); wheel(g, wx + 18 * s, y - 6 * s, 9 * s, wheelA);
        g.fillStyle = '#5D4037'; g.fillRect(wx + 34 * s, y - 20 * s, 10 * s, 4 * s);
      }
      // locomotive
      g.fillStyle = '#E53935'; D.rr(g, x - 40 * s, y - 50 * s, 64 * s, 40 * s, 8 * s); g.fill();
      g.fillStyle = '#C62828'; D.rr(g, x - 44 * s, y - 78 * s, 34 * s, 34 * s, 5 * s); g.fill();
      g.fillStyle = '#FFF59D'; g.fillRect(x - 38 * s, y - 72 * s, 22 * s, 16 * s);
      g.fillStyle = '#37474F'; g.fillRect(x + 22 * s, y - 86 * s - whistleT * 4 * s, 14 * s, 38 * s);
      g.fillStyle = '#FFD600'; D.circle(g, x + 40 * s, y - 30 * s, 7 * s, '#FFEB3B');
      g.fillStyle = '#263238'; g.beginPath(); g.moveTo(x + 24 * s, y - 12 * s); g.lineTo(x + 50 * s, y - 2 * s); g.lineTo(x + 24 * s, y - 2 * s); g.fill();
      wheel(g, x - 26 * s, y - 6 * s, 12 * s, wheelA); wheel(g, x + 4 * s, y - 6 * s, 12 * s, wheelA);
      // face: happy eyes on the boiler front
      D.circle(g, x + 12 * s, y - 38 * s, 3 * s, '#212121'); D.circle(g, x + 20 * s, y - 38 * s, 3 * s, '#212121');
    }
    function wheel(g, x, y, r, a) {
      D.circle(g, x, y, r, '#263238'); D.circle(g, x, y, r * 0.55, '#B0BEC5');
      g.strokeStyle = '#263238'; g.lineWidth = Math.max(1.5, r * 0.18);
      g.beginPath(); g.moveTo(x + Math.cos(a) * r * 0.5, y + Math.sin(a) * r * 0.5); g.lineTo(x - Math.cos(a) * r * 0.5, y - Math.sin(a) * r * 0.5); g.stroke();
    }
    function drawStation(g, sx, animal) {
      g.fillStyle = '#8D6E63'; g.fillRect(sx - 70 * s, gy - 14 * s, 140 * s, 14 * s);
      g.fillStyle = '#FF7043'; g.fillRect(sx - 60 * s, gy - 92 * s, 120 * s, 10 * s);
      g.fillStyle = '#6D4C41'; g.fillRect(sx - 54 * s, gy - 84 * s, 6 * s, 70 * s); g.fillRect(sx + 48 * s, gy - 84 * s, 6 * s, 70 * s);
      if (animal) { g.font = Math.round(40 * s) + 'px sans-serif'; g.textAlign = 'center'; g.fillStyle = '#000'; g.fillText(animal, sx, gy - 22 * s); }
    }
    D.add({
      id: 'traukinys', icon: '🚂', color: '#E53935', game: true,
      enter: reset, resize: layout,
      clap: function (kind) {
        if (kind === 'tutu' || kind === 'chug') { show(kind === 'tutu' ? '🚂' : '💨'); if (phase === 'wait') go(kind); else if (kind === 'chug') { boost = 1.5; puff(); } else { whistleT = 1; D.sfx.whistle(); } }
        else if (kind === 'tu' || kind === 'chu') { show(kind === 'tu' ? '🎺' : '💨'); puff(); }
        else if (kind === 'hiss') { show('☁️'); for (var i = 0; i < 6; i++) puff(); }
        else if (kind === 'clap') { show('👏'); if (phase === 'wait' && waitT > 6) go('tutu'); }   // little helper if he only claps
        else if (kind === 'hum') show('🎵');
      },
      down: function () { if (phase === 'wait') { show('🚂'); go('tutu'); } },
      frame: function (g, dt, t) {
        var target = 0;
        if (phase === 'go') {
          var left = station * GAP - scroll;
          target = (180 + (boost > 0 ? 160 : 0)) * s;
          if (left < 260 * s) target = Math.max(25 * s, target * left / (260 * s));
          if (left <= 1) { scroll = station * GAP; speed = 0; phase = 'board'; board = { a: ANIMALS[station % ANIMALS.length], t: 0 }; }
        }
        speed += (target - speed) * Math.min(1, dt * 2.5);
        if (phase === 'go') scroll += speed * dt;
        boost = Math.max(0, boost - dt); whistleT = Math.max(0, whistleT - dt * 2); heardT -= dt;
        if (phase === 'wait') waitT += dt; else waitT = 0;
        if (phase === 'go' && Math.random() < speed / (900 * s)) puff();
        // sky + hills (parallax) + track
        g.fillStyle = '#B3E5FC'; g.fillRect(0, 0, D.W, gy);
        D.circle(g, D.W * 0.85, D.T + 30 * s, 26 * s, '#FFEE58');
        var hx = -((scroll * 0.3) % D.W);
        g.drawImage(hills, hx, 0, D.W * 2, D.H);
        g.fillStyle = '#7CB342'; g.fillRect(0, gy, D.W, D.H - gy);
        g.fillStyle = '#6D4C41';
        var sl = 26 * s, off = -(scroll % sl);
        for (var x = off; x < D.W; x += sl) g.fillRect(x, gy - 4 * s, 12 * s, 6 * s);
        g.fillStyle = '#90A4AE'; g.fillRect(0, gy - 6 * s, D.W, 3 * s);
        // stations: the one we're at / leaving, and the next one coming
        var lx = locoX();
        for (var k = Math.max(0, station - 1); k <= station + 1; k++) {
          var sx = lx - 120 * s + (k * GAP - scroll);
          if (sx < -100 * s || sx > D.W + 100 * s) continue;
          drawStation(g, sx, k > boarded ? ANIMALS[k % ANIMALS.length] : '');   // an animal waits until it gets on
        }
        drawTrain(g, lx, scroll / (12 * s));
        // boarding: the animal hops into the next free seat
        if (phase === 'board') {
          board.t += dt;
          if (board.t >= 0.6 && !board.done) {
            board.done = true; boarded = station; riders.push(board.a); if (riders.length > 6) riders.shift();
            D.addStar(lx - 78 * s, gy - 60 * s);
          }
          if (board.t > 1.4) { phase = 'wait'; board = null; }
        }
        // steam
        for (var i = puffs.length - 1; i >= 0; i--) {
          var p = puffs[i]; p.y -= dt * 40 * s; p.x -= (speed * 0.6 + 10) * dt; p.r += dt * 18 * s; p.a -= dt * 0.7;
          if (p.a <= 0) { puffs.splice(i, 1); continue; }
          g.globalAlpha = p.a * 0.8; D.circle(g, p.x, p.y, p.r, '#FFFFFF');
        }
        g.globalAlpha = 1;
        // what the train heard, as a picture
        if (heardT > 0) {
          var k2 = Math.min(1, heardT * 3);
          g.font = Math.round(46 * s * (0.8 + 0.2 * k2)) + 'px sans-serif'; g.textAlign = 'center'; g.globalAlpha = k2; g.fillStyle = '#000';
          g.fillText(heard, lx + 10 * s, gy - 120 * s); g.globalAlpha = 1;
        }
        // hint: the child hasn't made the train sound for a while → a talking-mouth cue by the chimney
        if (phase === 'wait' && waitT > 8) D.cue(lx + 30 * s, gy - 150 * s, '🗣️'); else D.cue();
      },
      leave: function () { D.cue(); }
    });
  })();

  // 14. Klausau — "I hear you": every recognised sound pops up as a picture, the tablet answers, and his
  //     voice draws a line (high voice high, low voice low).
  (function () {
    var PICS = { tutu: '🚂', tu: '🚂', chug: '🚂', chu: '💨', clap: '👏', hiss: '🐍', hum: '🎵' };
    var pops, trace, hist, bgHue;
    D.add({
      id: 'klausau', icon: '👂', color: '#FFB300', game: true, stars: false,
      enter: function () { pops = []; trace = []; hist = []; bgHue = 260; },
      clap: function (kind) {
        var pic = PICS[kind]; if (!pic) return;
        var big = kind === 'tutu' || kind === 'chug' || kind === 'hiss' || kind === 'hum' || kind === 'clap';
        pops.push({ pic: pic, t: 0, x: D.rand(0.25, 0.75) * D.W, y: D.T + D.rand(0.25, 0.55) * D.PH, big: big });
        if (pops.length > 6) pops.shift();
        hist.push(pic); if (hist.length > 8) hist.shift();
        bgHue += 40;
        if (kind === 'tutu') D.sfx.whistle();
        else if (kind === 'chug') D.sfx.chuff();
        else if (kind === 'clap') { D.burst(D.W / 2, D.T + D.PH * 0.4, 14, D.PARTY); D.sfx.pop(3); }
        else if (kind === 'hum') D.sfx.pop(6);
        else if (kind === 'hiss') D.sfx.pop(1);
      },
      frame: function (g, dt) {
        g.fillStyle = D.hsl(bgHue, 60, 22); g.fillRect(0, 0, D.W, D.H);
        // voice line
        trace.push(S.pitch); if (trace.length > 120) trace.shift();
        var top = D.T + 8, h = D.PH * 0.9, step = D.W / 120;
        g.lineWidth = 8; g.lineCap = 'round'; g.strokeStyle = '#FFEB3B';
        g.beginPath(); var pen = false;
        for (var i = 0; i < trace.length; i++) {
          var p = trace[i];
          if (!p) { pen = false; continue; }
          var y = top + h - Math.min(1, Math.max(0, Math.log(p / 120) / Math.log(900 / 120))) * h;
          if (pen) g.lineTo(i * step, y); else g.moveTo(i * step, y);
          pen = true;
        }
        g.stroke();
        // loudness ring in the middle
        D.circle(g, D.W / 2, D.T + D.PH * 0.45, 18 + S.level * Math.min(D.W, D.PH) * 0.2, 'rgba(255,255,255,.12)');
        // pictures of what was heard (colour emoji take the alpha of fillStyle: keep it opaque)
        g.textAlign = 'center'; g.fillStyle = '#000';
        for (var k = pops.length - 1; k >= 0; k--) {
          var o = pops[k]; o.t += dt;
          if (o.t > 2.5) { pops.splice(k, 1); continue; }
          var sc = Math.min(1, o.t * 6) * (1 + Math.max(0, 0.3 - o.t)), size = (o.big ? 90 : 56) * Math.min(1.3, D.W / 640 + 0.3);
          g.globalAlpha = Math.min(1, (2.5 - o.t) * 2);
          g.font = Math.round(size * sc) + 'px sans-serif'; g.fillText(o.pic, o.x, o.y + size / 3);
        }
        g.globalAlpha = 1;
        // the last few sounds in a row at the bottom
        g.font = '28px sans-serif';
        var hy = D.portrait ? D.H - 110 : D.H - 30;
        for (var j = 0; j < hist.length; j++) g.fillText(hist[j], D.W / 2 + (j - (hist.length - 1) / 2) * 38, hy);
      }
    });
  })();
})();
