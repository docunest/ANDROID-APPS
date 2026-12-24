/* Music and podcasts on YouTube's site (owner, 2026-12-24), run by VideoWeb.kt after ytclean.js.
   __pick('music'): only 2:30 to 6:00. __pick('talk'): 20 minutes or more, from a channel that is well known, or that our server
   says is big and old enough (AI-made channels are mostly new or small). __pick(''): everything.
   What is hidden is counted in a line at the top, with a button that shows it. */
(function () {
  if (window.__pick) return;
  var mode = '', known = null, good = {}, asked = {}, show = false, due = 0, line = null, H = document.documentElement;
  var CARDS = 'ytm-video-with-context-renderer,ytm-compact-video-renderer,yt-lockup-view-model,ytm-compact-playlist-renderer,ytm-compact-radio-renderer,ytm-compact-channel-renderer';
  var css = '.cp-off{display:none!important}#cp-line{display:flex;align-items:center;padding:0 12px;min-height:40px;font:14px sans-serif;background:#0B1017;color:#E6ECF3}' +
    '#cp-line span{flex:1}#cp-line button{min-height:40px;padding:0 12px;background:none;border:0;color:#7DB8FF;font:600 14px sans-serif}';
  function secs(c) {
    var b = c.querySelectorAll('badge-shape,ytm-thumbnail-overlay-time-status-renderer');
    for (var i = 0; i < b.length; i++) { var t = b[i].textContent.trim(); if (/^\d{1,3}(:\d\d){1,2}$/.test(t)) return t.split(':').reduce(function (a, x) { return a * 60 + +x; }, 0); }
    return -1; // a playlist, a channel, or live
  }
  function who(c) { var a = c.querySelector('a[href^="/@"]'); return a ? decodeURIComponent(a.getAttribute('href').slice(2).split(/[\/?]/)[0]).toLowerCase() : ''; }
  /** '' = stays, else why not: "length", "channel" (unknown), "wait" (being asked). */
  function why(c) {
    var s = secs(c);
    if (mode === 'music') return s >= 150 && s <= 360 ? '' : 'length';
    if (s < 1200) return 'length';
    if (/^\/(@|channel|c\/|user)/.test(location.pathname)) return ''; // the channel was chosen
    var w = who(c); if (!w) return 'channel';
    if (known[w] || good[w]) return '';
    if (!asked[w]) { asked[w] = 1; return 'ask'; }
    return 'channel';
  }
  function run() {
    due = 0;
    if (!document.getElementById('cp-css')) { var st = document.createElement('style'); st.id = 'cp-css'; st.textContent = css; (document.head || H).appendChild(st); }
    var n = { all: 0, on: 0, length: 0, channel: 0 }, ask = [];
    [].forEach.call(document.querySelectorAll(CARDS), function (c) {
      var y = mode && (mode !== 'talk' || known) ? why(c) : '';
      if (y === 'ask') { ask.push(who(c)); y = 'channel'; }
      if (mode) { n.all++; if (y) n[y]++; else n.on++; }
      c.classList.toggle('cp-off', !!y && !show);
    });
    if (ask.length) try { CarPick.ask(ask.slice(0, 50).join(' ')); } catch (e) {}
    // Nothing fits however far it loads: stop loading more (the phone's data), the line says what to do.
    var more = document.querySelector('ytm-continuation-item-renderer'); if (more) more.classList.toggle('cp-off', !!mode && !show && n.all > 150 && n.on < 4);
    head(n);
  }
  function head(n) {
    var app = document.querySelector('ytm-search,ytm-browse'), off = n.all - n.on;
    if (!mode || !app || !n.all) { if (line) line.remove(); line = null; return; }
    if (!line) { line = document.createElement('div'); line.id = 'cp-line'; line.appendChild(document.createElement('span')); var b = document.createElement('button'); b.onclick = function () { show = !show; run(); }; line.appendChild(b); }
    if (line.parentNode !== app) app.insertBefore(line, app.firstChild);
    var t = (mode === 'music' ? 'Songs, 2:30 to 6 min' : 'Podcasts, 20 min and up') + (off ? ' \u00b7 ' + off + ' hidden' + (n.channel ? ' (' + n.channel + ' unknown channels)' : '') : '');
    var s = line.firstChild, k = line.lastChild; if (s.textContent !== t) s.textContent = t;
    var l = show ? 'Hide' : 'Show all'; if (k.textContent !== l) k.textContent = l; k.style.display = off ? '' : 'none';
  }
  function soon() { if (!due && (mode || line)) due = setTimeout(run, 250); }
  window.__pick = function (m, list) {
    if (list && !known) { known = {}; list.split(' ').forEach(function (h) { known[h] = 1; }); }
    if (m !== mode) show = false;
    mode = m; run();
  };
  /** Our server's word on channels asked about. */
  window.__good = function (list) { list.forEach(function (h) { good[h] = 1; }); soon(); };
  new MutationObserver(function (m) { for (var i = 0; i < m.length; i++) if (!line || !line.contains(m[i].target)) { soon(); return; } }).observe(H, { childList: true, subtree: true });
})();
