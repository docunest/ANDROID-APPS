/* Wi-Fi page (owner, 2026-12-22): saved networks in range (tap = go there), how the link is doing, data
   used, and Dock's Wi-Fi doctor: what it's doing or waiting for, with buttons that skip the wait. */
'use strict';
var WifiUI = (function () {
  var D = null, asked = 0, answered = 0, rows = '';
  var LINK = { GREAT: 'Great', OK: 'Good', POOR: 'Poor', BAD: 'Bad', UNKNOWN: 'Measuring' };

  function poll() { var now = Date.now(); if (Host && now - asked > 900) { asked = now; Host.dockLoad('wifi'); } }
  function send(what) { if (Host && Host.wifiDo) { Host.wifiDo(what); asked = 0; setTimeout(poll, 250); } }
  function bars(rssi) { return rssi >= -60 ? 3 : rssi >= -72 ? 2 : 1; }
  function secs(s) { return s < 60 ? s + ' s' : s < 3600 ? Math.floor(s / 60) + ' min' : Math.floor(s / 3600) + ' h ' + Math.floor(s % 3600 / 60) + ' min'; }
  function gb(b) { if (b == null) return '–'; var g = b / 1e9; return (g < 10 ? g.toFixed(2) : g.toFixed(1)) + ' GB'; }
  function set(id, t) { var el = $(id); if (el.textContent !== t) el.textContent = t; }
  var ICON = '<svg width="34" height="34" viewBox="0 0 24 24" fill="none" stroke-width="2.2" stroke-linecap="round" aria-hidden="true" class="wifiBars"><path d="M2 8.5a15 15 0 0 1 20 0" class="a3"></path><path d="M5.5 12.5a10 10 0 0 1 13 0" class="a2"></path><path d="M9 16.3a5 5 0 0 1 6 0" class="a1"></path><circle cx="12" cy="19.5" r="1.4" fill="#E6ECF3" stroke="none"></circle></svg>';

  $('wfAdd').onclick = function () { if (Host && Host.wifiSettings) Host.wifiSettings(); };
  $('wifiDoctor').onclick = function () { if (Host) Host.openDoctor('wifi'); };
  $('wifiDebug').onclick = function () { if (Host) Host.openDoctor('debug'); };
  $('wfAuto').onclick = function () { send('auto'); };
  $('wfKick').onclick = function () { send('kick'); };
  $('wfOff3').onclick = function () { send(D && D.btOff != null ? 'bton' : 'btoff 3'); };
  $('wfOff5').onclick = function () { send('btoff 5'); };
  $('wfReset').onclick = function () { send('reset'); };
  $('wfNets').addEventListener('click', function (e) {
    var b = e.target.closest('[data-n]'); if (!b || !D) return;
    if (D.state !== 'busy') send('join ' + b.getAttribute('data-n'));
  });

  /** The rows are rebuilt only when the list changes; numbers change in place (a rebuild would eat a tap or the knob's focus). */
  function nets() {
    // The connected one is the headline above; these are the ones to change to.
    var l = (D.nets || []).filter(function (n) { return !n.on; }).sort(function (a, b) { return (bars(b.rssi) - bars(a.rssi)) || (a.ssid < b.ssid ? -1 : 1); });
    var key = JSON.stringify(l.map(function (n) { return n.ssid; })) + D.connected + D.on;
    if (key !== rows) {
      rows = key;
      $('wfNets').innerHTML = l.map(function (n) {
        return '<div class="row"><button class="main wfnet" data-n="' + esc(n.ssid) + '">' + ICON +
          '<span class="wftx"><span class="t ell">' + esc(n.ssid) + '</span><span class="i ell"></span></span>' +
          '<span class="wfgo">Connect</span></button></div>';
      }).join('') || '<span class="cknote">' + (!D.on ? 'Reset Wi-Fi switches it on again.' : D.connected ? 'No other saved network in range. + adds one.' : 'None of your saved networks is in range. + adds one.') + '</span>';
      fixGaps($('wfNets'));
    }
    Array.prototype.forEach.call($('wfNets').querySelectorAll('.wfnet'), function (el, i) {
      var n = l[i]; setBars(el.querySelector('.wifiBars'), bars(n.rssi));
      var t = n.rssi + ' dBm · ' + (n.freq >= 4900 ? '5 GHz' : '2.4 GHz') + (n.agoS > 25 ? ' · seen ' + n.agoS + ' s ago' : '');
      var s = el.querySelector('.i'); if (s.textContent !== t) s.textContent = t;
    });
  }

  function render() {
    var noDock = !D && Date.now() - answered > 5000;
    if (!D) {
      set('wifiWord', '–'); set('wifiDetail', '');
      set('wifiFixHead', noDock ? 'Not reachable' : 'Asking…');
      set('wifiFixText', noDock ? "Car home's background part does the measuring and fixing, and it isn't answering. It is started again by itself." : '');
      return;
    }
    set('wifiWord', D.connected ? (D.ssid || 'Connected') : D.on ? 'Not connected' : 'Wi-Fi is off');
    set('wifiDetail', D.connected ? (LINK[D.link] || '') + ' link · ' + (D.freq >= 4900 ? '5 GHz' : '2.4 GHz') + ' · ' + D.mbps + ' Mbps' + (D.pinned === D.ssid ? ' · your choice' : '') + (D.upS != null ? ' · for ' + secs(D.upS) : '')
      : (D.downS != null ? 'for ' + secs(D.downS) : ''));
    set('wfSig', D.connected ? D.rssi + ' dBm' : '–');
    set('wfPing', D.connected && D.pingMs != null ? D.pingMs + ' ms' : '–');
    set('wfLoss', D.connected && D.measured ? D.lossPct + ' %' : '–');
    var u = D.used || {}; set('wfDay', gb(u.today)); set('wfMonth', gb(u.month));

    var busy = D.state === 'busy', waits = D.state === 'waiting', bad = D.internet === false;
    var head = D.text || (D.connected ? (bad ? 'Connected, no internet' : D.internet ? 'Everything works' : 'Checking the internet…') : '');
    if (D.next && D.inS != null) head += ' · ' + D.next + (D.inS > 0 ? ' in ' + D.inS + ' s' : ' now');
    set('wifiFixHead', head);
    $('wifiFixHead').style.color = busy ? '#9CC8FF' : waits || bad ? '#F2C46B' : '#3DDC97';
    var note = D.note && D.noteAgoS != null && D.noteAgoS < 90 && !busy ? D.note : '';
    var check = D.connected ? D.verdict + (D.checkedAgoS != null ? ' · checked ' + secs(D.checkedAgoS) + ' ago' : '') : '';
    set('wifiFixText', [note, check === note ? '' : check, !D.root ? 'No root yet: joining and resetting don\'t work.' : ''].filter(Boolean).join('\n'));
    set('wfKick', waits && /kick/.test(D.next) ? 'Kick Bluetooth now' : 'Kick Bluetooth');
    ['wfAuto', 'wfKick', 'wfReset'].forEach(function (id) { $(id).disabled = busy; });
    var off = D.btOff != null; $('wfBt').hidden = !D.btCan; $('wfOff5').hidden = off; if (off) $('wfKick').disabled = true;
    set('wfOff3', off ? 'Bluetooth on now \u00b7 ' + Math.floor(D.btOff / 60) + ':' + ('0' + D.btOff % 60).slice(-2) : 'Bluetooth off 3 min');
    nets();
  }

  return {
    open: function () { asked = 0; if (!answered) answered = Date.now(); poll(); render(); if (Host) Host.dockDo('fixWifi'); },
    poll: function () { poll(); if (Date.now() - answered > 5000) { D = null; render(); } },
    onData: function (d) { if (!d) return; D = d; answered = Date.now(); if (S.page === 5) render(); }
  };
})();
