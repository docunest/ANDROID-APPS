/* Tests and tools (owner, 2026-12-26): every probe as a test with Run / Run all, Claude's write-up, the switches for the
   experiments (boot logging…) and the old tool screens, in one place. A test only records and sends to MapPal: the owner asks
   a Claude session to read it (no write-up on the unit). Data: Tests.kt (list in assets/tests.json). */
'use strict';
var TestsUI = (function () {
  var T = null, timer = 0;
  var TOOLS = [
    ['gps', 'GPS doctor'], ['fix', 'GPS fix report'], ['wifi', 'Wi-Fi doctor'], ['net', 'Network dashboard'],
    ['offline', 'Offline map data'], ['idrive', 'iDrive test'], ['log', 'Debug log'], ['settings', 'Background part'],
    ['@CarModes', 'Car modes'], ['@Tasks', 'Running apps'], ['@Updates', 'Updates and restart'],
    ['@GpsCompare', 'Compare GPS (unit and BMW)']
  ];
  function load() { try { T = JSON.parse(Host ? Host.tests() : '{}'); } catch (e) { T = null; } }
  function poll() { clearTimeout(timer); if (S.panel !== 'Tests') return; load(); renderPanel(); timer = setTimeout(poll, busy() ? 1500 : 5000); }
  function busy() { return !!(T && T.tests && T.tests.some(function (t) { return t.state === 'running'; })); }
  function ago(at) { var m = Math.round((Date.now() - at) / 60000); return m < 1 ? 'just now' : m < 90 ? m + ' min ago' : m < 2880 ? Math.round(m / 60) + ' h ago' : Math.round(m / 1440) + ' days ago'; }
  function mmss(s) { return Math.floor(s / 60) + ':' + ('0' + (s % 60)).slice(-2); }
  function line(t) {
    if (t.state === 'running') return '<span style="color:#2E8BFF">● Recording' + (t.left ? ', ' + mmss(t.left) + ' left' : '…') + '</span>' + (t.note ? '<br><b style="font-size:24px;color:#FFFFFF">' + esc(t.note) + '</b>' : '');
    if (t.state === 'error') return '<span style="color:#FF5A5A">● Failed: ' + esc(t.note) + '</span>';
    if (t.state === 'done') return '<span style="color:#3DDC97">✓</span> Recorded ' + Math.max(1, Math.round(t.size / 1000)) + ' KB' + (t.note ? ' (' + esc(t.note) + ')' : '') + ', sent to MapPal <span style="color:#6B7787">· ' + ago(t.at) + '</span>';
    return esc(t.about || '') + ' · ' + (t.minutes ? t.minutes + ' min' : 'instant');
  }
  function card(t) {
    var run = t.state === 'running';
    var btn = run ? '<button class="chip" data-stop="' + t.id + '" style="border-color:#FF8A3D">■ Stop</button>'
      : '<button class="chip" data-run="' + t.id + '" style="border-color:' + (t.active ? '#FF8A3D' : '#3DDC97') + '">▶ ' + (t.state === 'done' ? 'Again' : 'Run') + '</button>';
    return '<div class="row" style="min-height:84px"><div class="main" style="flex:1;min-width:0;display:flex;flex-direction:column;justify-content:center;padding:8px 0 8px 16px"><span class="t ell">' + esc(t.name) + (t.active ? ' <span style="color:#FF8A3D;font-size:16px">changes things</span>' : '') + '</span>' +
      '<span class="i" style="white-space:normal">' + line(t) + '</span></div>' + btn + '</div>';
  }
  function sw(s) {
    return '<div class="row"><button class="main" data-sw="' + s.key + '" data-on="' + (s.on ? 1 : 0) + '"><span class="t ell">' + esc(s.name) + '</span><span class="i" style="white-space:normal">' + esc(s.about) + '</span></button>' +
      '<button class="chip" data-sw="' + s.key + '" data-on="' + (s.on ? 1 : 0) + '" style="min-width:96px;justify-content:center;border-color:' + (s.on ? '#3DDC97' : 'rgba(255,255,255,0.2)') + ';color:' + (s.on ? '#3DDC97' : '#8D9AAB') + '">' + (s.on ? 'On' : 'Off') + '</button></div>';
  }
  function head(t) { return '<span class="i" style="font-size:20px;color:#8D9AAB;padding:14px 4px 2px">' + t + '</span>'; }
  PANELS.Tests = {
    title: 'Tests and tools',
    enter: function () { T = null; setTimeout(poll, 0); },
    leave: function () { clearTimeout(timer); },
    tools: function () {
      var n = T && T.tests ? T.tests.filter(function (t) { return !t.active; }) : [], mx = n.reduce(function (m, t) { return Math.max(m, t.minutes); }, 0);
      return (busy() ? '<button class="chip" data-all="stop" style="border-color:#FF8A3D">■ Stop all</button>' : '') +
        '<button class="chip" data-all="run" style="border-color:#3DDC97">▶ Run all ' + n.length + ' · ~' + Math.ceil(mx + 1) + ' min</button>';
    },
    onTool: function (e) {
      var b = e.target.closest('[data-all]'); if (!b || !Host) return;
      if (b.getAttribute('data-all') === 'run') Host.testRun('all'); else Host.testStop('all');
      setTimeout(poll, 400);
    },
    render: function (body) {
      if (!T || !T.tests) { body.innerHTML = '<div class="empty">' + (T ? 'The background part isn\'t answering.' : 'Loading the tests…') + '</div>'; return; }
      var y = body.scrollTop, groups = [], by = {};
      T.tests.forEach(function (t) { if (!by[t.group]) { by[t.group] = []; groups.push(t.group); } by[t.group].push(t); });
      body.innerHTML = '<div class="vg8">' +
        '<span class="i" style="font-size:18px;color:#8D9AAB;padding:0 4px">Tests record and send everything to MapPal. Ask Claude in a session to read the results.' + '</span>' +
        groups.map(function (g) { return head(esc(g)) + by[g].map(card).join(''); }).join('') +
        head('Switches') + (T.switches || []).map(sw).join('') +
        head('Tool screens') + '<div style="display:flex;flex-wrap:wrap;gap:8px">' + TOOLS.map(function (x) { return '<button class="chip" data-tool="' + x[0] + '">' + esc(x[1]) + '</button>'; }).join('') + '</div>' +
        '</div>';
      body.scrollTop = y;
    },
    onClick: function (e) {
      if (!Host) return;
      var b = e.target.closest('[data-run],[data-stop],[data-sw],[data-tool]'); if (!b) return;
      if (b.hasAttribute('data-run')) Host.testRun(b.getAttribute('data-run'));
      else if (b.hasAttribute('data-stop')) Host.testStop(b.getAttribute('data-stop'));
      else if (b.hasAttribute('data-sw')) Host.switchSet(b.getAttribute('data-sw'), b.getAttribute('data-on') !== '1');
      else if (b.hasAttribute('data-tool')) { var k = b.getAttribute('data-tool'); if (k[0] === '@') { openPanel(k.slice(1)); return; } Host.openDoctor(k); return; }
      setTimeout(poll, 400);
    }
  };
  return { poll: poll };
})();
