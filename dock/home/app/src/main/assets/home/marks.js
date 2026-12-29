/* The bookmarks on the travel map (owner, 2026-12-26). A tap on one drives there with Waze when no route is on;
   with one on, it says what it is and asks first. Marks that would lie on each other become dots; a tap where several
   are close zooms in on them instead of guessing. */
var Marks = (function () {
  var all = [], camp = null, on = [], last = '', tip = null, tipT = 0, asked = 0, gone = 0;
  function el() { return $('travelMap'); }
  /** A route is on: Waze's, or our own navigation's. */
  function busy() { return !!(H.trip && H.trip.dest) || !!(H.nav && H.nav.on) || Date.now() - gone < 15000; } // Waze's new route takes some seconds to show up here
  function load() { if (Host && Host.panelLoad) { asked = Date.now(); Host.panelLoad('mapmarks'); } }
  function onData(json) {
    if (json === last || json === 'null') return; last = json;
    try {
      var d = JSON.parse(json), rank = {}; (d.short || []).forEach(function (id, i) { rank[id] = i; });
      var c0 = (d.places || []).filter(function (p) { return p.id === (d.short || [])[0]; })[0]; camp = c0 && c0.camp ? c0 : null;
      // The short list's order first (campsites, new ones, near ones), then the latest.
      all = (d.places || []).filter(function (p) { return p.lat != null && p.lng != null; }).sort(function (a, b) {
        var x = rank[a.id] == null ? 1e6 : rank[a.id], y = rank[b.id] == null ? 1e6 : rank[b.id]; return x - y || Math.max(b.opened, b.created) - Math.max(a.opened, a.created); });
    } catch (e) { return; }
    drawTravel(true);
  }
  function svg(m, w, h) {
    var dest = H.trip && H.trip.dest, s = [], big = []; on = [];
    all.forEach(function (p) {
      if (dest && metres([p.lat, p.lng], [dest.lat, dest.lng]) < 60) return; // the destination has its own mark
      var q = m.p(p.lat, p.lng); if (q[0] < -20 || q[1] < -20 || q[0] > w + 20 || q[1] > h + 20) return;
      var dot = big.some(function (b) { return Math.abs(b[0] - q[0]) < 34 && Math.abs(b[1] - q[1]) < 34; }); if (!dot) big.push(q);
      on.push({ p: p, x: q[0], y: q[1] });
      var c = p.camp ? '#3DDC97' : '#2E8BFF', at = 'translate(' + q[0].toFixed(1) + ' ' + q[1].toFixed(1) + ')';
      s.unshift(dot ? '<circle transform="' + at + '" r="6" fill="' + c + '" stroke="#04060A" stroke-width="2"></circle>'
        : '<g transform="' + at + '"><circle r="18" fill="#0A0F16" stroke="' + c + '" stroke-width="3"></circle><text y="7" font-size="20" fill="#E6ECF3" text-anchor="middle">' + esc(Panels.bmIcon(p)) + '</text></g>');
    });
    return s.join('');
  }
  function tap(x, y) {
    var near = on.map(function (k) { return { k: k, d: Math.sqrt((k.x - x) * (k.x - x) + (k.y - y) * (k.y - y)) }; }).filter(function (n) { return n.d < 38; }).sort(function (a, b) { return a.d - b.d; });
    if (!near.length) { hide(); return; }
    var v = LM ? LM.v : travelView, one = near[0].k;
    var close = near.filter(function (n) { return Math.abs(n.k.x - one.x) < 24 && Math.abs(n.k.y - one.y) < 24; });
    if (close.length > 1 && v.z < 17) {
      var dz = Math.min(2, 17 - v.z), f = Math.pow(2, dz), w = el().clientWidth, h = el().clientHeight;
      var n = { z: v.z + dz, cx: (v.cx - w / 2 + one.x) * f, cy: (v.cy - h / 2 + one.y) * f };
      if (LM) LM.v = n; else { TV = n; $('travelCenter').style.display = 'flex'; }
      hide(); drawTravel(true); return;
    }
    if (busy()) show(one.p, true); else go(one.p);
  }
  function go(p) {
    if (!Host) return; gone = Date.now();
    Host.navigate(p.title, p.address || '', p.lat, p.lng); if (Host.placeOpened) Host.placeOpened(p.id);
    show(p, false);
  }
  function show(p, ask) {
    if (!tip) {
      tip = document.createElement('div'); tip.className = 'marktip'; tip.setAttribute('role', 'dialog'); el().parentNode.appendChild(tip);
      tip.addEventListener('click', function (e) { var b = e.target.closest('button'); if (!b) return; if (b.hasAttribute('data-go')) go(tip.p); else hide(); });
    }
    tip.p = p; tip.style.display = 'flex';
    tip.innerHTML = '<span class="tx"><b class="ell">' + esc(Panels.bmIcon(p) + ' ' + p.title) + '</b><small class="ell">' + esc(ask ? [Panels.where(p.lat, p.lng), p.city].filter(Boolean).join(' · ') : 'Waze is getting the route…') + '</small></span>' +
      (ask ? '<button class="chip go" data-go="1">Go here instead</button><button class="chip" aria-label="Close">✕</button>' : '');
    clearTimeout(tipT); tipT = setTimeout(hide, ask ? 12000 : 5000);
  }
  function hide() { clearTimeout(tipT); if (tip) tip.style.display = 'none'; }
  setTimeout(load, 3000);
  setInterval(function () { if (!S.page && !S.panel && Date.now() - asked > 25000) load(); }, 30000); // sent from a phone: here within half a minute
  return { svg: svg, tap: tap, onData: onData, load: load, hide: hide, camp: function () { return camp; }, go: go };
})();
