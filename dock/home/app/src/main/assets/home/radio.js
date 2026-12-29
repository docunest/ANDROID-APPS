/* Radio widget + directory page (SPEC §10–11). Data: H.radio from the app; sections via Host.radioLoad(). */
'use strict';
var RadioUI = (function () {
  // Videos: YouTube videos and playlists sent to the car (they play in Video, the radio pauses).
  var SECTIONS = ['Favourites', 'Lithuanian', 'Local', 'Global', 'Saved', 'Videos'];
  var TABS = { Favourites: 'Starred', Lithuanian: 'LT' }; // the source button's words; the long ones overlapped
  var sec = 'Favourites', picked = false, rows = {}, learned = {}, blockOpen = null, loading = {};
  var R = {};

  /** What was just tapped, shown at once: the app's answer can take a second and would first still tell the old station. */
  var tapped = null, lost = {};
  function act(a, arg) { if (Host) Host.radio(a, arg || ''); }
  function start(r) {
    tapped = { id: r.id, till: Date.now() + 2500 };
    R.stationId = r.id; R.station = r.name; R.title = null; R.mode = 'online'; R.playing = true; R.status = 'connecting'; R.say = 'Connecting…'; R.fav = !!r.fav; R.quality = '';
    delete lost[r.id];
    act('station', r.id); widget(); rowState();
  }
  function load(name) { if (!Host || loading[name]) return; loading[name] = 1; Host.radioLoad(name); }

  $('playBtn').onclick = function () { act('play'); };
  $('prevBtn').onclick = function () { act('prev'); };
  $('nextBtn').onclick = function () { act('next'); };
  $('recBtn').onclick = function () { act('rec', R.rec ? 'off' : 'on'); };
  $('likeBtn').onclick = function () { R.fav = !R.fav; widget(); act('like'); };

  // Mode: tap = next source (Starred → LT → Global), hold = the menu with each source's most played.
  var holdT = null, held = false;
  $('modeBtn').addEventListener('pointerdown', function () { held = false; clearTimeout(holdT); holdT = setTimeout(function () { held = true; openMenu(); }, 600); });
  ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (ev) { $('modeBtn').addEventListener(ev, function () { clearTimeout(holdT); }); });
  $('modeBtn').addEventListener('click', function () { if (held) { held = false; return; } act('source', ''); });
  $('modeBtn').addEventListener('contextmenu', function (e) { e.preventDefault(); });
  var menuT = null;
  function openMenu() {
    var list = R.sources || [];
    if (!list.length) list = [{ id: 'fav', label: 'Starred', top: '' }, { id: 'lt', label: 'LT', top: '' }, { id: 'global', label: 'Global', top: '' }];
    $('srcMenu').innerHTML = list.map(function (x) {
      return '<button class="srcrow' + (x.id === R.source ? ' on' : '') + '" data-src="' + esc(x.id) + '"><span class="t">' + esc(x.label) + (x.count ? ' <span style="font-size:18px;color:#8D9AAB;font-weight:400">· ' + x.count + '</span>' : '') + '</span><span class="i ell">' + esc(x.top || '') + '</span></button>';
    }).join('');
    $('srcMenu').classList.add('open'); fixGaps($('srcMenu'));
    clearTimeout(menuT); menuT = setTimeout(closeMenu, 10000);
  }
  function closeMenu() { $('srcMenu').classList.remove('open'); clearTimeout(menuT); }
  $('srcMenu').addEventListener('click', function (e) { var b = e.target.closest('[data-src]'); if (b) act('source', b.getAttribute('data-src')); closeMenu(); });
  document.addEventListener('pointerdown', function (e) { if ($('srcMenu').classList.contains('open') && !e.target.closest('#srcMenu') && !e.target.closest('#modeBtn')) closeMenu(); }, true);
  var LABELS = { fav: 'Starred', lt: 'LT', global: 'Global' };

  function waiting(st) { return st === 'connecting' || st === 'buffering' || st === 'no_internet' || st === 'retrying'; }
  function muted() { return !!R.playing && !!H.vol && H.vol.cur === 0; }
  /** One line that always answers "why is it silent?". */
  function say() {
    if (R.say) return R.say;
    if (!R.station && R.mode !== 'offline') return 'Not playing. Tap play: stations from Vilnius';
    if (!R.playing) return 'Paused';
    if (muted()) return 'Playing, but the volume is at 0';
    return (R.title || (R.mode === 'offline' ? '' : 'Live')) + (R.mode === 'offline' ? ' · offline, saved song' : S.page === 1 && R.quality ? ' · ' + R.quality : '');
  }
  /** The bar is one element: it sits under the map, or under the station list while that's open. */
  function place(i) {
    var to = i === 1 ? $('radioPage') : $('homePage');
    if ($('radioMini').parentNode !== to) to.appendChild($('radioMini'));
    widget();
  }
  /** Which row plays, and what it's doing, without drawing the list again. */
  function rowState() {
    Array.prototype.forEach.call(document.querySelectorAll('#rRows .row[data-id]'), function (el) {
      var id = el.getAttribute('data-id'), on = id === (sec === 'Saved' ? savedNow() : R.mode === 'offline' ? '' : R.stationId), i = el.querySelector('.i'), st = R.status || 'off';
      el.classList.toggle('on', on);
      setA(el.querySelector('.rst path'), 'd', on && R.playing ? PAUSE : PLAY);
      setA(el.querySelector('.rrow'), 'aria-label', (on && R.playing ? 'Pause ' : 'Play ') + el.querySelector('.t').textContent);
      setT(i, on ? say() : lost[id] ? 'Didn’t play · ' + lost[id] : i.getAttribute('data-info'));
      setS(i, 'color', on ? (st === 'unplayable' ? '#FF8A8A' : waiting(st) || muted() ? '#F2C46B' : R.playing ? '#3DDC97' : '#B6C1CE') : lost[id] ? '#FF8A8A' : '#8D9AAB');
    });
  }
  function savedNow() { if (R.mode !== 'offline') return ''; var r = (rows.Saved || []).filter(function (x) { return x.name === R.title; })[0]; return r ? r.file : ''; }
  function rowHead(id, name, info) {
    return '<div class="row" data-id="' + esc(id) + '"><button class="rrow" data-play="' + esc(id) + '"><span class="rst">' + svgIcon(PLAY, 24, 'fill="currentColor"') + '</span><span class="tx"><span class="t ell">' + esc(name) + '</span><span class="i ell" data-info="' + esc(info) + '">' + esc(info) + '</span></span></button>';
  }
  function showNow() { var el = document.querySelector('#rRows .row.on'); if (el) { var c = $('rRows'); c.scrollTop += el.getBoundingClientRect().top - c.getBoundingClientRect().top - 40; } }

  function widget() {
    var playing = !!R.playing;
    setT('stName', R.mode === 'offline' ? 'Saved songs' : (R.station || 'Radio'));
    // Bars only while sound really leaves the unit; grey = off, yellow = on its way, red = this station can't play here.
    var st = R.status || 'off', eq = st === 'playing' || st === 'saved';
    var line = say(), wait = waiting(st);
    setT('stSong', line ? (S.page === 1 ? '' : ' · ') + line : '');
    setS('stSong', 'color', st === 'unplayable' ? '#FF8A8A' : wait || muted() ? '#F2C46B' : '#B6C1CE');
    $('playBtn').classList.toggle('wait', playing && wait);
    $('liveDot').classList.toggle('eq', eq); eqRun(eq);
    setS('liveDot', 'color', st === 'saved' ? '#FFB27F' : '#3DDC97');
    setS('liveDot', 'background', st === 'off' ? '#8D9AAB' : st === 'unplayable' ? '#FF6B6B' : '#F2C46B');
    setA('playPath', 'd', playing ? PAUSE : PLAY);
    setA('playBtn', 'aria-label', playing ? 'Pause' : 'Play');
    $('recBtn').classList.toggle('rec', !!R.rec);
    setA('recDot', 'fill', R.rec ? '#FF6B6B' : 'none');
    setA('recBtn', 'aria-label', R.rec ? 'Recording. Tap to stop' : 'Not recording. Tap to record');
    setA('likePath', 'fill', R.fav ? '#F2C46B' : 'none');
    $('likeBtn').classList.toggle('liked', !!R.fav);
    setA('likeBtn', 'aria-label', R.fav ? 'Starred. Tap to unstar this station' : 'Star this station');
    setT('modeLab', LABELS[R.source] || 'LT');
  }

  function kindsFor(r) {
    var k = [];
    (r.lang || '').split(',').forEach(function (l) { l = l.trim(); if (l) k.push(['lang:' + l, 'All in ' + l.charAt(0).toUpperCase() + l.slice(1)]); });
    if (r.cc) k.push(['cc:' + r.cc, 'All from ' + r.cc]);
    return k;
  }

  function renderDirectory() {
    var page = $('rList');
    if (!page.getAttribute('data-built')) {
      page.setAttribute('data-built', '1');
      page.innerHTML = '<div class="hg8" id="rSecs"></div><div class="vg8 scrolly" id="rRows"></div>';
      page.addEventListener('click', onClick);
    }
    $('rSecs').innerHTML = SECTIONS.map(function (s) { return '<button class="sect' + (s === sec ? ' on' : '') + '" data-sec="' + s + '">' + (TABS[s] || s) + '</button>'; }).join('') +
      '<button class="chip" data-close="1" style="flex:none">Close</button>';
    var list = rows[sec];
    if (!list) { load(sec); $('rRows').innerHTML = '<div class="empty">Loading stations…</div>'; }
    else if (!list.length) $('rRows').innerHTML = '<div class="empty">' + (sec === 'Favourites' ? 'No stations here yet. Star a station to keep it here.' : sec === 'Saved' ? 'No saved songs yet. Songs heard for 3 minutes or more are kept here.' : sec === 'Videos' ? 'Share a YouTube video or playlist to the car and it shows here.' : 'No stations found here (needs signal once).') + '</div>';
    else $('rRows').innerHTML = list.map(function (r) {
      if (sec === 'Videos') return '<div class="row"><button class="main" data-video="' + list.indexOf(r) + '"><span class="t ell">' + (r.yt === 'playlist' ? '▶▶ ' : '▶ ') + esc(r.title) + '</span><span class="i ell">' + (r.yt === 'playlist' ? 'YouTube playlist' : 'YouTube video') + '</span></button></div>';
      if (sec === 'Saved') return rowHead(r.file, r.name, r.info) + '</div>';
      var h = rowHead(r.id, r.name, r.info) +
        '<button class="ib" data-fav="' + esc(r.id) + '" aria-label="' + (r.fav ? 'Unstar this station' : 'Star this station') + '" style="color:' + (r.fav ? '#F2C46B' : '#8D9AAB') + '">' + svgIcon(STAR, 28, 'fill="' + (r.fav ? '#F2C46B' : 'none') + '" stroke="currentColor" stroke-width="2" stroke-linejoin="round"') + '</button>' +
        '<button class="ib" data-block="' + esc(r.id) + '" aria-label="Block ' + esc(r.name) + ' for good">' + svgIcon(BLOCK, 26, 'fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"') + '</button></div>';
      if (blockOpen === r.id) h += '<div class="hg8" style="flex:none;flex-wrap:wrap;padding:0 8px 8px"><button class="chip" data-blockone="' + esc(r.id) + '">This station</button>' +
        kindsFor(r).map(function (k) { return '<button class="chip" data-kind="' + esc(k[0]) + '">' + esc(k[1]) + '</button>'; }).join('') + '<button class="chip" data-cancel="1">Cancel</button></div>';
      return h;
    }).join('');
    var lib = R.lib || {};
    var foot = '<span style="font-size:18px;color:#8D9AAB">Saved ' + (lib.count || 0) + ' songs · ' + (lib.mb || 0) + ' MB of ' + Math.round((lib.capMb || 4096) / 1024 * 10) / 10 + ' GB</span>' +
      '<button class="chip" data-cap="-1024">−1 GB</button><button class="chip" data-cap="1024">+1 GB</button>';
    (R.kinds || []).forEach(function (k) { foot += '<button class="chip" data-unkind="' + esc(k) + '">Blocked: ' + esc(k.replace('lang:', '').replace('cc:', 'from ')) + ' ✕</button>'; });
    if (R.keys && R.keys.length) foot += '<span style="font-size:18px;color:#8D9AAB" class="ell">Wheel keys seen: ' + esc(R.keys.slice(-3).join(', ')) + '</span>';
    if (learned.likes && learned.likes.length) foot += '<span style="font-size:18px;color:#8D9AAB" class="ell">You keep: ' + esc(learned.likes.slice(0, 3).join(', ')) + '</span>';
    $('rRows').insertAdjacentHTML('beforeend', '<div class="hg10" style="flex:none;align-items:center;flex-wrap:wrap;padding:6px 4px 12px">' + foot + '</div>');
    fixGaps(page);
    rowState();
  }

  function onClick(e) {
    var b = e.target.closest('button'); if (!b) return;
    var d = function (k) { return b.getAttribute('data-' + k); };
    if (d('sec')) { sec = d('sec'); picked = true; blockOpen = null; delete rows[sec]; loading[sec] = 0; renderDirectory(); return; }
    if (d('play')) {
      var id = d('play');
      // The one that's on: play/pause, as the big button does.
      if (b.parentNode.classList.contains('on')) { if (R.playing) { act('play'); return; } if (sec !== 'Saved') { start(R.stationId === id ? { id: id, name: R.station, fav: R.fav } : { id: id }); return; } act('play'); return; }
      if (sec === 'Saved') { act('saved', id); return; }
      var s = (rows[sec] || []).filter(function (x) { return x.id === id; })[0]; if (s) start(s);
      return;
    }
    if (b.hasAttribute('data-video')) { var v = (rows.Videos || [])[+d('video')]; if (v && window.Panels) Panels.playSent(v); return; }
    if (d('fav')) { var r = (rows[sec] || []).filter(function (x) { return x.id === d('fav'); })[0]; if (r) { r.fav = !r.fav; act(r.fav ? 'fav' : 'unfav', r.id); if (sec === 'Favourites' && !r.fav) rows[sec] = rows[sec].filter(function (x) { return x.id !== r.id; }); } renderDirectory(); return; }
    if (d('block')) { blockOpen = blockOpen === d('block') ? null : d('block'); renderDirectory(); return; }
    if (d('blockone')) { act('block', d('blockone')); rows[sec] = (rows[sec] || []).filter(function (x) { return x.id !== d('blockone'); }); blockOpen = null; renderDirectory(); return; }
    if (d('kind')) { act('blockKind', d('kind')); blockOpen = null; delete rows[sec]; loading[sec] = 0; setTimeout(renderDirectory, 300); return; }
    if (d('unkind')) { act('unblockKind', d('unkind')); delete rows[sec]; loading[sec] = 0; setTimeout(renderDirectory, 300); return; }
    if (d('cancel')) { blockOpen = null; renderDirectory(); return; }
    if (d('close')) { scrollToPage(0); return; }
    if (d('cap')) { act('cap', String(Math.max(256, (R.lib && R.lib.capMb || 4096) + parseInt(d('cap'), 10)))); return; }
  }

  return {
    onHost: function (h) {
      var n = h.radio || {};
      if (tapped && Date.now() < tapped.till && n.stationId !== tapped.id) return; // still the station before
      tapped = null;
      if (n.stationId && n.status === 'unplayable') lost[n.stationId] = String(n.say).replace('Can\'t play: ', '');
      else if (n.stationId && n.status === 'playing') delete lost[n.stationId];
      var kinds = (R.kinds || []).join();
      R = n;
      widget();
      if (S.page !== 1) return;
      if (!$('rList').getAttribute('data-built') || kinds !== (R.kinds || []).join()) renderDirectory(); else rowState();
    },
    onSection: function (name, json, l) {
      loading[name] = 0;
      try { rows[name] = JSON.parse(json); learned = JSON.parse(l); } catch (e) { rows[name] = []; }
      if (name === 'Videos' && window.Panels) rows[name] = Panels.sentLinks(rows[name]).filter(function (x) { return x.kind === 'yt'; });
      if (name === 'Favourites' && !rows[name].length && !picked) { sec = 'Lithuanian'; renderDirectory(); return; }
      if (name === sec && S.page === 1) renderDirectory();
    },
    renderDirectory: renderDirectory, place: place, showNow: showNow
  };
})();
window.Radio = RadioUI;

/* Dancing bars (owner, 2026-12-26): one timer moves all four together, exactly 5 times a second. A CSS animation per bar
   made the page redraw far more often (four rhythms out of step), which costs a car unit for nothing. */
var eqTimer = 0;
function eqRun(on) {
  if (!!eqTimer === on) return;
  clearInterval(eqTimer); eqTimer = 0;
  var bars = $('liveDot').querySelectorAll('i');
  if (!on) { Array.prototype.forEach.call(bars, function (b) { b.style.transform = ''; }); return; }
  eqTimer = setInterval(function () {
    if (document.hidden) return;
    Array.prototype.forEach.call(bars, function (b) { b.style.transform = 'scaleY(' + (0.2 + Math.random() * 0.8).toFixed(2) + ')'; });
  }, 200);
}
