/* eslint-disable @typescript-eslint/no-this-alias -- plain ES5 prototypes for old TV browsers */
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
  function gathered(pc, maxMs) {
    // Complete, or 1 s after the first candidate (a STUN server that never answers must not stall pairing).
    return new Promise(function (resolve) {
      if (pc.iceGatheringState === "complete") return resolve();
      var early = null;
      var done = function () { if (pc.iceGatheringState === "complete") { pc.removeEventListener("icegatheringstatechange", done); resolve(); } };
      pc.addEventListener("icegatheringstatechange", done);
      pc.addEventListener("icecandidate", function (e) { if (e.candidate && !early) early = setTimeout(resolve, 1000); });
      setTimeout(resolve, maxMs || 2500);
    });
  }
  function newPc(cert, noStun) {
    var cfg = { iceServers: noStun ? [] : ICE };
    if (cert) cfg.certificates = [cert];
    return new RTCPeerConnection(cfg);
  }

  /** Offerer side. opts: { stream } to send video+audio. Returns { pc, channel, ready: Promise<answerHandler> }. */
  function offer(mailbox, to, opts) {
    var pc = newPc();
    var ch = pc.createDataChannel("play", { ordered: true });
    if (opts && opts.stream) opts.stream.getTracks().forEach(function (t) { pc.addTrack(t, opts.stream); });
    var p = pc.createOffer().then(function (o) { return pc.setLocalDescription(o); })
      .then(function () { return gathered(pc); })
      .then(function () { return mailbox.send(to, "offer", { sdp: pc.localDescription.sdp, meta: (opts && opts.meta) || null }); })
      .catch(function (e) { console.warn("offer not sent", e); });
    mailbox.hurry();
    return { pc: pc, channel: ch, sent: p, accept: function (data) { return pc.setRemoteDescription({ type: "answer", sdp: data.sdp }); } };
  }
  /** Answerer side: returns { pc, channel: Promise<RTCDataChannel> }. onTrack(stream) for video. */
  function answer(mailbox, from, data, onTrack, cert) {
    var pc = newPc(cert);
    var chP = new Promise(function (resolve) { pc.ondatachannel = function (e) { resolve(e.channel); }; });
    if (onTrack) pc.ontrack = function (e) { onTrack(e.streams[0] || new MediaStream([e.track])); };
    pc.setRemoteDescription({ type: "offer", sdp: data.sdp })
      .then(function () { return pc.createAnswer(); })
      .then(function (a) { return pc.setLocalDescription(a); })
      .then(function () { return gathered(pc); })
      .then(function () { return mailbox.send(from, "answer", { sdp: pc.localDescription.sdp }); })
      .catch(function (e) { console.warn("answer not sent", e); });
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

  // ---------- remembered pairing (works with no internet) ----------
  // Each device keeps one DTLS certificate for a year (IndexedDB). After one online pairing the
  // screen knows the pad's fingerprint, so later the whole handshake fits in the screen's QR code:
  // the pad builds the screen's offer from the QR and answers with the ICE username/password the
  // screen chose for it. No server is needed; the devices find each other on the local Wi-Fi.
  var certP = null;
  function idb() {
    return new Promise(function (res, rej) {
      var r = indexedDB.open("play", 2);
      r.onupgradeneeded = function () { var db = r.result; ["kv", "roms"].forEach(function (n) { if (!db.objectStoreNames.contains(n)) db.createObjectStore(n); }); };
      r.onsuccess = function () { res(r.result); }; r.onerror = function () { rej(r.error); };
    });
  }
  function kvGet(k) { return idb().then(function (db) { return new Promise(function (res) { var q = db.transaction("kv").objectStore("kv").get(k); q.onsuccess = function () { res(q.result); }; q.onerror = function () { res(undefined); }; }); }).catch(function () { return undefined; }); }
  function kvSet(k, v) { return idb().then(function (db) { return new Promise(function (res) { var tx = db.transaction("kv", "readwrite"); tx.objectStore("kv").put(v, k); tx.oncomplete = function () { res(true); }; tx.onerror = function () { res(false); }; }); }).catch(function () { return false; }); }
  function within(p, ms, fallback) { return Promise.race([p, new Promise(function (res) { setTimeout(function () { res(fallback); }, ms); })]); }
  function cert() {
    if (certP) return certP;
    // Some iPhones never answer indexedDB.open in a Home Screen app: never wait more than 1.5 s,
    // then pair without a remembered certificate (works, just not offline next time).
    certP = within(kvGet("cert"), 1500, undefined).then(function (c) {
      if (c && c.expires > Date.now() + 86400000) return c;
      return RTCPeerConnection.generateCertificate({ name: "ECDSA", namedCurve: "P-256", expires: 365 * 86400000 })
        .then(function (n) { within(kvSet("cert", n), 1500, false); return n; });
    }).catch(function () { return null; });
    certP = within(certP, 4000, null);
    return certP;
  }
  function fpOf(sdp) { var m = /a=fingerprint:sha-256 ([0-9A-Fa-f:]+)/.exec(sdp || ""); return m ? m[1].toUpperCase() : null; }
  function attr(sdp, k) { var m = new RegExp("a=" + k + ":(\\S+)").exec(sdp); return m && m[1]; }
  function rnd(n) { var a = "abcdefghijklmnopqrstuvwxyz0123456789", s = "", r = crypto.getRandomValues(new Uint8Array(n)); for (var i = 0; i < n; i++) s += a[r[i] % 36]; return s; }
  // fingerprint "AB:CD:…" (32 bytes) <-> 43-char base64url, to keep the QR small
  function fpPack(fp) { var b = fp.split(":").map(function (h) { return String.fromCharCode(parseInt(h, 16)); }).join(""); return btoa(b).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, ""); }
  function fpUnpack(s) { var b = atob(s.replace(/-/g, "+").replace(/_/g, "/")); var out = []; for (var i = 0; i < b.length; i++) out.push(("0" + b.charCodeAt(i).toString(16).toUpperCase()).slice(-2)); return out.join(":"); }
  // One 16-char random seed per waiting connection gives both sides' ICE username and password.
  function creds(seed) { return { u: seed.slice(0, 4), w: seed + "-play-s", U: seed.slice(4, 8), W: seed + "-play-p" }; }
  function setCreds(sdp, u, w) { return sdp.replace(/a=ice-ufrag:\S+/g, "a=ice-ufrag:" + u).replace(/a=ice-pwd:\S+/g, "a=ice-pwd:" + w); }
  function sdpLines(lines) { return lines.join("\r\n") + "\r\n"; }
  var HEAD = ["v=0", "o=- 1 2 IN IP4 127.0.0.1", "s=-", "t=0 0", "a=group:BUNDLE 0", "a=msid-semantic: WMS", "m=application 9 UDP/DTLS/SCTP webrtc-datachannel", "c=IN IP4 0.0.0.0"];
  var TAIL = ["a=mid:0", "a=sctp-port:5000", "a=max-message-size:262144"];
  /** Screen: a connection that waits for one remembered pad. Resolves { pc, channel, entry:{i,s,p,h} }. */
  function waitFor(pad, myCert) {
    var pc = newPc(myCert, true), ch = pc.createDataChannel("play", { ordered: true }), seed = rnd(16), c = creds(seed);
    return pc.createOffer().then(function (o) { return pc.setLocalDescription({ type: "offer", sdp: setCreds(o.sdp, c.u, c.w) }); })
      .then(function () { return gathered(pc, 1500); }).then(function () {
        var sdp = pc.localDescription.sdp, m = /a=candidate:\S+ 1 udp \d+ (\S+) (\d+) typ host/.exec(sdp);
        if (!m) { pc.close(); return null; }
        var ans = sdpLines(HEAD.concat(["a=ice-ufrag:" + c.U, "a=ice-pwd:" + c.W, "a=fingerprint:sha-256 " + pad.fp, "a=setup:active"], TAIL));
        return pc.setRemoteDescription({ type: "answer", sdp: ans }).then(function () { return { pc: pc, channel: ch, fp: fpOf(sdp), entry: { i: pad.id, s: seed, p: +m[2], h: m[1] } }; });
      }).catch(function (e) { console.warn("waitFor", e); try { pc.close(); } catch (x) { /* ignore */ } return null; });
  }
  /** Pad: join a screen from its QR entry (no server). Returns { pc, channel: Promise }. */
  function joinFromQr(e, screenFp, myCert, extraIps) {
    var pc = newPc(myCert, true), c = creds(e.s);
    var chP = new Promise(function (resolve) { pc.ondatachannel = function (ev) { resolve(ev.channel); }; });
    // Besides the screen's own address, try its port on every address of our own subnet:
    // a fallback for networks where .local names don't resolve.
    var cand = ["a=candidate:1 1 udp 2113937151 " + e.h + " " + e.p + " typ host generation 0"], n = 2;
    (extraIps || []).forEach(function (ip) { var b = ip.split(".").slice(0, 3).join("."); for (var i = 1; i < 255; i++) { cand.push("a=candidate:" + n + " 1 udp " + (1677729535 - n) + " " + b + "." + i + " " + e.p + " typ host generation 0"); n++; } });
    var offer = sdpLines(HEAD.concat(cand, ["a=ice-ufrag:" + c.u, "a=ice-pwd:" + c.w, "a=fingerprint:sha-256 " + screenFp, "a=setup:actpass"], TAIL));
    pc.setRemoteDescription({ type: "offer", sdp: offer })
      .then(function () { return pc.createAnswer(); })
      .then(function (a) { return pc.setLocalDescription({ type: "answer", sdp: setCreds(a.sdp, c.U, c.W) }); })
      .catch(function (err) { console.warn("offline join failed", err); });
    return { pc: pc, channel: chP };
  }
  /** Our own IPv4 addresses (only visible while the camera is in use, e.g. when scanning). */
  function ownIps() {
    var pc = newPc(null, true); pc.createDataChannel("x");
    return pc.createOffer().then(function (o) { return pc.setLocalDescription(o); }).then(function () { return gathered(pc, 800); }).then(function () {
      var ips = [], re = /a=candidate:\S+ 1 udp \d+ (\d+\.\d+\.\d+\.\d+) \d+ typ host/g, m;
      while ((m = re.exec(pc.localDescription.sdp))) if (ips.indexOf(m[1]) < 0 && !/^(127|169\.254)\./.test(m[1])) ips.push(m[1]);
      pc.close(); return ips;
    }).catch(function () { return []; });
  }
  /** QR payload <-> URL. One QR serves every phone: online join by screen id, offline entries per pad.
   *  #j=<name>!<fingerprint>!<host>!<padId>~<seed>~<port>!… (host shared by every entry). */
  function joinUrl(screen, waits, fp) {
    var origin = /map-pal[a-z0-9-]*\.vercel\.app$|^localhost$|^127\.0\.0\.1$/.test(location.hostname) ? location.origin : HOST;
    var url = origin + "/play/pad.html?s=" + screen.id;
    if (waits.length && fp) {
      var clean = function (x) { return encodeURIComponent(x).replace(/[!~*'()]/g, ""); };
      url += "#j=" + [clean(screen.name), fpPack(fp), waits[0].h].concat(waits.map(function (e) { return e.i + "~" + e.s + "~" + e.p; })).join("!");
    }
    return url;
  }
  function parseJoin(text) {
    try {
      var u = new URL(text), out = { screen: u.searchParams.get("s") || u.searchParams.get("screen"), entries: [] };
      var m = /[#&]j=([^&]+)/.exec(u.hash);
      if (m) {
        var parts = m[1].split("!"); out.name = decodeURIComponent(parts[0]); out.fp = fpUnpack(parts[1]);
        out.entries = parts.slice(3).map(function (x) { var f = x.split("~"); return { i: f[0], s: f[1], p: +f[2], h: parts[2] }; });
      }
      return out.screen ? out : null;
    } catch (e) { return null; }
  }

  window.PlayNet = { cert: cert, fpOf: fpOf, waitFor: waitFor, joinFromQr: joinFromQr, ownIps: ownIps, joinUrl: joinUrl, parseJoin: parseJoin, kvGet: kvGet, kvSet: kvSet, idb: idb, uid: uid, guessKind: guessKind, guessPower: guessPower, Lobby: Lobby, Mailbox: Mailbox, offer: offer, answer: answer, localRoute: localRoute, name: name, base: BASE, post: post, get: get };
})();
