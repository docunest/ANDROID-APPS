// Play console networking: lobby heartbeat + handshake mailbox (cloud), then a direct WebRTC
// link between the devices on the local Wi-Fi. No relay server: game traffic stays local.
(function () {
  var HOST = "https://map-pal-mike-base.vercel.app";
  // Same origin on MapPal itself; the Ponas and Tizen apps call MapPal directly. Tests set play:api.
  var override = null; try { override = localStorage.getItem("play:api"); } catch (e) { /* no storage */ }
  var BASE = override != null ? override : /map-pal[a-z0-9-]*\.vercel\.app$/.test(location.hostname) ? "" : HOST;
  // One public STUN server only helps two devices that hide their local address (iPhone, mDNS)
  // find each other through the router; the game data itself still goes device to device.
  var ICE = [{ urls: "stun:stun.l.google.com:19302" }];

  function uid() {
    var k = "play:id", v = localStorage.getItem(k);
    if (!v) { v = "d" + Math.random().toString(36).slice(2, 10) + Date.now().toString(36).slice(-4); localStorage.setItem(k, v); }
    return v;
  }
  function post(path, body) {
    // text/plain: no CORS preflight from the Ponas and Tizen apps.
    return fetch(BASE + path, { method: "POST", headers: { "Content-Type": "text/plain" }, body: JSON.stringify(body) })
      .then(function (r) { return r.json(); });
  }
  function get(path) { return fetch(BASE + path, { cache: "no-store" }).then(function (r) { return r.json(); }); }

  function guessKind() {
    var ua = navigator.userAgent;
    if (/Tizen|SMART-TV/i.test(ua)) return "freestyle";
    if (/iPhone|Android.*Mobile/i.test(ua)) return "phone";
    if (/Android/i.test(ua)) return "tablet";
    if (/Macintosh/i.test(ua) && navigator.maxTouchPoints > 1) return "tablet"; // iPad
    if (/Macintosh/i.test(ua)) return "mac";
    return "pc";
  }
  function guessPower(kind) {
    var cores = navigator.hardwareConcurrency || 2;
    if (kind === "mac" || kind === "pc") return cores >= 6 ? "high" : "mid";
    return kind === "phone" ? "mid" : "low";
  }

  // ---------- lobby ----------
  function Lobby(me) {
    this.me = me; this.devices = []; this.host = null; this.listeners = []; this.timer = null; this.online = false;
  }
  Lobby.prototype.start = function (every) {
    var self = this;
    var beat = function () {
      post("/api/play/lobby", { device: self.me }).then(function (r) {
        self.online = true; self.devices = r.devices || []; self.host = r.host;
        self.listeners.forEach(function (f) { f(self.devices, self.host); });
      }).catch(function () { self.online = false; self.listeners.forEach(function (f) { f(self.devices, self.host, true); }); });
    };
    beat(); this.beat = beat;
    this.timer = setInterval(beat, every || 10000);
    window.addEventListener("pagehide", function () {
      try { navigator.sendBeacon && navigator.sendBeacon(BASE + "/api/play/lobby", JSON.stringify({ device: Object.assign({}, self.me, { role: "off" }) })); } catch (e) { /* ignore */ }
    });
    return this;
  };
  Lobby.prototype.on = function (f) { this.listeners.push(f); };

  // ---------- mailbox ----------
  function Mailbox(id) { this.id = id; this.handlers = {}; this.fast = 0; this.timer = null; this.busy = false; }
  Mailbox.prototype.on = function (type, f) { this.handlers[type] = f; };
  Mailbox.prototype.send = function (to, type, data) { return post("/api/play/signal", { from: this.id, to: to, type: type, data: data || null }); };
  Mailbox.prototype.hurry = function (ms) { this.fast = Date.now() + (ms || 15000); };
  Mailbox.prototype.start = function (idleMs) {
    var self = this;
    var tick = function () {
      if (self.busy) return schedule();
      self.busy = true;
      get("/api/play/signal?to=" + self.id).then(function (r) {
        (r.messages || []).forEach(function (m) { var h = self.handlers[m.type]; if (h) h(m.from, m.data); });
      }).catch(function () { /* offline: try again */ }).then(function () { self.busy = false; schedule(); });
    };
    var schedule = function () {
      var ms = Date.now() < self.fast ? 600 : (document.hidden ? 8000 : idleMs || 1500);
      self.timer = setTimeout(tick, ms);
    };
    tick();
    return this;
  };

  // ---------- peer ----------
  // Non-trickle ICE: wait for candidates (max 3 s), then send the whole description once.
  function gathered(pc) {
    return new Promise(function (resolve) {
      if (pc.iceGatheringState === "complete") return resolve();
      var done = function () { if (pc.iceGatheringState === "complete") { pc.removeEventListener("icegatheringstatechange", done); resolve(); } };
      pc.addEventListener("icegatheringstatechange", done);
      setTimeout(resolve, 3000);
    });
  }
  function newPc() { return new RTCPeerConnection({ iceServers: ICE }); }

  /** Offerer side. opts: { stream } to send video+audio. Returns { pc, channel, ready: Promise<answerHandler> }. */
  function offer(mailbox, to, opts) {
    var pc = newPc();
    var ch = pc.createDataChannel("play", { ordered: true });
    if (opts && opts.stream) opts.stream.getTracks().forEach(function (t) { pc.addTrack(t, opts.stream); });
    var p = pc.createOffer().then(function (o) { return pc.setLocalDescription(o); })
      .then(function () { return gathered(pc); })
      .then(function () { return mailbox.send(to, "offer", { sdp: pc.localDescription.sdp, meta: (opts && opts.meta) || null }); });
    mailbox.hurry();
    return { pc: pc, channel: ch, sent: p, accept: function (data) { return pc.setRemoteDescription({ type: "answer", sdp: data.sdp }); } };
  }
  /** Answerer side: returns { pc, channel: Promise<RTCDataChannel> }. onTrack(stream) for video. */
  function answer(mailbox, from, data, onTrack) {
    var pc = newPc();
    var chP = new Promise(function (resolve) { pc.ondatachannel = function (e) { resolve(e.channel); }; });
    if (onTrack) pc.ontrack = function (e) { onTrack(e.streams[0] || new MediaStream([e.track])); };
    pc.setRemoteDescription({ type: "offer", sdp: data.sdp })
      .then(function () { return pc.createAnswer(); })
      .then(function (a) { return pc.setLocalDescription(a); })
      .then(function () { return gathered(pc); })
      .then(function () { return mailbox.send(from, "answer", { sdp: pc.localDescription.sdp }); });
    return { pc: pc, channel: chP };
  }
  function localRoute(pc) {
    // "local" when the chosen pair is host/prflx on both sides (device to device), else "router".
    return pc.getStats().then(function (st) {
      var pair = null, cands = {};
      st.forEach(function (r) {
        if (r.type === "candidate-pair" && (r.selected || r.nominated) && r.state === "succeeded") pair = r;
        if (r.type === "local-candidate" || r.type === "remote-candidate") cands[r.id] = r;
      });
      if (!pair) return { rtt: null, kind: "?" };
      var l = cands[pair.localCandidateId], r = cands[pair.remoteCandidateId];
      return { rtt: pair.currentRoundTripTime != null ? Math.round(pair.currentRoundTripTime * 1000) : null, kind: (l && l.candidateType) + "/" + (r && r.candidateType) };
    }).catch(function () { return { rtt: null, kind: "?" }; });
  }

  function name(defaultName) {
    var v = localStorage.getItem("play:name");
    return v || defaultName;
  }

  window.PlayNet = { uid: uid, guessKind: guessKind, guessPower: guessPower, Lobby: Lobby, Mailbox: Mailbox, offer: offer, answer: answer, localRoute: localRoute, name: name, base: BASE, post: post, get: get };
})();
