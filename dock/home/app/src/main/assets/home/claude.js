/* Claude on the unit (owner, 2026-12-26): a 🎤 button — say what you want — the car's context goes along — the answer as a card,
   places with Drive. Plus ready-made buttons (Index now / Index this area). The work is done by the background part
   (core/ClaudeCar.kt): Claude Code stays open from 1 min after power-on, so an answer takes seconds. */
'use strict';
var ClaudeUI = (function () {
  var st = {}, timer = 0, page = 'Home';
  var QUICK = [
    ['Index now', 'Index now: refresh Explore for 20 km around the car (MapPal explore_brief mode "now").'],
    ['Index this area', 'Index this area: refresh Explore for 100 km around the destination (MapPal explore_brief mode "area").'],
    ['What\'s worth seeing near here?', 'What is worth seeing within 30 km of here today? Hidden gems over top-10 lists; places a big camper can reach and park at.'],
    ['Where can we sleep tonight?', 'Where can we sleep tonight near our route or destination with this camper? Campsites or legal overnight spots, with what you know about them.']
  ];
  function poll() { if (!window.Host || !Host.claudeState) return; try { st = JSON.parse(Host.claudeState()); } catch (e) { st = { state: 'off' }; } draw(); }
  function loop(on) { clearInterval(timer); timer = on ? setInterval(poll, 700) : 0; }
  function listen() { if (!Host || !Host.claudeListen) return; if (st.state === 'listening') Host.claudeStop(); else Host.claudeListen(page); setTimeout(poll, 250); }
  var WORD = { idle: 'Tap and speak', listening: 'Listening… tap to send', hearing: 'Writing out what you said…', thinking: 'Claude is thinking…', done: 'Tap to ask again', error: 'Tap to try again', off: 'Claude isn\'t reachable' };
  function draw() {
    var b = $('clBody'); if (!b) return;
    var s = st.state || 'idle', busy = s === 'hearing' || s === 'thinking';
    $('clMic').className = 'clmic ' + s; $('clMic').disabled = busy;
    setT('clWord', WORD[s] || s); setT('clSecs', (s === 'listening' || busy) && st.secs ? st.secs + ' s' : st.tookMs && s === 'done' ? 'answered in ' + Math.round(st.tookMs / 1000) + ' s' : '');
    setT('clHeard', st.heard ? '“' + st.heard + '”' : '');
    var ans = s === 'error' ? st.error : s === 'done' ? st.say : ''; setT('clSay', ans); $('clSay').classList.toggle('err', s === 'error');
    var key = s + JSON.stringify(st.places || []);
    if ($('clPlaces').getAttribute('data-k') !== key) {
      $('clPlaces').setAttribute('data-k', key);
      $('clPlaces').innerHTML = s !== 'done' ? '' : (st.places || []).map(function (p, i) {
        return '<div class="clplace"><span class="cltx"><b class="ell">' + esc(p.name) + '</b><span>' + esc(p.note || '') + '</span></span>' +
          '<button class="chip go" data-go="' + i + '">Drive</button></div>';
      }).join('');
    }
    setT('clReady', st.ready === false && s === 'idle' ? 'Claude is starting on the unit — the first answer takes ~15 s.' : '');
  }
  function render(body) {
    if (!$('clBody')) {
      body.innerHTML = '<div id="clBody" class="clbody scrolly"><div class="cltop"><button id="clMic" class="clmic" aria-label="Speak to Claude">' +
        svgIcon('M12 3a3 3 0 0 1 3 3v6a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3 M5 11a7 7 0 0 0 14 0 M12 18v3', 54) + '</button>' +
        '<div class="clwords"><b id="clWord"></b><span id="clSecs"></span><span id="clHeard" class="clheard"></span></div></div>' +
        '<div id="clSay" class="clsay"></div><div id="clPlaces" class="vg8"></div>' +
        '<div class="clquick">' + QUICK.map(function (q, i) { return '<button class="chip" data-q="' + i + '">' + esc(q[0]) + '</button>'; }).join('') + '</div>' +
        '<span id="clReady" class="cknote"></span></div>';
      $('clMic').onclick = listen;
    }
    poll();
  }
  PANELS.Claude = {
    title: 'Claude',
    enter: function () { loop(true); },
    leave: function () { loop(false); if (st.state === 'listening' && Host) Host.claudeCancel(); },
    render: render,
    onClick: function (e) {
      var q = e.target.closest('[data-q]'); if (q && Host && Host.claudeAsk) { Host.claudeAsk(QUICK[+q.getAttribute('data-q')][1], page); setTimeout(poll, 300); return; }
      var g = e.target.closest('[data-go]'); if (g && st.places) { var p = st.places[+g.getAttribute('data-go')]; if (p && Host) Host.navigate(p.name, '', p.lat, p.lng); }
    }
  };
  // 🎤 in Explore's header: straight to Claude, listening.
  if (PANELS.Explore) {
    var ex = PANELS.Explore, tools = ex.tools, onTool = ex.onTool;
    ex.tools = function () { return (tools ? tools() : '') + '<button class="chip" data-ask="1">🎤 Ask Claude</button>'; };
    ex.onTool = function (e) { if (e.target.closest('[data-ask]')) { ClaudeUI.open(true, 'Explore'); return; } if (onTool) onTool(e); };
  }
  return {
    /** Opens the panel; [talk]: start listening right away. */
    open: function (talk, from) { page = from || S.panel || 'Home'; openPanel('Claude'); if (talk) setTimeout(listen, 150); }
  };
})();
