/* Updates and restart (owner, 2026-12-22): our own apps on this unit with their versions, the HOME screen, restarts.
   Numbers and buttons: Dock's OwnApps and HomeScreen. */
'use strict';
var UpdatesUI = (function () {
  var D = null, last = '', timer = 0, armed = '', armedAt = 0, doing = '';
  function size(b) { return b ? (b / 1048576).toFixed(1) + ' MB' : '–'; }
  function when(t) { var d = new Date(t), days = Math.round((new Date().setHours(0, 0, 0, 0) - new Date(t).setHours(0, 0, 0, 0)) / 86400000); return !t || isNaN(d) ? '–' : (days === 0 ? 'today' : days === 1 ? 'yesterday' : d.getDate() + '.' + two(d.getMonth() + 1)) + ' ' + hhmm(+d); }
  function ask() { clearTimeout(timer); if (S.panel !== 'Updates') return; if (Host) Host.dockLoad('ownApps'); timer = setTimeout(ask, D && D.apps.some(function (a) { return a.busy; }) ? 1500 : 4000); }
  /** A button that acts on the second tap. */
  function sure(k, label, cls) { return '<button class="chip' + (armed === k ? ' sure' : cls || '') + '" data-u="' + esc(k) + '">' + (armed === k ? 'Tap again' : label) + '</button>'; }
  function app(a) {
    var fresh = a.newBuild && a.build && a.newBuild > a.build, have = !!a.build;
    var st = a.busy ? '<span class="upst">' + esc(a.busy) + '</span>' : a.failed ? '<span class="upst bad">Install failed</span>' : !have ? '<span class="upst">Not installed</span>' : fresh ? '<span class="upst new">New version</span>' : a.newBuild ? '<span class="upst ok">Up to date</span>' : '<span class="upst">Not checked yet</span>';
    return '<div class="uprow"><div class="uphead"><b>' + esc(a.name) + '</b>' + st + (a.busy ? '' : '<button class="chip' + (fresh || !have ? ' go' : '') + '" data-u="up:' + esc(a.pkg) + '">' + (!have ? 'Install' : fresh ? 'Update now' : 'Install again') + '</button>') + '</div>' +
      '<div class="upgrid"><span>Here</span><b>' + esc(a.ver || '–') + '</b><i>' + size(a.size) + '</i><i>installed ' + when(a.at) + '</i>' +
      '<span>Newest</span><b>' + (a.newBuild ? esc((a.ver || '1.').split('.')[0] + '.' + a.newBuild) : '–') + '</b><i>' + size(a.newSize) + '</i><i>released ' + when(Date.parse(a.newAt || '')) + '</i></div></div>';
  }
  PANELS.Updates = {
    title: 'Updates and restart',
    enter: function () { D = null; last = ''; armed = doing = ''; if (Host) Host.ownDo('ownCheck', ''); setTimeout(ask, 0); },
    leave: function () { clearTimeout(timer); },
    render: function (body) {
      if (D === null) { body.innerHTML = '<div class="empty">Asking Dock…</div>'; return; }
      if (!D.apps) { body.innerHTML = '<div class="empty">Dock isn\'t answering, or needs its update first.</div>'; return; }
      var y = body.scrollTop;
      body.innerHTML = '<div class="vg10">' + (doing ? '<div class="tknote">' + esc(doing) + '</div>' : '') +
        '<div class="hg10 upbtns">' + sure('home', 'Restart Car home') + sure('reboot', 'Restart the head unit') + '</div>' +
        D.apps.map(app).join('') +
        '<div class="uprow"><div class="uphead"><b>Home screen</b></div><span class="i upnote">What the Home button and a start of the unit open. If Car home is chosen but doesn\'t come up within 3 minutes, the one before goes back.</span><div class="hg8 upbtns">' +
        (D.home || []).map(function (h) { return h.on ? '<span class="chip sel">✓ ' + esc(h.name) + '</span>' : sure('h:' + h.comp, esc(h.name)); }).join('') + '</div></div></div>';
      body.scrollTop = y;
    },
    onClick: function (e) {
      var b = e.target.closest('[data-u]'); if (!b || !Host) return; var k = b.getAttribute('data-u');
      if (k.indexOf('up:') === 0) { doing = ''; Host.ownDo('ownUpdate', k.slice(3)); D.apps.forEach(function (a) { if (a.pkg === k.slice(3)) a.busy = 'Checking…'; }); clearTimeout(timer); timer = setTimeout(ask, 1200); }
      else if (armed !== k) { armed = k; armedAt = Date.now(); }
      else {
        armed = '';
        if (k === 'home') { doing = 'Restarting Car home…'; Host.ownDo('homeRestart', ''); }
        if (k === 'reboot') { doing = 'Restarting the head unit…'; Host.ownDo('reboot', ''); }
        if (k.indexOf('h:') === 0) { doing = ''; Host.ownDo('homeScreen', k.slice(2)); clearTimeout(timer); timer = setTimeout(ask, 1500); }
      }
      renderPanel();
    }
  };
  return {
    onData: function (d) {
      if (S.panel !== 'Updates') return;
      if (armed && Date.now() - armedAt > 5000) { armed = ''; last = ''; }
      var j = JSON.stringify(d); if (j !== last) { last = j; D = d || {}; renderPanel(); }
      ask2();
    }
  };
  function ask2() { clearTimeout(timer); timer = setTimeout(ask, D && D.apps && D.apps.some(function (a) { return a.busy; }) ? 1500 : 4000); }
})();
