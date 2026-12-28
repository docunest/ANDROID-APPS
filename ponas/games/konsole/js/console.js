// Play console runtime: lobby, pads (WebRTC / keyboard / relayed from a remote screen), menu,
// game loop, sound, and the Mac host mode (run here, stream the picture to another screen).
(function () {
  var W = 640, H = 360;
  var COLORS = ["#e5484d", "#3e93ff", "#30a46c", "#f5a524"];
  var VERSION = "3.2";
  var canvas, g, games = [], lang = localStorage.getItem("play:lang") || "lt";
  var q = new URLSearchParams(location.search);
  var kind = q.get("kind") || (window.Ponas ? "tablet" : PlayNet.guessKind());
  var me = {
    id: PlayNet.uid(), name: PlayNet.name(defaultScreenName(kind)), kind: kind,
    role: q.get("host") === "0" ? "screen" : (kind === "mac" || kind === "pc" || q.get("host") === "1" ? "host" : "screen"),
    room: room(), power: PlayNet.guessPower(kind), info: { v: VERSION },
  };
  var lobby, mail, pads = {}, slots = [null, null], devices = [], bestHost = null;
  var scene = "menu", menuSel = 0, current = null, currentGame = null, paused = false, pauseSel = 0;
  var remote = null;       // this screen shows a host's stream: { pc, ch, hostId }
  var serving = null;      // this host streams to a screen: { pc, ch, screenId }
  var audio = null, master = null, streamDest = null;

  function defaultScreenName(k) { return { mac: "Mac", freestyle: "Freestyle", tablet: "Tablet", tv: "TV", phone: "Phone" }[k] || "Screen"; }
  function room() {
    var r = localStorage.getItem("play:room");
    if (!r) { r = ""; for (var i = 0; i < 4; i++) r += "ABCDEFGHJKLMNPQRSTUVWXYZ"[Math.floor(Math.random() * 24)]; localStorage.setItem("play:room", r); }
    return r;
  }
  function t(lt, en) { return lang === "lt" ? lt : en; }

  // ---------- pads ----------
  function blankInput() { return { b: {}, pressed: {}, x: 0, y: 0, tilt: 0, px: 0.5, py: 0.5, aim: null, events: [], layout: null }; }
  function addPad(id, name, kindName, send) {
    var p = pads[id] || { id: id, input: blankInput() };
    p.name = name || "Player"; p.kind = kindName; p.send = send; p.player = p.player != null ? p.player : null;
    pads[id] = p;
    if (p.player == null) { var free = slots.indexOf(null); if (free >= 0) { slots[free] = id; p.player = free; } }
    p.send({ t: "hi", player: p.player, color: p.player != null ? COLORS[p.player] : "#555" });
    sendLayout(p);
    toast((p.name) + (p.player != null ? " → P" + (p.player + 1) : t(" žiūri", " is watching")));
    if (id !== "touch") setTimeout(buildTouch, 0);
    sfx("join");
    return p;
  }
  function removePad(id) {
    var p = pads[id]; if (!p) return;
    if (p.player != null && slots[p.player] === id) slots[p.player] = null;
    delete pads[id];
    // A watcher takes the free seat.
    Object.keys(pads).forEach(function (k) { var o = pads[k]; if (o.player == null) { var f = slots.indexOf(null); if (f >= 0) { slots[f] = k; o.player = f; o.send({ t: "hi", player: f, color: COLORS[f] }); sendLayout(o); } } });
    toast(p.name + t(" atsijungė", " left"));
    setTimeout(buildTouch, 0);
  }
  function padMessage(p, m) {
    var i = p.input;
    if (m.t === "s") {
      for (var k in m.b) if (!i.b[k]) i.pressed[k] = 1;
      i.b = m.b || {}; i.x = m.x || 0; i.y = m.y || 0; i.tilt = m.tilt || 0; i.px = m.px; i.py = m.py; i.aim = m.aim;
    } else if (m.t === "e") {
      if (m.k === "down") i.pressed[m.b] = 1;
      else if (m.k === "menu") onMenuKey(p);
      else i.events.push(m);
    } else if (m.t === "using") { i.layout = m.l; }
  }
  function sendLayout(p) {
    var G = currentGame, l = G && scene === "game" ? (G.layout || "classic") : "classic";
    p.send({ t: "layout", l: l, allowed: G && scene === "game" ? (G.layouts || [l]) : ["classic", "stick"], labels: G && scene === "game" ? (G.labels || {}) : { a: "OK", b: t("Atgal", "Back") } });
  }
  function eachPad(f) { Object.keys(pads).forEach(function (k) { f(pads[k]); }); }

  // Keyboard (Mac, testing) and TV remote: P1 = arrows + Enter/Space/Z/X, P2 = WASD + F/G.
  var KEYS = {
    ArrowUp: [0, "up"], ArrowDown: [0, "down"], ArrowLeft: [0, "left"], ArrowRight: [0, "right"], Enter: [0, "a"], " ": [0, "a"], z: [0, "a"], x: [0, "b"], c: [0, "x"], v: [0, "y"],
    w: [1, "up"], s: [1, "down"], a: [1, "left"], d: [1, "right"], f: [1, "a"], g: [1, "b"], r: [1, "x"], t: [1, "y"],
  };
  function keyPad(n) {
    var id = "key" + n;
    if (!pads[id]) { addPad(id, t("Klaviatūra ", "Keyboard ") + (n + 1), "key", function () {}); }
    return pads[id];
  }
  function onKey(e, down) {
    if (remote) { // the Freestyle's remote controls the Mac's menu too
      if (down && (e.keyCode === 10009 || e.key === "Escape")) { stopRemote(); e.preventDefault(); return; }
      if (remote.ch && remote.ch.readyState === "open") remote.ch.send(JSON.stringify({ t: "key", key: e.key, code: e.keyCode, down: down }));
      e.preventDefault(); return;
    }
    handleKey(e.key, e.keyCode, down) && e.preventDefault();
  }
  function handleKey(key, code, down) {
    if (code === 10009 || key === "Escape" || key === "Backspace") { if (down) backKey(); return true; }
    var k = KEYS[key] || KEYS[key && key.toLowerCase()]; if (!k) return false;
    var p = keyPad(k[0]), i = p.input;
    if (down) { if (!i.b[k[1]]) i.pressed[k[1]] = 1; i.b[k[1]] = 1; } else delete i.b[k[1]];
    i.x = (i.b.right ? 1 : 0) - (i.b.left ? 1 : 0); i.y = (i.b.down ? 1 : 0) - (i.b.up ? 1 : 0);
    i.tilt = i.x;
    if (down && k[1] === "a" && currentGame && currentGame.layout === "sling") i.events.push({ k: "fire", a: 0.8, p: 0.6 });
    if (down && k[1] === "a" && currentGame && currentGame.layout === "wand") i.events.push({ k: "cast", px: i.px, py: i.py });
    return true;
  }
  function backKey() {
    if (scene === "game") { paused = !paused; pauseSel = 0; }
    else if (scene === "join") scene = joinBack;
    else if (scene === "menu") { if (window.Ponas) window.Ponas.close(); else if (history.length > 1 && kind === "freestyle") history.back(); }
  }
  function onMenuKey() { if (scene === "game") { paused = !paused; pauseSel = 0; } }

  // ---------- touch controls on the screen itself (tablet without a phone) ----------
  // The touch overlay is one more pad: it gets the same layout/choices messages a phone gets and
  // feeds the same input. It joins on the first touch in a game.
  var touchable = q.get("touch") === "1" || (q.get("touch") !== "0" && (navigator.maxTouchPoints > 0 || "ontouchstart" in window) && kind !== "mac" && kind !== "pc");
  var touchUi = null, touchLayout = null, touchHeld = {}, touchPtr = {};
  function touchPad() {
    if (!pads.touch) addPad("touch", t("Planšetė", "Tablet"), "touch", touchSend);
    return pads.touch;
  }
  function touchSend(m) {
    if (m.t === "layout") { touchLayout = m.l; buildTouch(); }
    else if (m.t === "choices") touchChoices(m.text, m.choices || []);
    else if (m.t === "buzz") { try { navigator.vibrate && navigator.vibrate(m.ms || 40); } catch (e) { /* ignore */ } }
  }
  function touchVisible() {
    if (!touchable || scene !== "game" || remote) return false;
    var p = pads.touch; if (p) return p.player != null;
    return slots.indexOf(null) >= 0; // a free seat: show the controls, the first touch takes it
  }
  function buildTouch() {
    var box = document.getElementById("touch"); if (!box) return;
    box.innerHTML = ""; touchHeld = {}; touchPtr = {};
    var show = touchVisible(); box.style.display = show ? "block" : "none"; if (!show) return;
    var l = (pads.touch && touchLayout) || (currentGame && currentGame.layout) || "classic";
    var vw = innerWidth, vh = innerHeight, s = Math.round(Math.min(vh * 0.15, vw * 0.09, 96)), m = Math.round(s * 0.35);
    var labels = (currentGame && currentGame.labels) || {};
    function btn(k, x, y, size, text, cls) {
      var d = document.createElement("div"); d.className = "tb " + (cls || ""); d.dataset.k = k;
      d.style.cssText = "left:" + (x - size / 2) + "px;top:" + (y - size / 2) + "px;width:" + size + "px;height:" + size + "px;font-size:" + Math.round(size * 0.38) + "px";
      d.innerHTML = text + (labels[k] ? "<small>" + labels[k] + "</small>" : ""); box.appendChild(d); return d;
    }
    var by = vh - m - s * 1.1;
    if (l === "sling" || l === "wand") {
      var sf = document.createElement("div"); sf.className = "surface"; sf.dataset.k = l === "wand" ? "_wand" : "_aim"; if (window.Ponas) sf.style.top = "72px"; box.appendChild(sf);
      if (l === "sling") { btn("left", m + s / 2, by, s, "◀"); btn("right", m + s * 1.7, by, s, "▶"); btn("y", m + s * 1.1, by - s * 1.2, s * 0.8, "⤒", "g"); btn("x", vw - m - s / 2, by, s * 0.8, "🔁", "b"); }
      else btn("b", vw - m - s / 2, by, s * 0.8, "B", "o");
    } else if (l === "wheel") {
      btn("left", m + s * 0.6, by, s * 1.2, "◀"); btn("right", m + s * 2.0, by, s * 1.2, "▶");
      btn("a", vw - m - s * 0.65, by, s * 1.3, "⛽", "g"); btn("b", vw - m - s * 2.1, by + s * 0.1, s, "🛑", "r");
    } else {
      var cx = m + s * 1.3, cy = by - s * 0.15;
      btn("up", cx, cy - s, s, "▲"); btn("down", cx, cy + s * 0.9, s, "▼"); btn("left", cx - s, cy, s, "◀"); btn("right", cx + s, cy, s, "▶");
      btn("a", vw - m - s * 0.6, cy, s * 1.2, "A", "r"); btn("b", vw - m - s * 1.9, cy + s * 0.6, s, "B", "o");
      btn("x", vw - m - s * 1.9, cy - s * 0.75, s * 0.75, "X", "bl"); btn("y", vw - m - s * 0.6, cy - s * 1.25, s * 0.75, "Y", "g");
    }
    var pz = btn("_pause", vw / 2, vh - m - s * 0.3, s * 0.6, "⏸", "p"); pz.style.opacity = 0.7;
    if (pads.touch) pads.touch.input.layout = l;
  }
  function touchTarget(x, y) {
    var box = document.getElementById("touch"), hit = null;
    Array.prototype.forEach.call(box.querySelectorAll(".tb"), function (d) { var r = d.getBoundingClientRect(), pad = 10; if (x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad) hit = d.dataset.k; });
    if (hit) return hit;
    var sf = box.querySelector(".surface"); return sf ? sf.dataset.k : null;
  }
  function canvasPoint(x, y) { var r = canvas.getBoundingClientRect(); return { px: Math.max(0, Math.min(1, (x - r.left) / r.width)), py: Math.max(0, Math.min(1, (y - r.top) / r.height)) }; }
  function touchUpdate() {
    var p = touchPad(), i = p.input, held = {};
    Object.keys(touchPtr).forEach(function (id) { var k = touchPtr[id].k; if (k === "_wand") held.a = 1; else if (k && k[0] !== "_") held[k] = 1; });
    for (var k in held) if (!i.b[k]) i.pressed[k] = 1;
    i.b = held; i.x = (held.right ? 1 : 0) - (held.left ? 1 : 0); i.y = (held.down ? 1 : 0) - (held.up ? 1 : 0); i.tilt = i.x;
    var box = document.getElementById("touch");
    Array.prototype.forEach.call(box.querySelectorAll(".tb"), function (d) { d.classList.toggle("on", !!held[d.dataset.k]); });
  }
  function onTouchDown(e) {
    if (!touchVisible()) return;
    e.preventDefault(); unlockAudio();
    var p = touchPad(); if (p.player == null) return;
    var k = touchTarget(e.clientX, e.clientY); if (!k) return;
    if (k === "_pause") { onMenuKey(); return; }
    touchPtr[e.pointerId] = { k: k, x0: e.clientX, y0: e.clientY };
    if (k === "_wand") { var c = canvasPoint(e.clientX, e.clientY); p.input.px = c.px; p.input.py = c.py; p.input.events.push({ t: "e", k: "cast", px: c.px, py: c.py }); p.input.pressed.a = 1; }
    if (k === "_aim") p.input.aim = { a: 0.8, p: 0 };
    touchUpdate();
  }
  function onTouchMove(e) {
    var tp = touchPtr[e.pointerId]; if (!tp) return; e.preventDefault();
    var p = pads.touch; if (!p) return;
    if (tp.k === "_wand") { var c = canvasPoint(e.clientX, e.clientY); p.input.px = c.px; p.input.py = c.py; return; }
    if (tp.k === "_aim") {
      // Slingshot: drag back from where you touched; the shot flies the other way.
      var dx = tp.x0 - e.clientX, dy = tp.y0 - e.clientY, max = Math.min(innerHeight * 0.45, 240);
      p.input.aim = { a: Math.round(Math.atan2(-dy, dx) * 100) / 100, p: Math.round(Math.min(1, Math.hypot(dx, dy) / max) * 100) / 100 };
      return;
    }
    var k = touchTarget(e.clientX, e.clientY); if (k && k[0] !== "_" && k !== tp.k) { tp.k = k; touchUpdate(); }
  }
  function onTouchUp(e) {
    var tp = touchPtr[e.pointerId]; if (!tp) return; delete touchPtr[e.pointerId];
    var p = pads.touch;
    if (p && tp.k === "_aim") { var a = p.input.aim; if (a && a.p > 0.08) p.input.events.push({ t: "e", k: "fire", a: a.a, p: a.p }); p.input.aim = null; }
    touchUpdate();
  }
  function touchChoices(text, list) {
    var box = document.getElementById("tchoices"); if (!box) return;
    if (!list.length || !touchVisible()) { box.style.display = "none"; return; }
    box.innerHTML = (text ? "<p>" + String(text).replace(/</g, "&lt;") + "</p>" : "");
    list.forEach(function (c, n) {
      var b = document.createElement("button"); b.textContent = c;
      b.onclick = function () { var p = touchPad(); p.input.events.push({ t: "e", k: "choice", i: n }); box.style.display = "none"; };
      box.appendChild(b);
    });
    box.style.display = "flex";
  }

  // ---------- input API for games ----------
  function playerInput(n) {
    var id = slots[n]; var p = id && pads[id];
    // Keyboard 1 drives P1 when no pad sits there; keyboard 2 drives P2.
    if (!p) p = pads["key" + n];
    return p ? p.input : blankInput();
  }
  function anyPressed(k) {
    var hit = false; eachPad(function (p) { if (p.input.pressed[k]) hit = true; }); return hit;
  }
  function clearPressed() { eachPad(function (p) { p.input.pressed = {}; }); }
  function clearEvents() { eachPad(function (p) { p.input.events = []; }); }

  // ---------- sound ----------
  function ctx() {
    if (audio) return audio;
    try {
      audio = new (window.AudioContext || window.webkitAudioContext)();
      master = audio.createGain(); master.gain.value = 0.5; master.connect(audio.destination);
      if (audio.createMediaStreamDestination) { streamDest = audio.createMediaStreamDestination(); master.connect(streamDest); }
    } catch (e) { audio = null; }
    return audio;
  }
  function tone(freq, dur, type, vol, delay, slide) {
    var a = ctx(); if (!a || a.state !== "running") { if (a && a.state === "suspended") a.resume(); return; }
    var o = a.createOscillator(), v = a.createGain(), t0 = a.currentTime + (delay || 0);
    o.type = type || "square"; o.frequency.setValueAtTime(freq, t0);
    if (slide) o.frequency.exponentialRampToValueAtTime(Math.max(30, slide), t0 + dur);
    v.gain.setValueAtTime(vol || 0.15, t0); v.gain.exponentialRampToValueAtTime(0.001, t0 + dur);
    o.connect(v); v.connect(master); o.start(t0); o.stop(t0 + dur + 0.02);
  }
  function noise(dur, vol) {
    var a = ctx(); if (!a || a.state !== "running") return;
    var n = Math.floor(a.sampleRate * dur), buf = a.createBuffer(1, n, a.sampleRate), d = buf.getChannelData(0);
    for (var i = 0; i < n; i++) d[i] = (Math.random() * 2 - 1) * (1 - i / n);
    var s = a.createBufferSource(), v = a.createGain(); s.buffer = buf; v.gain.value = vol || 0.3; s.connect(v); v.connect(master); s.start();
  }
  function sfx(name) {
    switch (name) {
      case "jump": tone(320, 0.18, "square", 0.12, 0, 640); break;
      case "coin": tone(988, 0.08, "square", 0.1); tone(1319, 0.2, "square", 0.1, 0.08); break;
      case "hit": tone(200, 0.25, "sawtooth", 0.15, 0, 60); break;
      case "boom": noise(0.6, 0.45); tone(90, 0.5, "sine", 0.3, 0, 30); break;
      case "zap": tone(1400, 0.15, "triangle", 0.12, 0, 300); break;
      case "select": tone(660, 0.06, "square", 0.08); break;
      case "ok": tone(523, 0.08, "square", 0.1); tone(784, 0.12, "square", 0.1, 0.08); break;
      case "join": tone(440, 0.1, "triangle", 0.15); tone(880, 0.15, "triangle", 0.15, 0.1); break;
      case "win": [523, 659, 784, 1047].forEach(function (f, i) { tone(f, 0.18, "square", 0.1, i * 0.12); }); break;
      case "lose": [392, 330, 262].forEach(function (f, i) { tone(f, 0.25, "triangle", 0.12, i * 0.18); }); break;
    }
  }
  function unlockAudio() { var a = ctx(); if (a && a.state === "suspended") a.resume(); }

  // ---------- networking: pads connect straight to this screen ----------
  function startNet() {
    lobby = new PlayNet.Lobby(me);
    lobby.on(function (list, host, failed) { if (!failed) { devices = list; bestHost = list.filter(function (d) { return d.role === "host" && d.id !== me.id; })[0] || null; } });
    lobby.start(10000);
    mail = new PlayNet.Mailbox(me.id);
    mail.on("hello", function (from, data) {
      var link = PlayNet.offer(mail, from, {});
      var pending = { link: link, name: (data && data.name) || "Player", kind: data && data.kind };
      offers[from] = pending;
      link.channel.onopen = function () { attachPad(from, pending.name, pending.kind, link.pc, link.channel); };
    });
    mail.on("answer", function (from, data) {
      if (offers[from]) { offers[from].link.accept(data); remember(from, offers[from].name, offers[from].kind, PlayNet.fpOf(data && data.sdp)); delete offers[from]; }
      else if (serving && serving.screenId === from && serving.accept) { serving.accept(data); }
    });
    mail.on("bye", function (from) { if (pads[from] && pads[from].pc) try { pads[from].pc.close(); } catch (e) { /* ignore */ } removePad(from); });
    // A screen asks this host to run the games (host mode).
    mail.on("host-req", function (from) { if (me.role === "host") serveScreen(from); });
    mail.on("offer", function (from, data) { if (data && data.meta && data.meta.host) acceptStream(from, data); });
    mail.start(1500);
  }
  var offers = {};
  function attachPad(from, name, kindName, pc, ch) {
    if (pads[from] && pads[from].pc && pads[from].pc !== pc) try { pads[from].pc.close(); } catch (e) { /* ignore */ }
    var p = addPad(from, name, kindName, function (m) { if (ch.readyState === "open") ch.send(JSON.stringify(m)); });
    p.pc = pc;
    ch.onmessage = function (e) {
      var m = JSON.parse(e.data);
      if (m.t === "hello" && m.name && m.name !== p.name) { p.name = m.name; remember(from, m.name, m.kind); }
      if (remote) return forwardToHost(from, m); padMessage(p, m);
    };
    ch.onclose = function () { if (pads[from] && pads[from].pc === pc) { removePad(from); if (remote) forwardToHost(from, { t: "gone" }); } refreshWaits(); };
    if (remote) forwardToHost(from, { t: "hello", name: p.name, kind: p.kind });
    if (scene === "join" && joinedPhones() > 0) scene = joinBack;
    refreshWaits();
  }

  // ---------- pairing without internet ----------
  // Pads that paired once online are remembered with their certificate fingerprint. For each of
  // them the screen keeps one connection waiting, and its QR code carries everything the phone
  // needs to connect straight to it — no server.
  var known = []; try { known = JSON.parse(localStorage.getItem("play:known") || "[]"); } catch (e) { known = []; }
  var waits = {}, myFp = null, joinLink = "", qrImg = null, qrFor = "", waitTimer = null, joinBack = "menu";
  function remember(id, name, kindName, fp) {
    var old = known.filter(function (k) { return k.id === id; })[0] || {};
    known = [{ id: id, name: name || old.name || "Player", kind: kindName || old.kind, fp: fp || old.fp, last: Date.now() }]
      .concat(known.filter(function (k) { return k.id !== id; })).filter(function (k) { return k.fp; }).slice(0, 6);
    try { localStorage.setItem("play:known", JSON.stringify(known)); } catch (e) { /* ignore */ }
    refreshWaits();
  }
  function refreshWaits() {
    clearTimeout(waitTimer); waitTimer = setTimeout(doRefreshWaits, 300);
  }
  function doRefreshWaits() {
    PlayNet.cert().then(function (cert) {
      var want = known.filter(function (k) { return !pads[k.id]; }).slice(0, 4);
      Object.keys(waits).forEach(function (id) {
        if (!want.some(function (k) { return k.id === id; }) || (waits[id] && Date.now() - waits[id].made > 10 * 60000)) { try { waits[id] && waits[id].pc.close(); } catch (e) { /* ignore */ } delete waits[id]; }
      });
      return Promise.all(want.filter(function (k) { return !waits[k.id]; }).map(function (k) {
        waits[k.id] = null;
        return PlayNet.waitFor(k, cert).then(function (w) {
          if (!w) { delete waits[k.id]; return; }
          w.made = Date.now(); waits[k.id] = w; myFp = w.fp;
          w.channel.onopen = function () { delete waits[k.id]; attachPad(k.id, k.name, k.kind, w.pc, w.channel); remember(k.id, k.name, k.kind); };
          w.pc.onconnectionstatechange = function () { if (w.pc.connectionState === "failed" && waits[k.id] === w) { delete waits[k.id]; refreshWaits(); } };
        });
      }));
    }).then(updateJoinLink).catch(function (e) { console.warn(e); updateJoinLink(); });
  }
  function updateJoinLink() {
    var list = Object.keys(waits).map(function (id) { return waits[id] && waits[id].entry; }).filter(Boolean);
    joinLink = PlayNet.joinUrl(me, list, myFp);
  }
  function joinedPhones() { return Object.keys(pads).filter(function (k) { return pads[k].kind !== "key" && pads[k].kind !== "touch"; }).length; }
  function qrCanvas() {
    if (!joinLink || !window.qrcode) return null;
    if (qrFor === joinLink && qrImg) return qrImg;
    try {
      var q = window.qrcode(0, "L"); q.addData(joinLink); q.make();
      var n = q.getModuleCount(), c = document.createElement("canvas"), cx; c.width = c.height = n + 8; cx = c.getContext("2d");
      cx.fillStyle = "#fff"; cx.fillRect(0, 0, n + 8, n + 8); cx.fillStyle = "#000";
      for (var r = 0; r < n; r++) for (var k = 0; k < n; k++) if (q.isDark(r, k)) cx.fillRect(k + 4, r + 4, 1, 1);
      qrImg = c; qrFor = joinLink;
    } catch (e) { console.warn("qr", e); qrImg = null; }
    return qrImg;
  }

  // ---------- host mode: this device runs the game and streams it ----------
  function serveScreen(screenId) {
    if (serving) try { serving.pc.close(); } catch (e) { /* ignore */ }
    var stream = canvas.captureStream ? canvas.captureStream(30) : null;
    if (!stream) return;
    ctx(); if (streamDest) streamDest.stream.getAudioTracks().forEach(function (tr) { stream.addTrack(tr); });
    var link = PlayNet.offer(mail, screenId, { stream: stream, meta: { host: true, name: me.name } });
    serving = { pc: link.pc, ch: link.channel, screenId: screenId, accept: link.accept, stream: stream, pads: {} };
    var s = serving;
    link.channel.onopen = function () { toast(t("Rodoma ekrane", "Streaming to the screen")); if (master) master.gain.value = 0.5; };
    link.channel.onmessage = function (e) {
      var m = JSON.parse(e.data);
      if (m.t === "key") { handleKey(m.key, m.code, m.down); return; }
      if (m.t === "pad") {
        var id = "r-" + m.id, inner = m.m;
        if (inner.t === "hello") addPad(id, inner.name, inner.kind, function (out) { if (s.ch.readyState === "open") s.ch.send(JSON.stringify({ t: "topad", id: m.id, m: out })); });
        else if (inner.t === "gone") removePad(id);
        else if (pads[id]) padMessage(pads[id], inner);
      }
      if (m.t === "end") stopServing();
    };
    link.channel.onclose = stopServing;
    // Lower the video bitrate need: 640×360 at 30 fps is light on the LAN.
    link.pc.getSenders().forEach(function (snd) {
      if (snd.track && snd.track.kind === "video" && snd.getParameters) { var pr = snd.getParameters(); pr.encodings = pr.encodings && pr.encodings.length ? pr.encodings : [{}]; pr.encodings[0].maxBitrate = 2500000; try { snd.setParameters(pr); } catch (e) { /* ignore */ } }
    });
  }
  function stopServing() {
    if (!serving) return; var s = serving; serving = null;
    Object.keys(pads).forEach(function (k) { if (k.indexOf("r-") === 0) removePad(k); });
    try { s.pc.close(); } catch (e) { /* ignore */ }
    toast(t("Ekranas atsijungė", "Screen disconnected"));
  }
  /** Retro emulator: stream its canvas instead of the console canvas. */
  function streamCanvas(c) {
    if (!serving || !c || !c.captureStream) return;
    var tr = c.captureStream(30).getVideoTracks()[0];
    serving.pc.getSenders().forEach(function (snd) { if (snd.track && snd.track.kind === "video") snd.replaceTrack(tr); });
  }
  function restoreStream() { if (serving) streamCanvas(canvas); }

  // ---------- remote mode: this screen shows a host's picture ----------
  function runOnHost(h) {
    if (!h) return;
    toast(t("Jungiamasi prie ", "Connecting to ") + h.name + "…");
    mail.hurry(20000);
    mail.send(h.id, "host-req", { name: me.name }).catch(function () { toast(t("Nėra interneto", "No internet")); });
  }
  function acceptStream(from, data) {
    var video = document.getElementById("remote");
    var link = PlayNet.answer(mail, from, data, function (stream) { video.srcObject = stream; video.style.display = "block"; video.play().catch(function () { video.muted = true; video.play(); }); });
    remote = { pc: link.pc, hostId: from, name: (data.meta && data.meta.name) || "Mac" };
    link.channel.then(function (ch) {
      remote.ch = ch;
      ch.onopen = function () {
        if (current && current.end) current.end(); current = null; currentGame = null; scene = "menu";
        if (master) master.gain.value = 0; // the host's sound comes with the video
        // Pads already here move to the host.
        eachPad(function (p) { if (p.kind !== "key") forwardToHost(p.id, { t: "hello", name: p.name, kind: p.kind }); });
      };
      ch.onmessage = function (e) {
        var m = JSON.parse(e.data);
        if (m.t === "topad" && pads[m.id]) pads[m.id].send(m.m);
      };
      ch.onclose = stopRemote;
    });
    link.pc.onconnectionstatechange = function () { if (link.pc.connectionState === "failed") { toast(t("Nepavyko prisijungti prie Mac", "Could not reach the Mac")); stopRemote(); } };
  }
  function forwardToHost(id, m) { if (remote && remote.ch && remote.ch.readyState === "open") remote.ch.send(JSON.stringify({ t: "pad", id: id, m: m })); }
  function stopRemote() {
    if (!remote) return; var r = remote; remote = null;
    try { if (r.ch && r.ch.readyState === "open") r.ch.send(JSON.stringify({ t: "end" })); r.pc.close(); } catch (e) { /* ignore */ }
    var v = document.getElementById("remote"); v.style.display = "none"; v.srcObject = null;
    if (master) master.gain.value = 0.5;
    eachPad(function (p) { p.send({ t: "hi", player: p.player, color: p.player != null ? COLORS[p.player] : "#555" }); sendLayout(p); });
    toast(t("Vėl žaidžiama čia", "Playing here again"));
  }

  // ---------- menu ----------
  function menuItems() {
    var items = [{ join: true }].concat(games.map(function (G) { return { game: G }; }));
    var h = bestHost && !remote && me.role !== "host" ? bestHost : null;
    if (h) items.unshift({ host: h });
    items.push({ lang: true });
    return items;
  }
  function startGame(G) {
    scene = "game"; paused = false; currentGame = G; clearPressed(); clearEvents(); touchLayout = null;
    eachPad(sendLayout); buildTouch();
    current = G.create(api());
    sfx("ok");
  }
  function quitGame() {
    if (current && current.end) current.end();
    current = null; currentGame = null; scene = "menu"; paused = false;
    eachPad(function (p) { sendLayout(p); p.send({ t: "choices", choices: [] }); });
    buildTouch();
    restoreStream();
  }
  function api() {
    return {
      W: W, H: H, lang: lang, t: t,
      players: function () { return [0, 1].map(function (n) { var id = slots[n], p = id && pads[id]; return { index: n, name: p ? p.name : (pads["key" + n] ? pads["key" + n].name : null), color: COLORS[n], joined: !!(p || pads["key" + n]) }; }); },
      input: playerInput,
      sfx: sfx, tone: tone, noise: noise, audio: ctx, out: function () { ctx(); return master; },
      buzz: function (n, ms) { var id = slots[n]; if (id && pads[id]) pads[id].send({ t: "buzz", ms: ms || 40 }); },
      choices: function (n, text, list) { var id = slots[n]; if (id && pads[id]) pads[id].send({ t: "choices", text: text, choices: list }); },
      setLayout: function (l, labels) { if (currentGame) { currentGame.layout = l; if (labels) currentGame.labels = labels; eachPad(sendLayout); } },
      quit: quitGame,
      streamCanvas: streamCanvas, restoreStream: restoreStream,
      toast: toast,
    };
  }

  function updateMenu() {
    var items = menuItems(), cols = 4;
    var nav = function (k) { var hit = false; eachPad(function (p) { if (p.input.pressed[k]) hit = true; }); return hit; };
    if (nav("right")) { menuSel = Math.min(items.length - 1, menuSel + 1); sfx("select"); }
    if (nav("left")) { menuSel = Math.max(0, menuSel - 1); sfx("select"); }
    if (nav("down")) { menuSel = Math.min(items.length - 1, menuSel + cols); sfx("select"); }
    if (nav("up")) { menuSel = Math.max(0, menuSel - cols); sfx("select"); }
    menuSel = Math.min(menuSel, items.length - 1);
    if (nav("a") || nav("start")) choose(items[menuSel]);
  }
  function choose(it) {
    if (!it) return;
    unlockAudio();
    if (it.join) { joinBack = "menu"; scene = "join"; sfx("select"); }
    else if (it.host) runOnHost(it.host);
    else if (it.lang) { lang = lang === "lt" ? "en" : "lt"; localStorage.setItem("play:lang", lang); sfx("select"); }
    else startGame(it.game);
  }
  var cardRects = [];
  function drawMenu(now) {
    var bg = g.createLinearGradient(0, 0, 0, H); bg.addColorStop(0, "#1b1640"); bg.addColorStop(1, "#0b0a18"); g.fillStyle = bg; g.fillRect(0, 0, W, H);
    for (var i = 0; i < 40; i++) { var sx = (i * 97 + now * 0.01 * (1 + i % 3)) % W, sy = (i * 53) % 170; g.fillStyle = "rgba(255,255,255," + (0.2 + (i % 5) * 0.1) + ")"; g.fillRect(sx, sy, 2, 2); }
    g.textAlign = "left"; g.fillStyle = "#fff"; g.font = "bold 26px system-ui, sans-serif";
    // Keep the top 72 px calm inside the Ponas app (its pause/close buttons sit there).
    var top = window.Ponas ? 74 : 18;
    g.fillText("🎮 Play", 22, top + 24);
    g.font = "12px system-ui, sans-serif"; g.fillStyle = "#a9a3c9";
    var url = (location.host.indexOf("vercel.app") > 0 ? location.host : "map-pal-mike-base.vercel.app") + "/play";
    g.fillText("📱 " + url + " → “" + me.name + "” (" + me.room + ")", 22, top + 44);
    // players
    for (var n = 0; n < 2; n++) {
      var id = slots[n], p = (id && pads[id]) || pads["key" + n];
      var x = W - 258 + n * 124, y = top + 4;
      g.fillStyle = p ? COLORS[n] : "#2b2742"; roundRect(x, y, 116, 30, 10); g.fill();
      g.fillStyle = "#fff"; g.font = "bold 13px system-ui, sans-serif";
      g.fillText((p ? p.name : "P" + (n + 1) + t(": laukia", ": waiting")).slice(0, 14), x + 9, y + 20);
    }
    var items = menuItems(), cols = 4, cw = 142, ch = window.Ponas ? 86 : 108, gap = 10, x0 = (W - (cols * cw + (cols - 1) * gap)) / 2, y0 = top + 64;
    var rows = Math.ceil(items.length / cols), maxRows = Math.floor((H - y0 - 8) / (ch + gap));
    var firstRow = Math.max(0, Math.floor(menuSel / cols) - maxRows + 1);
    cardRects = [];
    items.forEach(function (it, i) {
      var r = Math.floor(i / cols) - firstRow; if (r < 0 || r >= maxRows) return;
      var x = x0 + (i % cols) * (cw + gap), y = y0 + r * (ch + gap), sel = i === menuSel;
      cardRects.push({ i: i, x: x, y: y, w: cw, h: ch });
      var color = it.game ? it.game.color : it.host ? "#7c5cff" : it.join ? "#2f8f83" : "#444";
      g.fillStyle = sel ? color : "#221e38"; roundRect(x, y, cw, ch, 14); g.fill();
      if (sel) { g.strokeStyle = "#fff"; g.lineWidth = 3; roundRect(x, y, cw, ch, 14); g.stroke(); }
      g.textAlign = "center"; g.font = (window.Ponas ? 30 : 38) + "px system-ui, sans-serif"; g.fillStyle = "#fff";
      g.fillText(it.game ? it.game.icon : it.host ? "💻" : it.join ? "📱" : "🌐", x + cw / 2, y + ch * 0.48);
      g.font = "bold 14px system-ui, sans-serif";
      g.fillText(it.game ? (it.game.title[lang] || it.game.title.en) : it.host ? t("Žaisti per ", "Run on ") + it.host.name : it.join ? t("Prijungti telefoną", "Add a phone") : (lang === "lt" ? "Kalba: LT" : "Language: EN"), x + cw / 2, y + ch * 0.74);
      g.font = "11px system-ui, sans-serif"; g.fillStyle = sel ? "#fff" : "#8c86ad";
      g.fillText(it.game ? (it.game.min === it.game.max ? it.game.max : it.game.min + "–" + it.game.max) + t(" žaid. · ", " pl. · ") + padName(it.game.layout) : it.host ? t("galingesnis", "more power") : it.join ? t("QR kodas", "QR code") : "LT / EN", x + cw / 2, y + ch * 0.9);
      g.textAlign = "left";
    });
    if (rows > maxRows) { g.fillStyle = "#8c86ad"; g.font = "12px system-ui"; g.fillText("▼", W - 20, H - 10); }
    if (!lobby || !lobby.online) { g.fillStyle = "#f5a524"; g.font = "12px system-ui"; g.fillText(t("Be interneto: telefone 📷 nuskenuok QR (📱 kortelė)", "No internet: scan the QR in the phone's 📷 (📱 card)"), 22, H - 10); }
    if (me.role === "host") { g.fillStyle = "#30a46c"; g.font = "12px system-ui"; g.textAlign = "right"; g.fillText(serving ? t("Rodoma kitame ekrane", "Streaming to another screen") : t("Šis Mac gali žaisti už kitus ekranus", "This Mac can run games for other screens"), W - 12, H - 10); g.textAlign = "left"; }
  }
  function padName(l) { return { classic: "🕹️", wheel: "🛞", sling: "🏹", stick: "🫧", wand: "🪄" }[l] || "🕹️"; }
  function roundRect(x, y, w, h, r) { g.beginPath(); g.moveTo(x + r, y); g.arcTo(x + w, y, x + w, y + h, r); g.arcTo(x + w, y + h, x, y + h, r); g.arcTo(x, y + h, x, y, r); g.arcTo(x, y, x + w, y, r); g.closePath(); }

  function updateJoin() {
    var hit = false; ["a", "b", "start", "left", "right", "up", "down"].forEach(function (k) { if (anyPressed(k)) hit = true; });
    if (hit) { scene = joinBack; sfx("select"); }
  }
  function drawJoin(now) {
    var bg = g.createLinearGradient(0, 0, 0, H); bg.addColorStop(0, "#10302c"); bg.addColorStop(1, "#0b0a18"); g.fillStyle = bg; g.fillRect(0, 0, W, H);
    var top = window.Ponas ? 74 : 16, size = Math.min(H - top - 16, 300), qx = 20, qy = top;
    var img = qrCanvas();
    if (img) { g.imageSmoothingEnabled = false; g.drawImage(img, qx, qy, size, size); g.imageSmoothingEnabled = true; }
    else { g.fillStyle = "#222"; roundRect(qx, qy, size, size, 12); g.fill(); g.fillStyle = "#aaa"; g.font = "14px system-ui"; g.textAlign = "center"; g.fillText(t("Ruošiama…", "Getting ready…"), qx + size / 2, qy + size / 2); g.textAlign = "left"; }
    var x = qx + size + 22, y = top + 26, wrapW = W - x - 14;
    g.fillStyle = "#fff"; g.font = "bold 22px system-ui"; g.fillText(t("Prijunk telefoną", "Add a phone"), x, y);
    g.font = "14px system-ui"; g.fillStyle = "#cfe9e4";
    var lines = [
      t("1. Nuskenuok telefono kamera.", "1. Scan it with the phone camera."),
      t("2. Įrašyk vardą — tu žaidėjas.", "2. Type your name — you're a player."),
      "",
      t("Be interneto: Play valdiklyje", "No internet: in the Play pad"),
      t("spausk 📷 Skenuoti. Veikia telefonams,", "tap 📷 Scan. Works for phones"),
      t("jau jungtiems čia su internetu.", "that joined here once online."),
    ];
    lines.forEach(function (l, i) { g.fillText(l, x, y + 30 + i * 20); });
    var ready = known.filter(function (k) { return waits[k.id] || pads[k.id]; });
    g.fillStyle = "#8fd6c8"; g.font = "bold 13px system-ui";
    g.fillText(ready.length ? t("Paruošta be interneto: ", "Ready offline: ") + ready.map(function (k) { return (pads[k.id] ? "✓ " : "") + k.name; }).join(", ").slice(0, 60) : t("Dar nėra telefonų be interneto", "No phones ready offline yet"), x, y + 30 + lines.length * 20 + 10, wrapW);
    g.fillStyle = "#8c86ad"; g.font = "12px system-ui"; g.fillText(t("Bet koks mygtukas — atgal", "Any button — back"), x, H - 14);
  }
  function drawPause() {
    g.fillStyle = "rgba(0,0,0,.65)"; g.fillRect(0, 0, W, H);
    var opts = [t("Tęsti", "Resume"), t("Į meniu", "Quit to menu")];
    g.textAlign = "center"; g.font = "bold 30px system-ui"; g.fillStyle = "#fff"; g.fillText(t("Pauzė", "Paused"), W / 2, 120);
    opts.forEach(function (o, i) { g.fillStyle = i === pauseSel ? "#7c5cff" : "#2b2742"; roundRect(W / 2 - 110, 150 + i * 60, 220, 46, 12); g.fill(); g.fillStyle = "#fff"; g.font = "bold 20px system-ui"; g.fillText(o, W / 2, 180 + i * 60); });
    g.textAlign = "left";
    if (anyPressed("up") || anyPressed("down")) pauseSel = 1 - pauseSel;
    if (anyPressed("a") || anyPressed("start")) { if (pauseSel === 0) paused = false; else quitGame(); }
  }

  // ---------- loop ----------
  var last = 0, worker = null, rafOn = false;
  function schedule() { if (!rafOn && !document.hidden) { rafOn = true; requestAnimationFrame(function (n) { rafOn = false; frame(n); }); } }
  function frame(now) {
    schedule();
    // The kid tablet (weak GPU) draws at most 30 frames a second.
    if (kind === "tablet" && now - last < 30) return;
    var dt = Math.min(0.05, (now - last) / 1000 || 0.016); last = now;
    if (window.Ponas && window.Ponas.paused) return;
    if (remote) { clearPressed(); return; } // the host draws
    g.setTransform(RES, 0, 0, RES, 0, 0);
    try {
      if (scene === "menu") { updateMenu(); drawMenu(now); }
      else if (scene === "join") { updateJoin(); drawJoin(now); }
      else if (current) {
        if (!paused) { current.update(dt); current.draw(g); } else { current.draw(g); drawPause(); }
      }
    } catch (err) { console.error(err); toast("Error: " + err.message); quitGame(); }
    clearPressed(); clearEvents();
  }

  // ---------- layout ----------
  var RES = 1;
  function fit() {
    var s = Math.min(innerWidth / W, innerHeight / H);
    canvas.style.width = Math.floor(W * s) + "px"; canvas.style.height = Math.floor(H * s) + "px";
    // Draw at the display's real resolution (games still think in 640×360): sharp on the Mac and
    // projector. The weak kid tablet and the streaming host stay at most 2× to save GPU and bandwidth.
    var dpr = window.devicePixelRatio || 1, k = s * dpr;
    k = Math.min(k, kind === "tablet" ? 1.5 : me.role === "host" ? 2 : 3);
    k = Math.max(1, Math.round(k * 4) / 4);
    if (canvas.width !== Math.round(W * k)) { canvas.width = Math.round(W * k); canvas.height = Math.round(H * k); }
    RES = k;
  }
  function toast(msg) {
    var el = document.getElementById("toast"); el.textContent = msg; el.style.display = "block";
    clearTimeout(toast.t); toast.t = setTimeout(function () { el.style.display = "none"; }, 2600);
  }
  // Touch screens (tablet): tap a menu card; tap anywhere in a game = P1 "A" for simple games.
  function onTap(e) {
    unlockAudio();
    var r = canvas.getBoundingClientRect(), x = (e.clientX - r.left) * W / r.width, y = (e.clientY - r.top) * H / r.height;
    if (scene === "join") { scene = joinBack; return; }
    if (scene === "game" && paused) { var yy = y; if (yy >= 150 && yy <= 196) paused = false; else if (yy >= 210 && yy <= 256) quitGame(); return; }
    if (scene === "menu") cardRects.forEach(function (c) { if (x >= c.x && x <= c.x + c.w && y >= c.y && y <= c.y + c.h) { if (menuSel === c.i) choose(menuItems()[c.i]); else menuSel = c.i; } });
  }

  window.PlayConsole = {
    register: function (G) { games.push(G); },
    boot: function () {
      canvas = document.getElementById("c"); g = canvas.getContext("2d");
      fit(); addEventListener("resize", fit);
      addEventListener("keydown", function (e) { unlockAudio(); onKey(e, true); });
      addEventListener("keyup", function (e) { onKey(e, false); });
      canvas.addEventListener("pointerdown", onTap);
      var tbox = document.getElementById("touch");
      if (tbox) {
        tbox.addEventListener("pointerdown", onTouchDown, { passive: false });
        addEventListener("pointermove", onTouchMove, { passive: false });
        addEventListener("pointerup", onTouchUp); addEventListener("pointercancel", onTouchUp);
        addEventListener("resize", buildTouch);
      }
      if (window.tizen && tizen.tvinputdevice) { try { ["MediaPlayPause", "ColorF0Red", "ColorF1Green"].forEach(function (k) { tizen.tvinputdevice.registerKey(k); }); } catch (e) { /* ignore */ } }
      if (window.Ponas) { window.Ponas.onStart(unlockAudio); }
      startNet();
      updateJoinLink(); refreshWaits();
      // First thing on screen: the QR code, so a phone can join at once.
      if (!q.get("nojoin")) scene = "join";
      schedule();
      // A hidden tab gets no animation frames: while this Mac streams to another screen (or its
      // window is covered), a worker keeps the game ticking at ~60 fps.
      document.addEventListener("visibilitychange", function () {
        if (!document.hidden) { if (worker) { worker.terminate(); worker = null; } schedule(); return; }
        try {
          worker = new Worker(URL.createObjectURL(new Blob(["setInterval(function(){postMessage(0)},16)"], { type: "text/javascript" })));
          worker.onmessage = function () { if (document.hidden) frame(performance.now()); };
        } catch (e) { worker = null; }
      });
      if ("serviceWorker" in navigator && location.protocol === "https:" && !window.Ponas) navigator.serviceWorker.register("sw.js").catch(function () { /* ignore */ });
      setTimeout(function () { toast(t("Ekranas ", "Screen ") + me.name + " · " + me.room + " · v" + VERSION); }, 400);
    },
    get joinLink() { return joinLink; },
    get state() { return { scene: scene, known: known.length, waits: Object.keys(waits).filter(function (k) { return waits[k]; }).length, pads: Object.keys(pads).length, slots: slots.slice(), remote: !!remote, serving: !!serving, devices: devices.length, game: currentGame && currentGame.id }; },
    _debug: { pads: pads, startGame: function (id) { var G = games.filter(function (x) { return x.id === id; })[0]; if (G) startGame(G); }, quit: quitGame, runOnHost: function () { runOnHost(bestHost); }, me: me },
  };
})();
