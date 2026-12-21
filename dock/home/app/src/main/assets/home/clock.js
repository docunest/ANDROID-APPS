/* Timer and alarm on the clock page (owner, 2026-12-22). Set with taps only; the app rings, also over Waze.
   Gone after the unit restarts. */
'use strict';
var ClockUI = (function () {
  var edit = null, tm = 10, ah = 7, am = 0, listed = '';
  var PRESETS = [1, 3, 5, 10, 15, 20, 30, 45, 60];
  function mins(m) { return m < 60 ? m + ' min' : Math.floor(m / 60) + ' h' + (m % 60 ? ' ' + m % 60 + ' min' : ''); }
  function left(s) { var h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60); return h ? h + ':' + two(m) + ':' + two(s % 60) : m + ':' + two(s % 60); }
  function until() { var n = new Date(), t = new Date(n); t.setHours(ah, am, 0, 0); if (t <= n) t.setDate(t.getDate() + 1); return Math.max(1, Math.round((t - n) / 60000)); }
  function step(id, label, text) { return '<button class="round64 ckstep" data-k="' + id + '" aria-label="' + label + '">' + text + '</button>'; }

  function draw() {
    $('sunBody').style.display = edit ? 'none' : 'flex'; $('clkEdit').style.display = edit ? 'flex' : 'none';
    $('clkTimer').classList.toggle('sel', edit === 'timer'); $('clkAlarm').classList.toggle('sel', edit === 'alarm');
    if (!edit) { drawSun(); return; }
    var h = edit === 'timer'
      ? '<div class="ckbig">' + step('t-5', '5 minutes less', '−5') + step('t-1', 'One minute less', '−1') + '<b>' + mins(tm) + '</b>' + step('t+1', 'One minute more', '+1') + step('t+5', '5 minutes more', '+5') + '</div>' +
        '<div class="ckset">' + PRESETS.map(function (m) { return '<button class="chip' + (m === tm ? ' sel' : '') + '" data-k="p' + m + '">' + mins(m) + '</button>'; }).join('') + '</div>'
      : '<div class="ckbig">' + step('h-', 'One hour earlier', '−') + '<b>' + two(ah) + '</b>' + step('h+', 'One hour later', '+') + '<b>:</b>' + step('m-5', '5 minutes earlier', '−5') + '<b>' + two(am) + '</b>' + step('m+5', '5 minutes later', '+5') + '</div>' +
        '<div class="ckset">' + step('m-1', 'One minute earlier', '−1') + '<span class="fixtext">rings in ' + mins(until()) + '</span>' + step('m+1', 'One minute later', '+1') + '</div>';
    $('clkEdit').innerHTML = h + '<div class="hg10" style="justify-content:center"><button class="chip" data-k="no">Cancel</button><button class="chip ckgo" data-k="go">' + (edit === 'timer' ? 'Start timer' : 'Set alarm') + '</button></div>' +
      '<span class="cknote">Forgotten when the car is switched off.</span>';
    fixGaps($('clkEdit'));
  }
  function toggleEdit(k) {
    edit = edit === k ? null : k;
    if (edit === 'alarm') { var n = new Date(Date.now() + 3600000); ah = n.getHours(); am = Math.floor(n.getMinutes() / 5) * 5; }
    draw();
  }
  $('clkTimer').onclick = function () { toggleEdit('timer'); };
  $('clkAlarm').onclick = function () { toggleEdit('alarm'); };
  $('clkEdit').addEventListener('click', function (e) {
    var b = e.target.closest('[data-k]'); if (!b) return; var k = b.getAttribute('data-k');
    if (k === 'no') edit = null;
    else if (k === 'go') { if (Host && Host.clock) Host.clock(edit === 'timer' ? 'timer ' + tm : 'alarm ' + ah + ' ' + am); edit = null; }
    else if (k.charAt(0) === 'p') tm = +k.slice(1);
    else if (k.charAt(0) === 't') tm = Math.max(1, Math.min(600, tm + +k.slice(1)));
    else if (k.charAt(0) === 'h') ah = (ah + (k === 'h+' ? 1 : 23)) % 24;
    else { var t = (ah * 60 + am + +k.slice(1) + 1440) % 1440; ah = Math.floor(t / 60); am = t % 60; }
    draw();
    var again = $('clkEdit').querySelector('[data-k="' + k + '"]'); if (again && document.body.classList.contains('keys')) again.focus(); // the knob stays on the button
  });
  $('clkList').addEventListener('click', function (e) { var b = e.target.closest('[data-c]'); if (b && Host) Host.clock('cancel ' + b.getAttribute('data-c')); });

  return {
    open: function () { edit = null; draw(); },
    /** Once a second. The list is rebuilt only when it changes, the countdown runs in place. */
    onHost: function () {
      var a = H.alarms || [], key = a.map(function (x) { return x.id + (x.ringing ? 'r' : ''); }).join();
      if (key !== listed) {
        listed = key;
        $('clkList').style.display = a.length ? 'flex' : 'none';
        $('clkList').innerHTML = a.map(function (x) {
          return '<button class="chip ckrun' + (x.ringing ? ' ring' : '') + '" data-c="' + x.id + '" aria-label="' + (x.ringing ? 'Stop' : 'Cancel') + ' ' + (x.timer ? 'timer' : 'alarm') + '"><span></span><i>' + (x.ringing ? 'Stop' : '✕') + '</i></button>';
        }).join('');
        fixGaps($('clkList'));
      }
      Array.prototype.forEach.call($('clkList').querySelectorAll('.ckrun span'), function (el, i) {
        var x = a[i], t = (x.timer ? 'Timer ' : 'Alarm ') + (x.ringing ? x.label + ' rings' : x.timer ? left(x.left) : x.label); if (el.textContent !== t) el.textContent = t;
      });
      // The next one is also told on the clock itself.
      $('sunBtn').classList.toggle('armed', a.length > 0);
      if (S.page === 3 && !edit) drawSun();
    }
  };
})();
