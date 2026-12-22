/* CPU and memory beside the clock, and the task manager behind them (owner, 2026-12-22). Numbers: Load.kt, Dock's Tasks. */
'use strict';
var LoadUI = (function () {
  var T = null, sort = 'mb', timer = 0, armed = '', armedAt = 0, note = '', busy = '';
  function pc(v) { return v == null ? '–' : v + '%'; }
  function gb(mb) { return mb >= 1000 ? (mb / 1024).toFixed(1) + ' GB' : Math.round(mb) + ' MB'; }
  function icon(pkg) {
    if (!apps) appList(); // the Apps page's own list has the icons
    var a = (apps || []).filter(function (x) { return x.pkg === pkg && x.icon; })[0];
    return a ? '<img alt="" src="' + a.icon + '">' : '<span class="noic">' + (pkg === 'system' ? '⚙️' : pkg === 'web' ? '🌐' : pkg === 'com.docunest.dock.home' ? '🏠' : '▫️') + '</span>';
  }
  function ask() { clearTimeout(timer); if (S.panel !== 'Tasks') return; if (Host) Host.tasks(); timer = setTimeout(ask, 10000); } // in case no answer comes
  function rows() {
    // The rest of Android as a line of its own at the end: it can't be stopped.
    var l = T.apps.filter(function (a) { return a.pkg !== 'system' && (a.mb >= 5 || a.cpu >= 0.5); }).sort(function (a, b) { return (b[sort] || 0) - (a[sort] || 0) || b.mb - a.mb; });
    return l.concat(T.apps.filter(function (a) { return a.pkg === 'system'; }));
  }
  function row(a) {
    var pri = H.zone && H.zone.pkg === a.pkg, own = a.pkg === 'com.docunest.dock.home' || a.pkg === 'com.docunest.dock', sure = armed === a.pkg;
    var b = busy === a.pkg ? '<span class="tkno">' + (pri ? 'Restarting…' : 'Stopping…') + '</span>'
      : a.stop ? '<button class="chip' + (sure ? ' sure' : '') + '" data-k="' + esc(a.pkg) + '">' + (sure ? 'Tap again' : pri ? 'Restart' : 'Stop') + '</button>'
      : '<span class="tkno">' + (own ? 'Needed here' : a.pkg === 'web' ? 'Ends with its app' : 'System') + '</span>';
    return '<div class="row tk">' + icon(a.pkg) + '<span class="t ell">' + esc(a.name) + '</span><span class="tkn' + (a.cpu >= 25 ? ' hot' : '') + '">' + (a.cpu == null ? '–' : a.cpu < 10 ? a.cpu.toFixed(1) + '%' : Math.round(a.cpu) + '%') + '</span><span class="tkn">' + gb(a.mb) + '</span>' + b + '</div>';
  }
  PANELS.Tasks = {
    title: 'Running',
    enter: function () { T = null; armed = busy = note = ''; setTimeout(ask, 0); },
    leave: function () { clearTimeout(timer); },
    tools: function () {
      return '<button class="chip' + (sort === 'cpu' ? ' sel' : '') + '" data-s="cpu">CPU</button><button class="chip' + (sort === 'mb' ? ' sel' : '') + '" data-s="mb">Memory</button><button class="chip" data-s="free">Free up</button>';
    },
    onTool: function (e) {
      var b = e.target.closest('[data-s]'), s = b && b.getAttribute('data-s'); if (!s) return;
      if (s === 'free') { note = 'Closing apps that only wait in the background…'; PANELS.Tasks.was = T && T.freeMb; if (Host) Host.taskStop(''); } else sort = s;
      renderPanel();
    },
    render: function (body) {
      if (!T) { body.innerHTML = '<div class="empty">Looking at what runs…</div>'; return; }
      if (T.error) { body.innerHTML = '<div class="empty">' + esc(T.error) + '</div>'; return; }
      var y = body.scrollTop;
      body.innerHTML = '<div class="tksum"><span>CPU <b>' + pc(T.cpu) + '</b></span><span>Memory <b>' + pc(T.ram) + '</b> <i>' + gb(T.freeMb) + ' free of ' + gb(T.totalMb) + '</i></span></div>' +
        (note ? '<div class="tknote">' + esc(note) + '</div>' : '') + '<div class="vg8">' + rows().map(row).join('') + '</div>';
      body.scrollTop = y;
    },
    onClick: function (e) {
      var b = e.target.closest('[data-k]'); if (!b || !Host) return; var k = b.getAttribute('data-k');
      if (armed !== k) { armed = k; armedAt = Date.now(); note = ''; }
      else { armed = ''; busy = k; note = ''; Host.taskStop(k); if (H.zone && H.zone.pkg === k) setTimeout(function () { busy = ''; ask(); }, 6000); }
      renderPanel(); fixGaps(body());
    }
  };
  function body() { return $('panelBody'); }
  $('loadBtn').addEventListener('click', function () { if (S.panel === 'Tasks') closePanel(); else openPanel('Tasks'); });
  return {
    onHost: function (l) {
      if (!l || l.ram == null) return;
      $('loadCpu').textContent = pc(l.cpu); $('loadRam').textContent = pc(l.ram);
      $('loadCpu').className = l.cpuHot ? 'hot' : ''; $('loadRam').className = l.ramHot ? 'hot' : '';
      $('loadBtn').setAttribute('aria-label', 'Processor ' + pc(l.cpu) + ', memory ' + pc(l.ram) + ' used. Tap for the running apps');
    },
    onTasks: function (json) {
      var first = !T, was = PANELS.Tasks.was;
      try { T = JSON.parse(json); } catch (e) { T = { error: 'No answer' }; }
      if (S.panel !== 'Tasks') return;
      if (busy && !(H.zone && H.zone.pkg === busy)) {
        var still = (T.apps || []).filter(function (a) { return a.pkg === busy; })[0];
        note = still ? still.name + ' started again by itself: Android or another app needs it.' : 'Stopped. It starts again when you open it.'; busy = '';
      }
      if (was != null && T.freeMb != null) { note = T.freeMb - was > 20 ? 'Freed ' + gb(T.freeMb - was) + '.' : 'Nothing more to free.'; PANELS.Tasks.was = null; }
      // A list that moves under the finger stops the wrong app: it waits while "Tap again" shows.
      if (armed && Date.now() - armedAt > 5000) armed = '';
      if (!armed || first) renderPanel();
      clearTimeout(timer); timer = setTimeout(ask, first && T.cpu == null ? 1200 : 3000);
    }
  };
})();
