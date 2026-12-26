/* Radio widget + directory page (SPEC §10–11). Data: H.radio from the app; sections via Host.radioLoad(). */
'use strict';
var RadioUI = (function () {
  // Videos: YouTube videos and playlists sent to the car (they play in Video, the radio pauses).
  var SECTIONS = ['Favourites', 'Lithuanian', 'Local', 'Global', 'Saved', 'Videos'];
  var sec = 'Favourites', picked = false, rows = {}, learned = {}, blockOpen = null, loading = {};
  var R = {};

  function act(a, arg) { if (Host) Host.radio(a, arg || ''); }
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

  function widget() {
    var playing = !!R.playing;
    setT('stName', R.mode === 'offline' ? 'Saved songs' : (R.station || 'Radio'));
    // Bars only while sound really leaves the unit; grey = off, yellow = on its way, red = this station can't play here.
    var st = R.status || 'off', eq = st === 'playing' || st === 'saved';
    setT('stSong', R.say ? ' · ' + R.say : R.title ? ' · ' + R.title : (R.mode === 'offline' ? ' · offline' : (R.station ? '' : ' · tap play: stations from Vilnius')));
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
    var page = $('radioPage');
    if (!page.getAttribute('data-built')) {
      page.setAttribute('data-built', '1');
      page.innerHTML = '<div class="hg8" id="rSecs"></div><div class="vg8 scrolly" id="rRows" style="flex:1;min-height:0"></div><div id="rFoot" class="hg10" style="flex:none;align-items:center;flex-wrap:wrap"></div>';
      page.addEventListener('click', onClick);
    }
    $('rSecs').innerHTML = SECTIONS.map(function (s) { return '<button class="sect' + (s === sec ? ' on' : '') + '" data-sec="' + s + '">' + s + '</button>'; }).join('') +
      '<button class="chip" data-close="1" style="flex:none">Close</button>';
    var list = rows[sec];
    if (!list) { load(sec); $('rRows').innerHTML = '<div class="empty">Loading stations…</div>'; }
    else if (!list.length) $('rRows').innerHTML = '<div class="empty">' + (sec === 'Favourites' ? 'No stations here yet. Star a station to keep it in Favourites.' : sec === 'Saved' ? 'No saved songs yet. Songs heard for 3 minutes or more are kept here.' : sec === 'Videos' ? 'Share a YouTube video or playlist to the car and it shows here.' : 'No stations found here (needs signal once).') + '</div>';
    else $('rRows').innerHTML = list.map(function (r) {
      if (sec === 'Videos') return '<div class="row"><button class="main" data-video="' + list.indexOf(r) + '"><span class="t ell">' + (r.yt === 'playlist' ? '▶▶ ' : '▶ ') + esc(r.title) + '</span><span class="i ell">' + (r.yt === 'playlist' ? 'YouTube playlist' : 'YouTube video') + '</span></button></div>';
      if (sec === 'Saved') return '<div class="row' + (R.mode === 'offline' && R.title === r.name ? ' on' : '') + '"><button class="main" data-saved="' + esc(r.file) + '"><span class="t ell">' + esc(r.name) + '</span><span class="i ell">' + esc(r.info) + '</span></button></div>';
      var on = r.id === R.stationId;
      var h = '<div class="row' + (on ? ' on' : '') + '"><button class="main" data-play="' + esc(r.id) + '"><span class="t ell">' + esc(r.name) + '</span><span class="i ell">' + esc(r.info) + '</span></button>' +
        '<button class="ib" data-fav="' + esc(r.id) + '" aria-label="' + (r.fav ? 'Remove from favourites' : 'Add to favourites') + '" style="color:' + (r.fav ? '#F2C46B' : '#8D9AAB') + '">' + svgIcon(STAR, 28, 'fill="' + (r.fav ? '#F2C46B' : 'none') + '" stroke="currentColor" stroke-width="2" stroke-linejoin="round"') + '</button>' +
        '<button class="ib" data-block="' + esc(r.id) + '" aria-label="Block ' + esc(r.name) + ' for good">' + svgIcon(BLOCK, 26, 'fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"') + '</button></div>';
      if (blockOpen === r.id) h += '<div class="hg8" style="flex:none;flex-wrap:wrap;padding:0 8px 8px"><button class="chip" data-blockone="' + esc(r.id) + '">This station</button>' +
        kindsFor(r).map(function (k) { return '<button class="chip" data-kind="' + esc(k[0]) + '">' + esc(k[1]) + '</button>'; }).join('') + '<button class="chip" data-cancel="1">Cancel</button></div>';
      return h;
    }).join('');
    var lib = R.lib || {};
    var foot = '<span style="font-size:18px;color:' + (R.mode === 'offline' ? '#FFB27F' : (R.online ? '#3DDC97' : '#8D9AAB')) + '">' + (R.mode === 'offline' ? 'Offline · saved songs' : (R.online ? 'Online' + (R.quality ? ' · ' + esc(R.quality) : '') : (R.say ? esc(R.say) : 'Online when playing'))) + '</span>' +
      '<span style="font-size:18px;color:#8D9AAB">Saved ' + (lib.count || 0) + ' songs · ' + (lib.mb || 0) + ' MB of ' + Math.round((lib.capMb || 4096) / 1024 * 10) / 10 + ' GB</span>' +
      '<button class="chip" data-cap="-1024">−1 GB</button><button class="chip" data-cap="1024">+1 GB</button>';
    (R.kinds || []).forEach(function (k) { foot += '<button class="chip" data-unkind="' + esc(k) + '">Blocked: ' + esc(k.replace('lang:', '').replace('cc:', 'from ')) + ' ✕</button>'; });
    if (R.keys && R.keys.length) foot += '<span style="font-size:18px;color:#8D9AAB" class="ell">Wheel keys seen: ' + esc(R.keys.slice(-3).join(', ')) + '</span>';
    if (learned.likes && learned.likes.length) foot += '<span style="font-size:18px;color:#8D9AAB" class="ell">You keep: ' + esc(learned.likes.slice(0, 3).join(', ')) + '</span>';
    $('rFoot').innerHTML = foot;
    fixGaps(page);
  }

  function onClick(e) {
    var b = e.target.closest('button'); if (!b) return;
    var d = function (k) { return b.getAttribute('data-' + k); };
    if (d('sec')) { sec = d('sec'); picked = true; blockOpen = null; delete rows[sec]; loading[sec] = 0; renderDirectory(); return; }
    if (d('play')) { act('station', d('play')); return; }
    if (d('saved')) { act('saved', d('saved')); return; }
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
      var was = R.stationId + '|' + R.mode + '|' + R.title;
      R = h.radio || {};
      widget();
      if (S.page === 1 && (was !== R.stationId + '|' + R.mode + '|' + R.title || !$('radioPage').getAttribute('data-built'))) renderDirectory();
      else if (S.page === 1 && $('rFoot')) { /* keep the list, refresh the footer only every few seconds */ if (Date.now() % 5000 < 1000) renderDirectory(); }
    },
    onSection: function (name, json, l) {
      loading[name] = 0;
      try { rows[name] = JSON.parse(json); learned = JSON.parse(l); } catch (e) { rows[name] = []; }
      if (name === 'Videos' && window.Panels) rows[name] = Panels.sentLinks(rows[name]).filter(function (x) { return x.kind === 'yt'; });
      if (name === 'Favourites' && !rows[name].length && !picked) { sec = 'Lithuanian'; renderDirectory(); return; }
      if (name === sec && S.page === 1) renderDirectory();
    },
    renderDirectory: renderDirectory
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
