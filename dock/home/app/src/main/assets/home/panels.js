/* Phase 4 panels over the widget pages: Bookmarks, Explore, Video, What's here, Settings (SPEC §2).
   Same layout as Apps: the menu strip and the map stay; big rows, nearest first, no typing. */
'use strict';
var Panels = (function () {
  var data = {}, loading = {}, sel = null, exploreKind = 'all', bmKind = 'all', packs = null, packsAsked = 0;
  // Dock's place kinds (Store.kt Kinds), in its order.
  var BM = [['camp', '⛺', 'Campsites'], ['grocery', '🛒', 'Grocery'], ['fuel', '⛽', 'Fuel'], ['parking', '🅿️', 'Parking'], ['shopping', '🛍️', 'Shopping'],
    ['eat', '🍴', 'Eat'], ['services', '🔧', 'Services'], ['sight', '📍', 'Sights'], ['town', '🏘️', 'Towns'], ['other', '❔', 'Other']];

  function load(name) { if (!Host || loading[name]) return; loading[name] = 1; Host.panelLoad(name); }
  function bodyRect() { return $('panelBody').getBoundingClientRect(); }
  function dist(lat, lng) {
    if (!H.pos || lat == null || lng == null) return null;
    var R = 6371000, p1 = H.pos[0] * Math.PI / 180, p2 = lat * Math.PI / 180, dp = p2 - p1, dl = (lng - H.pos[1]) * Math.PI / 180;
    var a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
    return 2 * R * Math.asin(Math.sqrt(a));
  }
  function bearing(lat, lng) {
    var p1 = H.pos[0] * Math.PI / 180, p2 = lat * Math.PI / 180, dl = (lng - H.pos[1]) * Math.PI / 180;
    var b = Math.atan2(Math.sin(dl) * Math.cos(p2), Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl)) * 180 / Math.PI;
    return ['↑', '↗', '→', '↘', '↓', '↙', '←', '↖'][Math.round(((b + 360) % 360) / 45) % 8];
  }
  function km(m) { return m == null ? '' : m < 1000 ? Math.round(m / 10) * 10 + ' m' : (m < 10000 ? (m / 1000).toFixed(1) : Math.round(m / 1000)) + ' km'; }
  function where(lat, lng) { var d = dist(lat, lng); return d == null ? '' : bearing(lat, lng) + ' ' + km(d); }
  function ago(t) { if (!t) return ''; var m = Math.round((Date.now() - t) / 60000); return m < 60 ? m + ' min ago' : m < 1440 ? Math.round(m / 60) + ' h ago' : Math.round(m / 1440) + ' d ago'; }
  function wait(msg) { return '<div class="empty">' + msg + '</div>'; }

  // ---- Bookmarks: everything sent to the car (Dock's list) ----
  PANELS.Bookmarks = {
    title: 'Bookmarks',
    enter: function () { loading.bookmarks = 0; delete data.bookmarks; load('bookmarks'); },
    // Filter by kind, as in Dock's list: only kinds that have places, with how many.
    tools: function () {
      var d = data.bookmarks || [], n = {};
      d.forEach(function (p) { var k = p.category || 'other'; n[k] = (n[k] || 0) + 1; });
      var chip = function (k, label) { return '<button class="chip" data-bk="' + k + '" style="border-color:' + (bmKind === k ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">' + label + '</button>'; };
      return chip('all', 'All ' + d.length) + BM.filter(function (b) { return n[b[0]]; }).map(function (b) { return chip(b[0], b[1] + ' ' + b[2] + ' ' + n[b[0]]); }).join('');
    },
    onTool: function (e) { var b = e.target.closest('[data-bk]'); if (b) { bmKind = b.getAttribute('data-bk'); renderPanel(); } },
    render: function (body) {
      var d = data.bookmarks;
      if (d === undefined) { body.innerHTML = wait('Loading places sent to the car…'); return; }
      if (d === null) { body.innerHTML = wait("Dock isn't answering, so the places can't be read."); return; }
      var list = d.filter(function (p) { return bmKind === 'all' || (p.category || 'other') === bmKind; }).sort(function (a, b) {
        if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
        if (a['new'] !== b['new']) return a['new'] ? -1 : 1;
        return Math.max(b.opened, b.created) - Math.max(a.opened, a.created);
      });
      if (!list.length) { body.innerHTML = wait(d.length ? 'No places of this kind.' : 'Nothing sent to the car yet. Share a place from the phone to MapPal.'); return; }
      body.innerHTML = '<div class="vg8">' + list.slice(0, 200).map(function (p, i) {
        var info = [p.icon, where(p.lat, p.lng), p.address, p['new'] ? 'new' : ago(p.created)].filter(Boolean).join(' · ');
        return '<div class="row' + (p['new'] ? ' on' : '') + '"><button class="main" data-nav="' + i + '"><span class="t ell">' + (p.pinned ? '★ ' : '') + esc(p.title) + '</span><span class="i ell">' + esc(info) + '</span></button>' +
          (p.lat != null ? '<button class="chip" data-maps="' + i + '">Maps</button>' : '') + '</div>';
      }).join('') + '</div>';
      PANELS.Bookmarks.list = list;
    },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b || !Host) return; var list = PANELS.Bookmarks.list || [];
      var p = list[+(b.getAttribute('data-nav') || b.getAttribute('data-maps'))]; if (!p) return;
      if (b.hasAttribute('data-nav')) { Host.navigate(p.title, p.address || '', p.lat == null ? NaN : p.lat, p.lng == null ? NaN : p.lng); closePanel(); }
      else { var r = bodyRect(); Host.mapsBeside(p.title, p.lat, p.lng, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1); }
    }
  };

  // ---- Explore: Dock's offline POI index, nearest first; Google Maps side by side ----
  var KINDS = [['all', 'All'], ['fuel', 'Diesel'], ['food', 'Shops & services'], ['camper', 'Camper & WC'], ['kids', 'Kids'], ['cool', 'Cool stuff']];
  var KIND_LAYERS = { fuel: ['fuel'], food: ['grocery', 'rest'], camper: ['aire', 'dump', 'toilets', 'water'], kids: ['playground', 'picnic', 'beach'], cool: ['castle', 'viewpoint', 'lighthouse', 'dam', 'bridge', 'works', 'power', 'quarry', 'airport'] };
  // Explore: a map of what's around (OpenStreetMap tiles with the offline places, or Google Maps
  // in the same spot: the G icon swaps them) and the list below, nearest first.
  var exGoogle = false, exGoogleAt = null;
  var G_ICON = '<span style="font-family:Barlow Condensed,sans-serif;font-size:30px;font-weight:600;color:#4285F4">G</span>';
  var OSM_ICON = '<svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#3DDC97" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6l6-3 6 3 6-3v15l-6 3-6-3-6 3z M9 3v15 M15 6v15"></path></svg>';
  function exRect() { var el = $('exMap'); if (!el) return null; var r = el.getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1]; }
  function exShowGoogle(name, lat, lng) {
    var r = exRect(); if (!r || !Host) return;
    exGoogle = true; exGoogleAt = [name, lat, lng];
    Host.mapsBeside.apply(Host, [name, lat, lng].concat(r));
  }
  function exDrawMap(list) {
    var el = $('exMap'); if (!el || !H.pos || exGoogle) return;
    var pts = list.slice(0, 25).concat([{ lat: H.pos[0], lng: H.pos[1] }]);
    var la0 = 90, la1 = -90, lo0 = 180, lo1 = -180;
    pts.forEach(function (p) { la0 = Math.min(la0, p.lat); la1 = Math.max(la1, p.lat); lo0 = Math.min(lo0, p.lng); lo1 = Math.max(lo1, p.lng); });
    var z = 16;
    while (z > 8 && (lon2x(lo1, z) - lon2x(lo0, z) > el.clientWidth - 60 || lat2y(la0, z) - lat2y(la1, z) > el.clientHeight - 60)) z--;
    var m = drawTiles(el, z, (lon2x(lo0, z) + lon2x(lo1, z)) / 2, (lat2y(la0, z) + lat2y(la1, z)) / 2);
    var svg = '';
    list.slice(0, 25).forEach(function (p, i) {
      var q = m.p(p.lat, p.lng);
      svg += '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="17" fill="#0B1017" stroke="#F2C46B" stroke-width="3"></circle><text x="' + q[0].toFixed(1) + '" y="' + (q[1] + 7).toFixed(1) + '" font-size="18" text-anchor="middle">' + p.icon + '</text>';
    });
    var c = m.p(H.pos[0], H.pos[1]);
    svg += '<circle cx="' + c[0] + '" cy="' + c[1] + '" r="20" fill="#2E8BFF" opacity="0.25"></circle><circle cx="' + c[0] + '" cy="' + c[1] + '" r="9" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="4"></circle>';
    m.svg.innerHTML = svg;
  }
  PANELS.Explore = {
    title: 'Explore',
    enter: function () { exGoogle = false; exGoogleAt = null; loading.explore = 0; delete data.explore; load('explore'); },
    leave: function () { if (Host) Host.closeBeside(); exGoogle = false; },
    tools: function () {
      return '<button class="chip" data-gmap="1" aria-label="' + (exGoogle ? 'Back to the OpenStreetMap map' : 'Show Google Maps here') + '" style="width:56px;padding:0;justify-content:center;border-color:#2E8BFF">' + (exGoogle ? OSM_ICON : G_ICON) + '</button>' +
        KINDS.map(function (k) { return '<button class="chip" data-kind="' + k[0] + '" style="border-color:' + (exploreKind === k[0] ? '#2E8BFF' : 'rgba(255,255,255,0.14)') + '">' + k[1] + '</button>'; }).join('');
    },
    onTool: function (e) {
      if (e.target.closest('[data-gmap]')) {
        if (exGoogle) { exGoogle = false; if (Host) Host.closeBeside(); renderPanel(); }
        else if (H.pos) { renderPanel(); setTimeout(function () { exShowGoogle('Here', H.pos[0], H.pos[1]); renderPanel(); }, 50); }
        return;
      }
      var b = e.target.closest('[data-kind]'); if (b) { exploreKind = b.getAttribute('data-kind'); renderPanel(); }
    },
    render: function (body) {
      var d = data.explore;
      if (!H.pos) { body.innerHTML = wait("Waiting for the car's position…"); return; }
      var list = (d || []).filter(function (p) { return exploreKind === 'all' || KIND_LAYERS[exploreKind].indexOf(p.layer) >= 0; })
        .map(function (p) { p.m = dist(p.lat, p.lng); return p; }).sort(function (a, b) { return a.m - b.m; }).slice(0, 120);
      var below;
      if (d === undefined) below = wait('Looking in the offline map data…');
      else if (d === null) below = wait("Dock isn't answering, so its offline places can't be read.");
      else if (!d.length) { below = packsView(); askPacks(); }
      else if (!list.length) below = wait('Nothing of this kind within 25 km.');
      else below = '<div class="vg8">' + list.map(function (p, i) {
        return '<div class="row"><button class="main" data-nav="' + i + '"><span class="t ell">' + p.icon + ' ' + esc(p.title) + '</span><span class="i ell">' + esc([where(p.lat, p.lng), p.label, p.info].filter(Boolean).join(' · ')) + '</span></button>' +
          '<button class="chip" data-maps="' + i + '" aria-label="Show in Google Maps" style="width:56px;padding:0;justify-content:center">' + G_ICON + '</button></div>';
      }).join('') + '</div>';
      // The map keeps its element across renders, so the Google Maps window above it stays put.
      if (!$('exMap')) body.innerHTML = '<div style="display:flex;flex-direction:column;height:100%"><div id="exMap" class="osm" style="flex:0 0 55%;border-radius:16px"></div><div id="exList" class="scrolly" style="flex:1;min-height:0;margin-top:10px"></div></div>';
      $('exList').innerHTML = below;
      if (exGoogle) $('exMap').innerHTML = '<div class="empty">Google Maps…</div>'; else { $('exMap').removeAttribute('data-k'); exDrawMap(list); }
      PANELS.Explore.list = list;
    },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b || !Host) return; var list = PANELS.Explore.list || [];
      if (b.hasAttribute('data-dl')) { Host.dockDo('packsInstall'); packs = null; packsAsked = 0; askPacks(); renderPanel(); return; }
      var p = list[+(b.getAttribute('data-nav') || b.getAttribute('data-maps'))]; if (!p) return;
      if (b.hasAttribute('data-nav')) { Host.navigate(p.title, '', p.lat, p.lng); closePanel(); }
      else { exShowGoogle(p.title, p.lat, p.lng); renderPanel(); }
    }
  };

  // No offline places here: say what's missing and offer one button (Dock downloads them).
  function askPacks() { var now = Date.now(); if (Host && now - packsAsked > 2000) { packsAsked = now; Host.dockLoad('packs'); } }
  function packsView() {
    if (!packs) return wait('Checking the offline map data…');
    var names = packs.countries || {}, inst = packs.installed || [];
    var all = Object.keys(names).map(function (k) { return names[k]; }).join(', ');
    if (packs.busy || packs.progressCc) {
      return '<div class="card"><span class="t">Downloading offline map data…</span><span class="i">' + esc(packs.progressCc ? (names[packs.progressCc] || packs.progressCc) + ' ' + Math.round((packs.progress || 0) * 100) + '%' : packs.status) + '</span></div>';
    }
    var have = inst.length ? 'On the unit: ' + inst.map(function (k) { return names[k] || k; }).join(', ') + '. Nothing of it is near the car.' : 'No offline map data on the unit yet.';
    return '<div class="card"><span class="t">' + (inst.length ? 'No places nearby' : 'Offline places are missing') + '</span><span class="i">' + esc(have) + ' Available: ' + esc(all) + '.</span>' +
      '<span class="d">' + esc(packs.status || '') + '</span><div class="hg10" style="margin-top:8px"><button class="chip" data-dl="1" style="height:72px;font-size:24px;padding:0 32px;background:#2E8BFF;border-color:#2E8BFF">Download now</button></div></div>';
  }

  // ---- Video: the map shrinks, the real YouTube website over the widget pages ----
  var videoSplit = null;
  // ---- Links sent to the car that aren't places: YouTube videos/playlists and web pages ----
  function mapLink(u) {
    var h = u.hostname.replace(/^www\./, '');
    return /^(maps\.app\.goo\.gl|goo\.gl|g\.co|share\.google|waze\.com|ul\.waze\.com|maps\.apple\.com|openstreetmap\.org|osm\.org)$/i.test(h) ||
      (/^(maps\.)?google\./i.test(h) && (/^maps\./i.test(h) || u.pathname.indexOf('/maps') === 0));
  }
  /** m.youtube.com URL that keeps the video, playlist and start time; null when it isn't YouTube. */
  function ytWatch(raw) {
    var u; try { u = new URL(raw); } catch (e) { return null; }
    var h = u.hostname.replace(/^(www|m|music)\./, ''), id = null, list = u.searchParams.get('list');
    if (h === 'youtu.be') id = u.pathname.slice(1).split('/')[0];
    else if (h === 'youtube.com') {
      if (u.pathname === '/watch') id = u.searchParams.get('v');
      else { var m = u.pathname.match(/^\/(shorts|live|embed)\/([\w-]{6,})/); if (m) id = m[2]; else if (u.pathname !== '/playlist') return null; }
    } else return null;
    if (!id && !list) return null;
    var q = []; if (id) q.push('v=' + encodeURIComponent(id)); if (list) q.push('list=' + encodeURIComponent(list));
    var t = u.searchParams.get('t'); if (id && t) q.push('t=' + encodeURIComponent(t));
    return { kind: id ? 'video' : 'playlist', url: 'https://m.youtube.com/' + (id ? 'watch' : 'playlist') + '?' + q.join('&') };
  }
  function sentLinks(places) {
    return (places || []).map(function (p) {
      var raw = p.resolved && /youtube\.com/.test(p.resolved) ? p.resolved : (p.url || '');
      var yt = ytWatch(raw) || ytWatch(p.url || '');
      if (yt) return { title: p.title, kind: 'yt', yt: yt.kind, url: yt.url, created: p.created, opened: p.opened };
      var u; try { u = new URL(p.url || ''); } catch (e) { return null; }
      if (!/^https?:$/.test(u.protocol) || mapLink(u)) return null;
      return { title: p.title, kind: 'web', url: p.url, host: u.hostname.replace(/^www\./, ''), created: p.created, opened: p.opened };
    }).filter(Boolean).sort(function (a, b) { return Math.max(b.opened, b.created) - Math.max(a.opened, a.created); });
  }

  // Video starts with a choice: links sent to the car, websites (YouTube, filmai.in) in a full browser
  // here, Chrome beside the map, or a video app.
  var SITES = [{ id: 'youtube', name: 'YouTube', url: 'https://m.youtube.com/', mono: 'Y', color: '#FF6B6B' },
    { id: 'filmai', name: 'Filmai.in', url: 'https://filmai.in/', mono: 'F', color: '#7FE0F0' }];
  var videoOn = null, videoPending = null;
  function videoRect() { var r = bodyRect(); return [r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1]; }
  function videoStop() { if (Host) { Host.video(false, 0, 0, 0, 0, 1); Host.closeBeside(); } videoOn = null; }
  /** Play a sent link: YouTube in our browser (wheel keys go to it), anything else in Chrome beside the map. */
  function playLink(l) {
    videoOn = { name: l.title };
    renderPanel();
    setTimeout(function () {
      if (S.panel !== 'Video' || !Host) return;
      if (l.kind === 'yt') Host.videoOpen.apply(Host, [l.url].concat(videoRect()));
      else { Host.video(false, 0, 0, 0, 0, 1); Host.urlBeside.apply(Host, [l.url].concat(videoRect())); }
    }, 350);
  }
  PANELS.Video = {
    title: 'Video',
    enter: function () {
      videoSplit = { split: S.split, priW: S.priW };
      S.split = 4; S.priW = null; layout(true);
      videoOn = null; loading.videoapps = 0; load('videoapps'); loading.bookmarks = 0; load('bookmarks');
      if (videoPending) { var l = videoPending; videoPending = null; playLink(l); }
    },
    leave: function () {
      videoStop();
      if (Host) Host.videoDone(); // the radio comes back if the video paused it
      if (videoSplit) { S.split = videoSplit.split; S.priW = videoSplit.priW; videoSplit = null; layout(true); }
    },
    tools: function () { return videoOn ? '<button class="chip" data-pick="1" style="border-color:#2E8BFF">◀ My videos</button>' : ''; },
    onTool: function (e) { if (e.target.closest('[data-pick]')) { videoStop(); renderPanel(); } },
    render: function (body) {
      $('panelTitle').textContent = videoOn ? videoOn.name : 'Video';
      if (videoOn) { body.innerHTML = '<div class="vframe"></div>'; return; }
      var links = sentLinks(data.bookmarks).slice(0, 30);
      PANELS.Video.links = links;
      var apps = (data.videoapps || []).filter(function (a) { return a.pkg !== 'com.google.android.youtube'; });
      var tile = function (attr, name, mono, color) {
        return '<div class="appt"><button class="open" ' + attr + ' aria-label="Open ' + esc(name) + '"><span class="mono96" style="width:56px;height:56px;border-radius:15px;font-size:28px;background:' + color + '">' + esc(mono) + '</span><span class="nm ell">' + esc(name) + '</span></button></div>';
      };
      body.innerHTML = '<div class="vg12">' +
        '<div class="appgrid">' + SITES.map(function (s) { return tile('data-site="' + s.id + '"', s.name, s.mono, s.color); }).join('') +
        tile('data-chrome="1"', 'Chrome', 'C', '#F2C46B') +
        apps.map(function (a) { return tile('data-app="' + esc(a.pkg) + '"', a.name, a.name.charAt(0), '#9CC8FF'); }).join('') + '</div>' +
        (links.length ? '<span style="font-size:20px;color:#8D9AAB">Sent to the car</span><div class="vg8">' + links.map(function (l, i) {
          return '<div class="row"><button class="main" data-link="' + i + '"><span class="t ell">' + (l.kind === 'yt' ? (l.yt === 'playlist' ? '▶▶ ' : '▶ ') : '🌐 ') + esc(l.title) + '</span><span class="i ell">' +
            esc((l.kind === 'yt' ? (l.yt === 'playlist' ? 'YouTube playlist' : 'YouTube video') : l.host + ' · opens in Chrome') + ' · ' + ago(l.created)) + '</span></button></div>';
        }).join('') + '</div>' : '<span style="font-size:20px;color:#8D9AAB">Share a YouTube video, playlist or any web page to the car and it shows here.</span>') + '</div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-site],[data-app],[data-chrome],[data-link]'); if (!b || !Host) return;
      if (b.hasAttribute('data-link')) { playLink(PANELS.Video.links[+b.getAttribute('data-link')]); return; }
      if (b.hasAttribute('data-chrome')) { videoOn = { name: 'Chrome' }; renderPanel(); Host.video(false, 0, 0, 0, 0, 1); Host.appBeside.apply(Host, ['com.android.chrome'].concat(videoRect())); return; }
      var site = b.getAttribute('data-site');
      if (site) {
        videoOn = SITES.filter(function (s) { return s.id === site; })[0];
        renderPanel();
        setTimeout(function () { if (S.panel === 'Video' && videoOn) Host.videoOpen.apply(Host, [videoOn.url].concat(videoRect())); }, 350);
      } else {
        videoOn = { name: b.querySelector('.nm').textContent }; renderPanel();
        Host.appBeside.apply(Host, [b.getAttribute('data-app')].concat(videoRect()));
      }
    }
  };

  // ---- What's here: for a curious kid ----
  // Wikipedia places around the car (with a photo and one plain sentence) plus the "cool stuff" in
  // Dock's offline index (factories, power plants, quarries, dams, castles… that often have no
  // article), on our own map so none of them gets hidden, with the list below. Live: follows the car
  // and refreshes as it moves. Pause freezes the list and the map so nothing slips away while browsing.
  var COOL = { works: 'A factory: things are made here.', power: 'A power plant: it makes electricity for homes and towns.',
    quarry: 'A quarry: stone and sand are dug out of the ground here.', dam: 'A dam: a big wall that holds back a lake of water.',
    bridge: 'A bridge: it carries the road or railway over a river or valley.', castle: 'A castle: people lived and defended themselves here long ago.',
    lighthouse: 'A lighthouse: its light shows ships the way at night.', viewpoint: 'A viewpoint: a place with a big view over the land.',
    airport: 'An airport: planes take off and land here.' };
  var wh = { paused: false, at: null, list: [], sel: -1, google: false, shownAt: 0 };
  function whBuild() {
    var wiki = data.whatshere || [], pois = (data.whpois || []).filter(function (p) { return COOL[p.layer]; });
    var items = wiki.map(function (p) { return { title: p.title, what: p.what, text: p.text, img: p.img, lat: p.lat, lng: p.lon, icon: '📖' }; });
    pois.forEach(function (p) {
      var dup = items.some(function (q) { return Math.abs(q.lat - p.lat) < 0.003 && Math.abs(q.lng - p.lng) < 0.004; });
      if (!dup) items.push({ title: p.title, what: p.label, text: COOL[p.layer] + (p.info ? ' ' + p.info : ''), img: '', lat: p.lat, lng: p.lng, icon: p.icon });
    });
    items.forEach(function (p) { p.m = dist(p.lat, p.lng); });
    items.sort(function (a, b) { return a.m - b.m; });
    wh.list = items.slice(0, 40);
  }
  function whLoad() {
    if (!H.pos) return;
    wh.at = [H.pos[0], H.pos[1]];
    loading.whatshere = 0; loading.whpois = 0; load('whatshere');
    if (Host && !loading.whpois) { loading.whpois = 1; Host.panelLoad('whpois'); }
  }
  function whMap() {
    var el = $('whMap'); if (!el || wh.google) return;
    var pts = wh.list.slice(0, 20), c = wh.paused && wh.at ? wh.at : (H.pos ? [H.pos[0], H.pos[1]] : null); if (!c) return;
    var la0 = c[0], la1 = c[0], lo0 = c[1], lo1 = c[1];
    pts.forEach(function (p) { la0 = Math.min(la0, p.lat); la1 = Math.max(la1, p.lat); lo0 = Math.min(lo0, p.lng); lo1 = Math.max(lo1, p.lng); });
    var z = 16;
    while (z > 8 && (lon2x(lo1, z) - lon2x(lo0, z) > el.clientWidth - 60 || lat2y(la0, z) - lat2y(la1, z) > el.clientHeight - 60)) z--;
    var m = drawTiles(el, z, (lon2x(lo0, z) + lon2x(lo1, z)) / 2, (lat2y(la0, z) + lat2y(la1, z)) / 2);
    var svg = '', top = '';
    pts.forEach(function (p, i) {
      var q = m.p(p.lat, p.lng), on = i === wh.sel;
      var pin = '<circle cx="' + q[0].toFixed(1) + '" cy="' + q[1].toFixed(1) + '" r="' + (on ? 22 : 16) + '" fill="' + (on ? '#2E8BFF' : '#0B1017') + '" stroke="' + (on ? '#FFFFFF' : '#F2C46B') + '" stroke-width="3"></circle>' +
        '<text x="' + q[0].toFixed(1) + '" y="' + (q[1] + 7).toFixed(1) + '" font-size="20" font-weight="600" fill="#E6ECF3" text-anchor="middle">' + (i + 1) + '</text>';
      if (on) top = pin; else svg += pin; // the picked place is drawn last, on top of its neighbours
    });
    svg += top;
    if (H.pos) { var cc = m.p(H.pos[0], H.pos[1]); svg += '<circle cx="' + cc[0] + '" cy="' + cc[1] + '" r="20" fill="#2E8BFF" opacity="0.25"></circle><circle cx="' + cc[0] + '" cy="' + cc[1] + '" r="9" fill="#FFFFFF" stroke="#2E8BFF" stroke-width="4"></circle>'; }
    m.svg.innerHTML = svg;
  }
  function whList() {
    var el = $('whList'); if (!el) return;
    var keep = el.scrollTop; // live refreshes must not throw you back to the top of the list
    if (data.whatshere === undefined && !wh.list.length) { el.innerHTML = wait('Looking around…'); return; }
    if (!wh.list.length) { el.innerHTML = wait('Nothing special found around here (or no signal yet).'); return; }
    el.innerHTML = '<div class="vg10">' + wh.list.map(function (p, i) {
      return '<div class="card ph' + (i === wh.sel ? ' sel' : '') + '" data-i="' + i + '" role="button" tabindex="0">' +
        (p.img ? '<img alt="" src="' + esc(p.img) + '">' : '<span class="noimg">' + p.icon + '</span>') +
        '<div class="tx"><span class="t ell">' + (i + 1) + '. ' + esc(p.title) + '</span><span class="d ell">' + esc([p.what, where(p.lat, p.lng)].filter(Boolean).join(' · ')) + '</span><span class="i">' + esc(p.text) + '</span></div>' +
        '<button class="chip" data-go="' + i + '" style="flex:none">Go</button></div>';
    }).join('') + '</div>';
    el.scrollTop = keep;
  }
  function whShowGoogle(p) {
    var el = $('whMap'); if (!el || !Host) return; var r = el.getBoundingClientRect();
    wh.google = true; Host.mapsBeside(p.title, p.lat, p.lng, r.left, r.top, r.right, r.bottom, window.devicePixelRatio || 1);
    el.innerHTML = '<div class="empty">Google Maps…</div>'; el.removeAttribute('data-k');
  }
  PANELS["What's here"] = {
    title: "What's here",
    enter: function () { wh.sel = -1; wh.google = false; delete data.whatshere; delete data.whpois; wh.list = []; whLoad(); },
    leave: function () { if (Host) Host.closeBeside(); wh.google = false; },
    tools: function () {
      return '<button class="chip" data-pause="1" style="border-color:' + (wh.paused ? '#FF8A3D' : '#3DDC97') + '">' + (wh.paused ? '▶ Paused: tap for live' : '⏸ Live: pause') + '</button>' +
        '<button class="chip" data-gmap="1" aria-label="' + (wh.google ? 'Back to our map' : 'Show Google Maps here') + '" style="width:56px;padding:0;justify-content:center;border-color:#2E8BFF">' + (wh.google ? OSM_ICON : G_ICON) + '</button>';
    },
    onTool: function (e) {
      if (e.target.closest('[data-pause]')) { wh.paused = !wh.paused; if (!wh.paused) whLoad(); renderPanel(); return; }
      if (e.target.closest('[data-gmap]')) {
        if (wh.google) { wh.google = false; if (Host) Host.closeBeside(); renderPanel(); }
        else whShowGoogle(wh.list[wh.sel] || { title: 'Here', lat: H.pos[0], lng: H.pos[1] }), renderPanel();
      }
    },
    render: function (body) {
      if (!H.pos) { body.innerHTML = wait("Waiting for the car's position…"); return; }
      if (!$('whMap')) body.innerHTML = '<div style="display:flex;flex-direction:column;height:100%"><div id="whMap" class="osm" style="flex:0 0 45%;border-radius:16px"></div><div id="whList" class="scrolly" style="flex:1;min-height:0;margin-top:10px"></div></div>';
      if (!wh.paused) whBuild();
      whList(); whMap(); wh.shownAt = Date.now();
    },
    onClick: function (e) {
      var g = e.target.closest('[data-go]');
      if (g && Host) { var p = wh.list[+g.getAttribute('data-go')]; Host.navigate(p.title, '', p.lat, p.lng); closePanel(); return; }
      var b = e.target.closest('[data-i]'); if (!b) return;
      wh.sel = +b.getAttribute('data-i');
      // Picking a place means exploring it: hold the list so it doesn't move away.
      if (!wh.paused) { wh.paused = true; $('panelTools').innerHTML = PANELS["What's here"].tools(); }
      if (wh.google) whShowGoogle(wh.list[wh.sel]); else { $('whMap').removeAttribute('data-k'); whMap(); }
      whList();
    },
    /** Live: new places when the car has moved ~700 m, distances and the map every few seconds. */
    tick: function () {
      if (!H.pos) return;
      if (!wh.paused && (!wh.at || dist(wh.at[0], wh.at[1]) > 700)) whLoad();
      if (!wh.paused && Date.now() - wh.shownAt > 5000) renderPanel();
    }
  };

  // ---- Wheel test: press each steering-wheel button once; whatever arrives (Android key, media
  // button, the car's controller log) is recorded for it. Results stay here and go to Dock's log. ----
  var WHEEL = ['Next track / station', 'Previous track / station', 'Play / pause', 'Volume +', 'Volume −', 'Voice / phone', 'Mode / source'];
  var wt = { step: 0, seen: 0, results: {} };
  try { wt.results = JSON.parse(localStorage.getItem('wheel') || '{}'); } catch (e) {}
  function wheelSummary() { var k = Object.keys(wt.results); return k.length ? k.map(function (n) { return n.split(' ')[0] + ': ' + wt.results[n]; }).join(' · ') : ''; }
  function wheelSave(v) {
    wt.results[WHEEL[wt.step]] = v; try { localStorage.setItem('wheel', JSON.stringify(wt.results)); } catch (e) {}
    if (Host) Host.log('wheel test: ' + WHEEL[wt.step] + ' → ' + v);
    wt.step++; wt.seen = ((H.wheel && H.wheel.events) || []).length; renderPanel();
  }
  PANELS['Wheel test'] = {
    title: 'Steering wheel test',
    enter: function () { wt.step = 0; wt.seen = 0; if (Host) Host.wheelTest(true); },
    leave: function () { if (Host) Host.wheelTest(false); },
    render: function (body) {
      var ev = (H.wheel && H.wheel.events) || [], fresh = ev.slice(wt.seen);
      if (wt.step >= WHEEL.length) {
        body.innerHTML = '<div class="vg10"><div class="card"><span class="t">Done</span><span class="i">' + esc(wheelSummary()) + '</span><span class="d">Saved, and sent to Dock\'s debug log.</span></div><button class="chip" data-w="again" style="align-self:flex-start">Test again</button></div>';
        return;
      }
      body.innerHTML = '<div class="vg10"><div class="card"><span class="d">Button ' + (wt.step + 1) + ' of ' + WHEEL.length + ' (parked)</span><span class="t">Press: ' + esc(WHEEL[wt.step]) + '</span>' +
        '<span class="i">' + (fresh.length ? 'Arrived: ' + esc(fresh.slice(-3).join('  ·  ')) : 'Waiting for the button…') + '</span>' +
        '<div class="hg10" style="margin-top:8px">' + (fresh.length ? '<button class="chip" data-w="ok" style="border-color:#3DDC97">That was it</button>' : '') + '<button class="chip" data-w="none">Nothing arrived</button><button class="chip" data-w="skip">Skip</button></div></div>' +
        '<span style="font-size:18px;color:#8D9AAB">Everything heard</span>' + ev.slice(-8).reverse().map(function (l) { return '<span class="ell" style="font-size:18px;color:#B6C1CE">' + esc(l) + '</span>'; }).join('') + '</div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-w]'); if (!b) return; var w = b.getAttribute('data-w');
      var ev = (H.wheel && H.wheel.events) || [], fresh = ev.slice(wt.seen);
      if (w === 'ok') wheelSave(fresh[fresh.length - 1].replace(/^\S+ /, ''));
      else if (w === 'none') wheelSave('nothing');
      else if (w === 'skip') { wt.step++; wt.seen = ev.length; renderPanel(); }
      else if (w === 'again') { wt.step = 0; wt.seen = ev.length; renderPanel(); }
    }
  };

  // ---- Settings: all of Car home's settings, opened from Apps (SPEC §2) ----
  PANELS.Settings = {
    title: 'Car home settings',
    render: function (body) {
      var r = H.radio || {}, lib = r.lib || {}, z = H.zone || {};
      var row = function (t, i, btns) { return '<div class="row"><div class="main" style="flex:1;min-width:0;display:flex;flex-direction:column;justify-content:center;padding:8px 0 8px 16px"><span class="t ell">' + t + '</span><span class="i ell">' + esc(i) + '</span></div>' + btns + '</div>'; };
      body.innerHTML = '<div class="vg8">' +
        row('Primary zone', (z.name || '') + ': ' + (z.method || ''), '<button class="chip" data-s="reembed">Try again</button>') +
        row('Radio recording', r.rec ? 'On: songs heard 3+ min are kept for dead zones' : 'Off', '<button class="chip" data-s="rec">' + (r.rec ? 'Turn off' : 'Turn on') + '</button>') +
        row('Radio storage', (lib.count || 0) + ' songs, ' + (lib.mb || 0) + ' MB of ' + Math.round((lib.capMb || 4096) / 1024 * 10) / 10 + ' GB · oldest removed first', '<button class="chip" data-s="cap-">−1 GB</button><button class="chip" data-s="cap+">+1 GB</button>') +
        row('Background recording', r.bg || '', '') +
        row('Home screen', H.homeScreen ? 'Car home is the HOME screen. If it ever fails to start, Dock puts the old launcher back by itself.' : 'The old launcher is the HOME screen',
          '<button class="chip" data-s="' + (H.homeScreen ? 'homeOff' : 'homeOn') + '">' + (H.homeScreen ? 'Use old launcher' : 'Make Car home HOME') + '</button>') +
        row('Steering wheel', wheelSummary() || 'Find out what each wheel button sends', '<button class="chip" data-s="wheel">Test the buttons</button>') +
        row('Keyboard', H.kb && H.kb.ours ? 'Car home keyboard in use: side panel, iDrive controllable' : 'In use now: ' + ((H.kb && H.kb.current) || '?'),
          H.kb && H.kb.ours ? (H.kb.canGoBack ? '<button class="chip" data-s="kbPrev">Previous keyboard</button>' : '') : '<button class="chip" data-s="kbOurs">Use Car home keyboard</button>') +
        row('Steering wheel keys seen', (r.keys || []).slice(-4).join(', ') || 'Press next/previous on the wheel while the radio plays', '') +
        row('Old Dock', 'The previous Dock screen (still runs the floating button, doctors, places)', '<button class="chip" data-s="dock">Open</button>') +
        row('Version', 'Car home ' + (H.version || '') + (H.dock && H.dock.reachable ? ' · Dock connected' : ' · Dock not reachable'), '') +
        '<div class="vg8" style="padding:8px 4px"><span class="i" style="font-size:18px;color:#8D9AAB">Log</span>' + (H.log || []).slice(-8).map(function (l) { return '<span style="font-size:18px;color:#8D9AAB" class="ell">' + esc(l) + '</span>'; }).join('') + '</div></div>';
    },
    onClick: function (e) {
      var b = e.target.closest('[data-s]'); if (!b || !Host) return; var s = b.getAttribute('data-s'), r = H.radio || {};
      if (s === 'rec') Host.radio('rec', r.rec ? 'off' : 'on');
      if (s === 'cap-' || s === 'cap+') Host.radio('cap', String(Math.max(256, ((r.lib && r.lib.capMb) || 4096) + (s === 'cap+' ? 1024 : -1024))));
      if (s === 'dock') Host.openDock();
      if (s === 'kbOurs') Host.keyboard('ours');
      if (s === 'homeOn') Host.homeScreen(true);
      if (s === 'homeOff') Host.homeScreen(false);
      if (s === 'wheel') { openPanel('Wheel test'); return; }
      if (s === 'kbPrev') Host.keyboard('previous');
      if (s === 'reembed') Host.retryZone();
      setTimeout(renderPanel, 400);
    }
  };

  return {
    sentLinks: sentLinks,
    /** From the radio's Videos list: open Video and play it there. */
    playSent: function (l) { if (S.panel === 'Video') playLink(l); else { videoPending = l; openPanel('Video'); } },
    onPacks: function (p) {
      var was = packs && (packs.busy || packs.progressCc);
      packs = p;
      if (S.panel !== 'Explore') return;
      if (was && p && !p.busy && !p.progressCc) { loading.explore = 0; delete data.explore; load('explore'); } // done: look again
      renderPanel();
    },
    onData: function (name, json) {
      loading[name] = 0;
      try { data[name] = JSON.parse(json); } catch (e) { data[name] = null; }
      if (S.panel) renderPanel();
    },
    onHost: function () {
      if (S.panel === 'Settings' && Date.now() % 3000 < 1000) renderPanel();
      if (S.panel === 'Explore' && data.explore && !data.explore.length) askPacks();
      if (S.panel === "What's here") PANELS["What's here"].tick();
      if (S.panel === 'Wheel test') renderPanel();
    }
  };
})();
