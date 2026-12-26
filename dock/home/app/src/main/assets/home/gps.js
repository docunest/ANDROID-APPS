/* GPS page: Dock's GPS doctor on Car home (sky plot, per system, why, fixing, parked position). */
'use strict';
var GpsUI = (function () {
  var D = null, asked = 0;
  var COL = { GPS: '#3B82F6', Galileo: '#22C55E', GLONASS: '#EF4444', BeiDou: '#F59E0B', QZSS: '#A855F7', SBAS: '#94A3B8' };

  $('gpsFixBtn').onclick = function () { if (!Host || !D) return; Host.dockDo(D.running ? 'fixGpsStop' : 'fixGps'); asked = 0; };
  $('gpsDoctor').onclick = function () { if (Host) Host.openDoctor('gps'); };
  $('gpsPark').addEventListener('click', function (e) {
    var b = e.target.closest('[data-p]'); if (!b || !Host) return; Host.dockDo(b.getAttribute('data-p')); asked = 0;
  });

  function poll() { var now = Date.now(); if (Host && now - asked > 900) { asked = now; Host.dockLoad('gps'); if (window.GpsPick && !S.panel) GpsPick.ask(); } }

  /** Centre = straight up, rim = horizon, north up; filled = used in the fix, ring only = heard. */
  function sky(sats) {
    var R = 105, h = '<circle r="' + R + '" fill="#09101A" stroke="rgba(255,255,255,0.22)" stroke-width="2"></circle>' +
      '<circle r="' + (R * 2 / 3) + '" fill="none" stroke="#152030" stroke-width="2"></circle><circle r="' + (R / 3) + '" fill="none" stroke="#152030" stroke-width="2"></circle>' +
      '<path d="M0 -' + R + ' V' + R + ' M-' + R + ' 0 H' + R + '" stroke="#152030" stroke-width="2"></path>' +
      '<text x="0" y="-' + (R - 18) + '" fill="#8D9AAB" font-size="18" text-anchor="middle">N</text>';
    (sats || []).forEach(function (s) {
      var r = R * (90 - Math.max(0, Math.min(90, s.el))) / 90, a = s.az * Math.PI / 180;
      var x = r * Math.sin(a), y = -r * Math.cos(a), c = COL[s.sys] || '#9CA3AF', size = s.cn0 >= 25 ? 11 : 8;
      h += '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="' + size + '" fill="' + (s.used ? c : '#09101A') + '" stroke="' + c + '" stroke-width="3"' + (s.cn0 < 15 ? ' stroke-dasharray="3 3"' : '') + ' opacity="' + (0.45 + Math.min(1, s.cn0 / 40) * 0.55).toFixed(2) + '"></circle>';
    });
    $('gpsSky').innerHTML = h;
  }

  function render() {
    if (!D) return;
    sky(D.sats);
    var acc = D.acc != null ? '±' + Math.round(D.acc) + ' m' : 'no fix';
    $('gpsDetail').textContent = acc + (D.fixAgeS != null ? ' · fix ' + D.fixAgeS + ' s ago' : '') + ' · ' + D.used + ' used of ' + D.heard + ' heard' + (D.ttffS != null ? ' · first fix ' + D.ttffS + ' s' : '');
    $('gpsTable').innerHTML = (D.rows || []).map(function (r) {
      return '<div class="sattab"><b style="color:' + (COL[r.sys] || '#9CA3AF') + '">' + esc(r.sys) + '</b><span>' + r.heard + ' heard</span><span>' + r.strong + ' strong</span><span>' + r.orbits + ' orbit</span><span>' + r.used + ' used</span></div>';
    }).join('') || '<span style="font-size:18px;color:#8D9AAB">No satellites heard right now.</span>';
    $('gpsFixHead').textContent = D.running ? (D.auto ? 'Auto doctor fixing…' : 'Fixing…') : (D.autoDoctor ? 'Auto doctor: ' + D.autoDoctor.toLowerCase().replace('_', ' ') : 'GPS doctor');
    $('gpsFixText').textContent = D.summary || (D.running ? '' : 'Tap Fix GPS to run the fixes that worked best before.');
    $('gpsFixBtn').textContent = D.running ? 'Stop' : 'Fix GPS';
    // Parked position (emulated location after a cold start in a garage): say so, and let it go.
    var pk = $('gpsPark');
    if (D.mocking || D.parkedHolds) {
      pk.style.display = 'flex';
      pk.innerHTML = '<span class="fixhead" style="color:#EC4899">Emulated location: the parked position is shown</span><span class="fixtext">Waze and the other apps get the position saved before the car was switched off' + (D.parkedSavedAgoMin != null ? ' (' + D.parkedSavedAgoMin + ' min ago)' : '') + ', until the real GPS has a fix.</span><div class="hg10"><button class="chip" data-p="unpark">Use the real GPS now</button></div>';
    } else if (D.parkedProblem) {
      pk.style.display = 'flex'; pk.innerHTML = '<span class="fixtext">' + esc(D.parkedProblem) + '</span>';
    } else pk.style.display = 'none';
    $('gpsWhy').innerHTML = (D.why || []).map(function (w) { return '<span style="font-size:20px;color:#B6C1CE">' + esc(w) + '</span>'; }).join('');
    $('gpsLog').innerHTML = (D.log || []).slice(-6).map(function (l) { return '<span class="ell" style="font-size:18px;color:#8D9AAB">' + esc(l) + '</span>'; }).join('');
    fixGaps($('gpsPage'));
  }

  return {
    open: function () { asked = 0; poll(); },
    poll: poll,
    onData: function (d) { if (!d) { $('gpsFixHead').textContent = 'The background part isn\'t answering'; return; } D = d; if (S.page === 6) render(); }
  };
})();
