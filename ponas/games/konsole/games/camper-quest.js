// Camper Quest — a short co-op story adventure: the family camper won't start and the dog ran off.
// Walk with the bubble stick or D-pad, A to talk / pick up. Choices also show on the phone.
// Lithuanian and English (menu language).
(function () {
  var T = 20, CW = 32, CH = 18;
  var ROOMS = {
    camp: { name: { lt: "Stovyklavietė", en: "Campsite" }, n: "lighthouse", e: "village", s: "beach", w: "forest", map: [
      "TTTTTTTTTTTTTT====TTTTTTTTTTTTTT",
      "T.....f.......====.......f.....T",
      "T..T..........====..........T..T",
      "T.......#####.====.............T",
      "T.......#####.====......f......T",
      "T.f.....#####.====.............T",
      "T.............====.............T",
      "T.....................T........=",
      "=..............................=",
      "=..........f...................=",
      "=..............................=",
      "T.......T.............f........T",
      "T..............,,,.............T",
      "T....f........,,,,,......T.....T",
      "T..............,,,.............T",
      "T......T.......,,,.............T",
      "TTTTTTTTTTTTTT,,,,TTTTTTTTTTTTTT",
      "TTTTTTTTTTTTTT,,,,TTTTTTTTTTTTTT"] },
    beach: { name: { lt: "Paplūdimys", en: "Beach" }, n: "camp", map: [
      "TTTTTTTTTTTTTT,,,,TTTTTTTTTTTTTT",
      ",,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,",
      ",,,,,,,,R,,,,,,,,,,,,,,,,,,R,,,,",
      ",,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,",
      ",,R,,,,,,,,,,,,,,,,,,,,R,,,,,,,,",
      ",,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,",
      ",,,,,,,,,,,,,,,,,,,,,,,,,,,,RR,,",
      ",,,,,,,,,,,,,,,,,,,,,,,,,,,RRR,,",
      ",,,,,,,,,,,,BBBB,,,,,,,,,,,,,,,,",
      ",,,,,,,,,,,,BBBB,,,,,,,,,,,,,,,,",
      "~~~~~~~~~~~~BBBB~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~BBBB~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~BBBB~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~"] },
    village: { name: { lt: "Kaimelis", en: "Village" }, w: "camp", map: [
      "################################",
      "#..............................#",
      "#..#######.........#######.....#",
      "#..#######.........#######.....#",
      "#..#######.........#######.....#",
      "#..............................#",
      "#..........====================#",
      "#..........=...................#",
      "===========.=......f.....f.....#",
      "=..........=...................#",
      "=..........=.......#######.....#",
      "#..........=.......#######.....#",
      "#..f.......=.......#######.....#",
      "#..........=...................#",
      "#.....T....=..........T........#",
      "#..........=...................#",
      "#..............................#",
      "################################"] },
    forest: { name: { lt: "Miškas", en: "Forest" }, e: "camp", map: [
      "TTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTT",
      "T....T.....T......T.....T.....TT",
      "T.T.....T.....T.......T....T...T",
      "T....T.....T.....T.T......T....T",
      "TT.......T....f......T.....T...T",
      "T...T.......T....T.......T.....T",
      "T......T.......T.....T......T..T",
      "T..T......T.........T...T......=",
      "T.....T......T...T.............=",
      "T...T.....T.......T.....T......=",
      "T......T.....T........T...T....T",
      "T..T.......T.....T..........T..T",
      "TT....T.......T......T..T......T",
      "T...T.....T.......T........T...T",
      "T.......T....T.......T.........T",
      "T..T.......T.....T.......T.....T",
      "T......T.......T.......T.......T",
      "TTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTT"] },
    lighthouse: { name: { lt: "Švyturys", en: "Lighthouse" }, s: "camp", map: [
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~",
      "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~",
      "~~~~~~RRRRRRRRRRRRRRRRRRRR~~~~~~",
      "~~~~RR..................RRR~~~~~",
      "~~~R.........###.........RR~~~~~",
      "~~R..........###..........R~~~~~",
      "~~R..........###...........R~~~~",
      "~R.........................R~~~~",
      "~R.....f..............f.....R~~~",
      "~R..........................R~~~",
      "~RR........................RR~~~",
      "~~R.........................R~~~",
      "~~RR......................RR~~~~",
      "~~~RR.........====.......RR~~~~~",
      "~~~~RR........====......RR~~~~~~",
      "~~~~~RRRR.....====....RRR~~~~~~~",
      "~~~~~~~~RRRRR.====.RRRR~~~~~~~~~",
      "~~~~~~~~~~~~R.====.R~~~~~~~~~~~~"] },
  };
  var BLOCK = { "T": 1, "#": 1, "~": 1, "R": 1 };

  PlayConsole.register({
    id: "camper-quest", icon: "🚐", color: "#7c5cff", min: 1, max: 2,
    title: { lt: "Kemperio nuotykis", en: "Camper Quest" },
    layout: "stick", layouts: ["stick", "classic"], labels: { a: "Talk", b: "Run" },
    create: function (api) {
      var t = api.t, room = "camp", time = 0, inv = {}, flags = {}, shells = 0, dlg = null, ending = 0, fade = 0;
      var pl = api.players();
      var heroes = [0, 1].filter(function (i) { return i === 0 || pl[i].joined; }).map(function (i) { return { i: i, x: 15 * T + i * 30, y: 9 * T, face: 1, step: 0, color: pl[i].color }; });
      var dog = { room: "forest", x: 6 * T, y: 13 * T, follow: false };
      var SHELLS = [["beach", 3, 2], ["beach", 29, 9], ["camp", 2, 14], ["forest", 27, 15], ["lighthouse", 4, 9]].map(function (s) { return { room: s[0], x: s[1] * T + 10, y: s[2] * T + 10, got: false }; });

      function say(speaker, lines, choices) {
        dlg = { speaker: speaker, lines: lines, i: 0, choices: choices || null, sel: 0, by: 0 }; api.sfx("select");
        if (choices && lines.length === 1) [0, 1].forEach(function (k) { api.choices(k, lines[0], choices); });
      }
      function npcs() {
        return [
          { room: "camp", x: 12 * T, y: 6 * T + 4, who: t("Mama", "Mum"), color: "#e86fa8", talk: talkMum },
          { room: "village", x: 7 * T, y: 5 * T + 4, who: t("Mechanikas Chosė", "José the mechanic"), color: "#3e93ff", talk: talkMechanic },
          { room: "village", x: 23 * T, y: 13 * T + 4, who: t("Kepėja Marija", "Maria the baker"), color: "#f5a524", talk: talkBaker },
          { room: "beach", x: 14 * T, y: 8 * T, who: t("Žvejys Rui", "Rui the fisher"), color: "#30a46c", talk: talkFisher },
          { room: "lighthouse", x: 14 * T, y: 7 * T + 4, who: t("Švyturio sargas", "Lighthouse keeper"), color: "#b0b0b0", talk: talkKeeper },
        ];
      }
      function talkMum() {
        if (flags.fuse && dog.follow) {
          say(t("Mama", "Mum"), [t("Saugiklis! Ir Rūkas grįžo! Šaunuoliai!", "The fuse! And Rūkas is back! Well done!"), t("Lipkit į kemperį — važiuojam saulėlydžio link!", "Hop in — off we go into the sunset!")]);
          dlg.after = function () { ending = 0.01; api.sfx("win"); }; return;
        }
        if (!flags.started) { flags.started = true; say(t("Mama", "Mum"), [t("Oi ne... kemperis neužsiveda. Perdegė saugiklis.", "Oh no... the camper won't start. A fuse has blown."), t("Kaimelyje rytuose yra mechanikas.", "There's a mechanic in the village to the east."), t("Ir Rūkas vėl pabėgo! Gal jį matysit?", "And Rūkas ran off again! Keep an eye out for him?")]); return; }
        var need = [];
        if (!flags.fuse) need.push(t("saugiklio iš mechaniko", "the fuse from the mechanic"));
        if (!dog.follow) need.push(t("Rūko", "Rūkas the dog"));
        say(t("Mama", "Mum"), [t("Dar trūksta: ", "We still need: ") + need.join(t(" ir ", " and ")) + "."]);
      }
      function talkMechanic() {
        if (flags.fuse) { say(t("Chosė", "José"), [t("Gero kelio! Saugokit kemperį.", "Safe travels! Look after that camper.")]); return; }
        if (inv.fish) { delete inv.fish; flags.fuse = true; inv.fuse = 1; say(t("Chosė", "José"), [t("Šviežia žuvis! Ačiū!", "Fresh fish! Thank you!"), t("Še, saugiklis. Įdėk jį pirmiausia.", "Here's the fuse. Put it in first thing."), "🔌 " + t("Gavai saugiklį!", "You got the fuse!")]); api.sfx("coin"); return; }
        say(t("Chosė", "José"), [t("Saugiklis kemperiui? Turiu!", "A fuse for a camper? I have one!"), t("Bet esu labai alkanas...", "But I'm very hungry...")], [t("Atnešiu tau žuvies!", "I'll bring you a fish!"), t("Kiek kainuoja?", "How much is it?")]);
        dlg.onChoice = function (i) { say(t("Chosė", "José"), i === 0 ? [t("Puiku! Žvejys Rui būna paplūdimyje.", "Great! Rui the fisher is down at the beach.")] : [t("Pinigų nereikia — tik žuvies! Paplūdimyje rasi Rui.", "No money — just a fish! You'll find Rui on the beach.")]); };
      }
      function talkFisher() {
        if (flags.fishGiven) { say("Rui", [t("Šiandien jūra rami. Gražu!", "The sea is calm today. Lovely!")]); return; }
        if (inv.bait) { delete inv.bait; flags.fishGiven = true; inv.fish = 1; say("Rui", [t("Mano masalo dėžutė! Kur ją radai?", "My bait box! Where did you find it?"), t("Žiūrėk — iškart užkibo! Imk šią žuvį.", "Look — a bite right away! Take this fish."), "🐟 " + t("Gavai žuvį!", "You got a fish!")]); api.sfx("coin"); return; }
        say("Rui", [t("Žuvies? Mielai, bet vėjas nunešė mano masalo dėžutę.", "A fish? Gladly, but the wind blew my bait box away."), t("Gal ji tarp akmenų paplūdimio rytuose?", "Maybe it's among the rocks on the east side?")]);
      }
      function talkBaker() {
        if (inv.sausage || dog.follow) { say(t("Marija", "Maria"), [t("Skanaus! Grįžkit dar.", "Enjoy! Come back soon.")]); return; }
        say(t("Marija", "Maria"), [t("Labas! Šviežia duona, pyragaičiai...", "Hello! Fresh bread, pastries...")], [t("Ar matėte pilką šunį?", "Have you seen a grey dog?"), t("Ką čia kepate?", "What do you bake here?")]);
        dlg.onChoice = function (i) {
          if (i === 0) { inv.sausage = 1; say(t("Marija", "Maria"), [t("Taip! Pilkas šuo nubėgo į mišką vakaruose.", "Yes! A grey dog ran into the forest in the west."), t("Imk dešrelę — šunys jų neatsisako.", "Take a sausage — no dog says no to one."), "🌭 " + t("Gavai dešrelę!", "You got a sausage!")]); api.sfx("coin"); }
          else say(t("Marija", "Maria"), [t("Portugališkus pastéis de nata — kiaušinių kremo pyragaičius!", "Portuguese pastéis de nata — custard tarts!"), t("Jie kepami labai karštoje krosnyje.", "They bake in a very hot oven.")]);
        };
      }
      function talkKeeper() {
        say(t("Sargas", "Keeper"), [t("Šis švyturys šviečia jau 150 metų.", "This lighthouse has been shining for 150 years."), t("Jo šviesa matoma už 40 km jūroje!", "Its light can be seen 40 km out at sea!"), t("Laivai pagal jo mirksėjimą žino, kur yra.", "Ships know where they are by how it flashes."), shells < 5 ? t("Paplūdimiuose ir miške slepiasi 5 kriauklės. Surask visas!", "5 shells hide around here. Can you find them all?") : t("Visos 5 kriauklės! Tikras tyrinėtojas!", "All 5 shells! A true explorer!")]);
      }
      function things() {
        var list = [];
        if (!inv.bait && !flags.fishGiven && room === "beach") list.push({ x: 28 * T + 10, y: 5 * T + 10, icon: "🧰", take: function () { inv.bait = 1; say("", ["🧰 " + t("Radai masalo dėžutę!", "You found the bait box!")]); api.sfx("coin"); } });
        if (room === "forest" && !dog.follow) {
          list.push({ x: dog.x, y: dog.y, icon: "🐕", take: function () {
            if (inv.sausage) { delete inv.sausage; dog.follow = true; say(t("Rūkas", "Rūkas"), ["🐕 " + t("Vau vau! Rūkas suvalgė dešrelę ir eina su tavim!", "Woof! Rūkas gobbles the sausage and follows you!")]); api.sfx("win"); }
            else { say(t("Rūkas", "Rūkas"), ["🐕 " + t("Rūkas nubėga... Gal kažkuo jį privilioti?", "Rūkas runs off... maybe something tasty would help?")]); dog.x = (4 + Math.floor(Math.random() * 24)) * T; dog.y = (3 + Math.floor(Math.random() * 12)) * T; }
          } });
        }
        return list;
      }
      function blocked(x, y) {
        var map = ROOMS[room].map, cx = Math.floor(x / T), cy = Math.floor(y / T);
        if (cy < 0 || cy >= CH || cx < 0 || cx >= CW) return false; // edges handled as exits
        return !!BLOCK[map[cy][cx]];
      }
      function npcBlocked(x, y) { return npcs().some(function (n) { return n.room === room && Math.abs(n.x - x) < 12 && Math.abs(n.y - y) < 12; }) || (room === "camp" && x > 17 * T && x < 22 * T && y > 3 * T && y < 6 * T); }
      function go(dir) {
        var next = ROOMS[room][dir]; if (!next) return false;
        room = next; fade = 0.4;
        heroes.forEach(function (h, i) {
          if (dir === "e") h.x = T; if (dir === "w") h.x = (CW - 1) * T; if (dir === "n") h.y = (CH - 1) * T - 4; if (dir === "s") h.y = T + 4;
          if (dir === "e" || dir === "w") h.y = 8 * T + 10 + i * 16; else h.x = 15.5 * T + i * 16;
        });
        return true;
      }

      function update(dt) {
        time += dt; fade = Math.max(0, fade - dt);
        if (ending) { ending += dt; if (ending > 4) { var a = api.input(0); if (a.pressed.a || a.pressed.start) api.quit(); } return; }
        if (dlg) {
          for (var n = 0; n < 2; n++) {
            var ii = api.input(n);
            var ch = ii.events.filter(function (e) { return e.k === "choice"; })[0];
            var last = dlg.i >= dlg.lines.length - 1;
            if (last && dlg.choices) {
              if (ii.pressed.up || ii.pressed.down) dlg.sel = 1 - dlg.sel;
              if (ch || ii.pressed.a) { var pick = ch ? ch.i : dlg.sel, cb = dlg.onChoice; dlg = null; [0, 1].forEach(function (k) { api.choices(k, "", []); }); if (cb) cb(pick); return; }
            } else if (ii.pressed.a || ii.pressed.b) {
              dlg.i++; api.sfx("select");
              if (dlg.i >= dlg.lines.length) { var after = dlg.after; dlg = null; if (after) after(); return; }
              if (dlg.i === dlg.lines.length - 1 && dlg.choices) [0, 1].forEach(function (k) { api.choices(k, dlg.lines[dlg.i], dlg.choices); });
            }
          }
          return;
        }
        heroes.forEach(function (h) {
          var inp = api.input(h.i);
          var dx = inp.x, dy = inp.y;
          if (inp.b.left) dx = -1; if (inp.b.right) dx = 1; if (inp.b.up) dy = -1; if (inp.b.down) dy = 1;
          var len = Math.hypot(dx, dy); if (len > 1) { dx /= len; dy /= len; }
          var sp = (inp.b.b ? 120 : 80) * dt;
          if (len > 0.15) {
            h.step += dt * 10; if (Math.abs(dx) > 0.2) h.face = dx > 0 ? 1 : -1;
            var nx = h.x + dx * sp, ny = h.y + dy * sp;
            if (!blocked(nx, h.y) && !npcBlocked(nx, h.y)) h.x = nx;
            if (!blocked(h.x, ny) && !npcBlocked(h.x, ny)) h.y = ny;
          }
          if (h.x < 2 && !go("w")) h.x = 2; if (h.x > CW * T - 2 && !go("e")) h.x = CW * T - 2;
          if (h.y < 2 && !go("n")) h.y = 2; if (h.y > CH * T - 2 && !go("s")) h.y = CH * T - 2;
          if (inp.pressed.a) interact(h);
          SHELLS.forEach(function (s) { if (!s.got && s.room === room && Math.hypot(s.x - h.x, s.y - h.y) < 14) { s.got = true; shells++; api.sfx("coin"); api.buzz(h.i, 30); } });
        });
        // dog follows the first hero
        if (dog.follow) { var lead = heroes[0]; dog.room = room; var ddx = lead.x - 18 * lead.face - dog.x, ddy = lead.y + 4 - dog.y; dog.x += ddx * Math.min(1, dt * 4); dog.y += ddy * Math.min(1, dt * 4); }
      }
      function interact(h) {
        var best = null, bd = 34;
        npcs().forEach(function (n) { if (n.room === room) { var d = Math.hypot(n.x - h.x, n.y - h.y); if (d < bd) { bd = d; best = n.talk; } } });
        things().forEach(function (o) { var d = Math.hypot(o.x - h.x, o.y - h.y); if (d < bd) { bd = d; best = o.take; } });
        if (room === "camp" && Math.hypot(19.5 * T - h.x, 5 * T - h.y) < 50 && !best) best = function () { say("", ["🚐 " + (flags.fuse ? t("Saugiklis įdėtas. Pasikalbėk su mama.", "Fuse fitted. Talk to Mum.") : t("Kemperis neužsiveda. Reikia saugiklio.", "The camper won't start. It needs a fuse."))]); };
        if (best) { best(); if (dlg) dlg.by = h.i; }
      }

      function tileColor(c, x, y) {
        switch (c) {
          case ".": return (x + y) % 2 ? "#7cc25a" : "#76bb54";
          case "f": return "#7cc25a";
          case ",": return (x + y) % 2 ? "#ecd9a0" : "#e7d396";
          case "~": return "#2f86d1";
          case "=": return "#b59a72";
          case "B": return "#a0703a";
          case "#": return room === "village" && (y === 0 || y === CH - 1 || x === 0 || x === CW - 1) ? "#8f8f8f" : "#f2ede3";
          case "T": return room === "forest" ? "#2f6d33" : "#3f8a3f";
          case "R": return "#8d8d8d";
        }
        return "#000";
      }
      function draw(g) {
        var map = ROOMS[room].map;
        for (var y = 0; y < CH; y++) for (var x = 0; x < CW; x++) {
          var c = map[y][x]; g.fillStyle = tileColor(c, x, y); g.fillRect(x * T, y * T, T, T);
          if (c === "T") { g.fillStyle = room === "forest" ? "#1f5523" : "#2e7030"; g.beginPath(); g.arc(x * T + 10, y * T + 9, 9, 0, 7); g.fill(); g.fillStyle = "#6b4a2b"; g.fillRect(x * T + 8, y * T + 15, 4, 5); }
          else if (c === "f") { g.fillStyle = ["#ff6b9a", "#ffd400", "#fff"][(x + y) % 3]; g.fillRect(x * T + 6, y * T + 6, 4, 4); g.fillRect(x * T + 12, y * T + 11, 4, 4); }
          else if (c === "~") { g.fillStyle = "#5aa6e6"; g.fillRect(x * T + ((time * 10 + y * 7) % 20), y * T + 8, 6, 2); }
          else if (c === "R") { g.fillStyle = "#a6a6a6"; g.beginPath(); g.arc(x * T + 10, y * T + 10, 8, 0, 7); g.fill(); }
          else if (c === "#" && !(room === "village" && (y === 0 || y === CH - 1 || x === 0 || x === CW - 1))) { if (y === 0 || map[y - 1][x] !== "#") { g.fillStyle = "#c8553d"; g.fillRect(x * T, y * T, T, 8); } }
          else if (c === "B") { g.fillStyle = "#7a5228"; g.fillRect(x * T, y * T + 18, T, 2); }
        }
        // camper
        if (room === "camp") drawCamper(g, 17.5 * T, 3.2 * T, ending ? Math.min(1, ending / 3) : 0);
        if (room === "lighthouse") { g.fillStyle = "#fff"; g.fillRect(13 * T + 4, 1 * T, 3 * T - 8, 5 * T); g.fillStyle = "#e5484d"; g.fillRect(13 * T + 4, 2 * T, 3 * T - 8, 12); g.fillRect(13 * T + 4, 4 * T, 3 * T - 8, 12); g.fillStyle = "#ffe066"; g.beginPath(); g.arc(14.5 * T, 1 * T, 8, 0, 7); g.fill(); if (Math.floor(time * 2) % 2) { g.fillStyle = "rgba(255,240,150,.3)"; g.beginPath(); g.moveTo(14.5 * T, T); g.lineTo(0, 0); g.lineTo(0, 60); g.fill(); } }
        SHELLS.forEach(function (s) { if (!s.got && s.room === room) { g.font = "14px system-ui"; g.fillText("🐚", s.x - 8, s.y + 6); } });
        npcs().forEach(function (n) { if (n.room === room) person(g, n.x, n.y, n.color, 1, time); });
        things().forEach(function (o) { g.font = "16px system-ui"; g.fillText(o.icon, o.x - 9, o.y + 6 + Math.sin(time * 3) * 2); });
        if (dog.follow && dog.room === room) { g.font = "16px system-ui"; g.fillText("🐕", dog.x - 9, dog.y + 6); }
        heroes.forEach(function (h) { person(g, h.x, h.y, h.color, h.face, h.step); });
        // HUD
        var top = window.Ponas ? 74 : 6;
        g.fillStyle = "rgba(0,0,0,.45)"; g.fillRect(6, top, 260, 24); g.fillStyle = "#fff"; g.font = "bold 13px system-ui";
        var items = Object.keys(inv).map(function (k) { return { bait: "🧰", fish: "🐟", fuse: "🔌", sausage: "🌭" }[k]; }).join(" ");
        g.fillText((ROOMS[room].name[api.lang] || ROOMS[room].name.en) + "  🐚 " + shells + "/5  " + items + (dog.follow ? " 🐕" : ""), 12, top + 16);
        if (dlg) {
          var by = api.H - 96; g.fillStyle = "rgba(15,12,35,.92)"; g.fillRect(10, by, api.W - 20, 86); g.strokeStyle = "#7c5cff"; g.lineWidth = 2; g.strokeRect(10, by, api.W - 20, 86);
          g.fillStyle = "#c9b8ff"; g.font = "bold 13px system-ui"; if (dlg.speaker) g.fillText(dlg.speaker, 22, by + 18);
          g.fillStyle = "#fff"; g.font = "15px system-ui"; wrap(g, dlg.lines[dlg.i], 22, by + 40, api.W - 50, 19);
          if (dlg.choices && dlg.i === dlg.lines.length - 1) dlg.choices.forEach(function (c, i) { g.fillStyle = i === dlg.sel ? "#ffd400" : "#a9a3c9"; g.font = "bold 14px system-ui"; g.fillText((i === dlg.sel ? "▶ " : "  ") + c, 30 + i * 300, by + 76); });
          else { g.fillStyle = "#a9a3c9"; g.font = "12px system-ui"; g.fillText("A ▶", api.W - 50, by + 78); }
        }
        if (fade > 0) { g.fillStyle = "rgba(0,0,0," + fade * 2 + ")"; g.fillRect(0, 0, api.W, api.H); }
        if (ending > 0) {
          g.fillStyle = "rgba(255,120,50," + Math.min(0.7, ending / 4) + ")"; g.fillRect(0, 0, api.W, api.H);
          if (ending > 2) { g.fillStyle = "#fff"; g.textAlign = "center"; g.font = "bold 30px system-ui"; g.fillText(t("Pabaiga! Gero kelio! 🚐", "The End! Happy travels! 🚐"), api.W / 2, api.H / 2); g.font = "16px system-ui"; g.fillText("🐚 " + shells + "/5" + (ending > 4 ? "  ·  " + t("A — į meniu", "A — back to menu") : ""), api.W / 2, api.H / 2 + 32); g.textAlign = "left"; }
        }
      }
      return { update: update, draw: draw };
    },
  });

  function person(g, x, y, color, face, step) {
    var b = Math.sin(step) * 1.5;
    g.fillStyle = "rgba(0,0,0,.2)"; g.beginPath(); g.ellipse(x, y + 9, 7, 3, 0, 0, 7); g.fill();
    g.fillStyle = "#2a2340"; g.fillRect(x - 4, y + 2 + b, 3, 7); g.fillRect(x + 1, y + 2 - b, 3, 7);
    g.fillStyle = color; g.fillRect(x - 6, y - 6, 12, 10);
    g.fillStyle = "#f2c9a0"; g.beginPath(); g.arc(x, y - 10, 5.5, 0, 7); g.fill();
    g.fillStyle = "#000"; g.fillRect(x + face * 2 - 1, y - 11, 2, 2);
  }
  function drawCamper(g, x, y, drive) {
    var dx = drive * 400;
    g.save(); g.translate(x + dx, y);
    g.fillStyle = "#f7f3ea"; g.fillRect(0, 0, 84, 40); g.fillStyle = "#2f86d1"; g.fillRect(0, 22, 84, 6);
    g.fillStyle = "#9fd3ff"; g.fillRect(60, 6, 20, 14); g.fillRect(8, 6, 16, 10); g.fillRect(30, 6, 16, 10);
    g.fillStyle = "#222"; g.beginPath(); g.arc(18, 42, 7, 0, 7); g.arc(66, 42, 7, 0, 7); g.fill();
    g.restore();
  }
  function wrap(g, text, x, y, maxW, lh) {
    var words = String(text).split(" "), line = "";
    words.forEach(function (w) { var test = line ? line + " " + w : w; if (g.measureText(test).width > maxW && line) { g.fillText(line, x, y); line = w; y += lh; } else line = test; });
    g.fillText(line, x, y);
  }
})();
