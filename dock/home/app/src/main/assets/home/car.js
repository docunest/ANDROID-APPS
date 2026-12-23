/* "Car modes": test page for the unit's sources, sound settings, buttons and readings (CarTest.kt). Opened from Sound. */
'use strict';
var CarUI = (function () {
  var tab = 'Sources', stay = false, D = { values: {}, events: [], back: -1 }, timer = null, was = '';
  // [command, argument, label, shows the BMW's picture]
  var SRC = [[604, '1', 'Music (normal)'], [604, '0', 'Car', 1], [604, '6', 'AUX', 1], [604, '3', 'Phone'], [604, '4', 'Bluetooth music'], [604, '10', 'Radio'], [604, '14', 'Car FM'],
    [604, '2', 'Video'], [604, '7', 'Phone link'], [604, '13', 'All apps'], [604, '5', 'DVR', 1], [604, '8', 'DVD', 1], [604, '12', 'DVD YUV', 1], [604, '9', 'TV', 1], [604, '11', 'Front camera', 1]];
  var BTN = [['Screens', [[602, '', 'Android'], [601, '', 'BMW', 1], [605, '', 'Open AUX', 1], [606, '', 'Open TV', 1], [609, '', 'DVR', 1], [610, '', 'Front camera', 1], [113, '', 'Screen off', 1], [112, '', 'Screen on']]],
    ['Sound', [[100, '', 'Mute'], [102, '', 'Volume \u2212'], [101, '', 'Volume +'], [107, '', 'Next source'], [607, '', 'Bluetooth']]],
    ['Playing', [[103, '', 'Previous'], [104, '', 'Next'], [105, '', 'Play'], [106, '', 'Pause'], [121, '', 'Play / pause'], [110, '', 'Open FM'], [119, '', 'FM previous'], [120, '', 'FM next']]],
    ['Other', [[108, '', 'Navigation'], [109, '', 'Voice'], [111, '', 'Unit settings'], [114, '', 'Home'], [115, '', 'Back'], [116, '', 'Answer call'], [117, '', 'Hang up']]]];
  var AIR = [['On / off', '32,0'], ['A/C', '16,0'], ['Auto', '0,128'], ['Fan +', '0,1'], ['Fan \u2212', '0,2'], ['Direction', '0,4'], ['Recirculate', '8,0'], ['Front demist', '4,0'], ['Rear demist', '2,0'], ['Dual', '1,0'],
    ['Left +', '0,8'], ['Left \u2212', '0,16'], ['Right +', '0,32'], ['Right \u2212', '0,64']];
  var SET = [['CarAuxIndex1', 'AUX place in the BMW menu', 12], ['CarAuxIndex2', 'AUX place, second', 12], ['CarAux_Operate', 'Switch to AUX: 0 by itself, 1 by hand', 1], ['CarAux_auto_method', 'How: 1 Alpine, 2 Harman, 3 other', 3],
    ['AUX_Type', 'AUX function: 0 off, 1 on', 1], ['AMP_Type', 'Amplifier type', 3], ['Android_media_vol', 'Unit level: media', 40], ['Android_phone_vol', 'Unit level: phone', 40], ['Car_navi_vol', 'Car level: navigation', 40],
    ['Car_phone_vol', 'Car level: phone', 40], ['EQ_mode', 'Unit equalizer', 5], ['Bass_value', 'Unit bass', 20], ['Middle_value', 'Unit middle', 20], ['Treble_value', 'Unit treble', 20], ['ReversingMuteSelect', 'Sound while reversing', 2]];

  function chips(l) { return '<div class="wfbtns">' + l.map(function (x) { return '<button class="chip" data-c="' + x[0] + '" data-a="' + x[1] + '" data-l="' + esc(x[2]) + '">' + esc(x[2]) + (x[3] ? ' <span style="color:#F2C46B">\u25a3</span>' : '') + '</button>'; }).join('') + '</div>'; }
  function small(t) { return '<span style="font-size:18px;color:#8D9AAB">' + t + '</span>'; }
  function html() {
    var v = D.values || {}, h = '<div class="vg12"><div class="hg8">' + ['Sources', 'Settings', 'Buttons', 'Climate', 'Live'].map(function (t) { return '<button class="sect' + (t === tab ? ' on' : '') + '" data-tab="' + t + '">' + t + '</button>'; }).join('') + '</div>';
    if (D.back >= 0) h += '<div class="hg8" style="display:flex;align-items:center"><span style="flex:1;font-size:20px">Back to Android in ' + D.back + ' s</span><button class="chip go" data-home="1">Back now</button></div>';
    else if (D.did) h += '<div class="hg8" style="display:flex;align-items:center"><span class="ell" style="flex:1;min-width:0;font-size:20px">' + esc(D.did) + '?</span><button class="chip" data-v="1">Worked</button><button class="chip" data-v="0">Nothing</button></div>';
    if (tab === 'Sources') h += small('Now: ' + (v.lastMode === undefined ? '?' : name(v.lastMode)) + '. \u25a3 shows the BMW, and comes back after 15 s.') + chips(SRC) +
      '<button class="chip" data-stay="1">' + (stay ? 'Others stay until you change them' : 'All come back after 15 s') + '</button>';
    if (tab === 'Buttons') BTN.forEach(function (g) { h += small(g[0]) + chips(g[1]); });
    if (tab === 'Climate') h += small('One press each. The car may not obey these.') + chips(AIR.map(function (x) { return [612, x[1], x[0]]; }));
    if (tab === 'Settings') {
      h += SET.map(function (s) { var x = v['set.' + s[0]];
        return '<div class="hg12 eqrow"><span class="eqlab" style="min-width:0">' + s[1] + '</span><button class="round64" data-s="' + s[0] + '" data-d="-1" data-m="' + s[2] + '" aria-label="' + s[1] + ' down">\u2212</button><span class="eqval" style="width:56px">' + (x === undefined ? '?' : x) + '</span><button class="round64" data-s="' + s[0] + '" data-d="1" data-m="' + s[2] + '" aria-label="' + s[1] + ' up">+</button></div>'; }).join('') +
        (D.changed ? '<button class="chip go" data-put="1">Put all back as before</button>' : '');
    }
    if (tab === 'Live') {
      h += small('Events') + '<div class="vg8">' + ((D.events || []).slice(0, 12).map(function (e) { return '<span class="ell" style="font-size:18px">' + esc(e) + '</span>'; }).join('') || small('None yet: open a door, use the indicators, reverse')) + '</div>' + small('Readings') +
        '<div style="display:flex;flex-wrap:wrap">' + Object.keys(v).filter(function (k) { return k.indexOf('set.') !== 0; }).map(function (k) { return '<span class="ell" style="width:50%;font-size:18px;line-height:30px"><span style="color:#8D9AAB">' + esc(k) + '</span> ' + esc(v[k]) + '</span>'; }).join('') + '</div>';
    }
    if (D.ok === false) h += small('The unit doesn\u2019t answer. Is Dock up to date?');
    return h + '</div>';
  }
  function name(n) { var s = SRC.filter(function (x) { return x[1] === String(n); })[0]; return s ? s[2] : n; }
  function draw() { if (S.panel !== 'CarModes') return; var h = html(); if (h === was) return; was = h; var b = $('panelBody'), y = b.scrollTop; b.innerHTML = h; fixGaps(b); b.scrollTop = y; }
  function poll() { clearTimeout(timer); if (S.panel !== 'CarModes') return; if (Host) Host.carRead(); timer = setTimeout(poll, 2000); }
  function soon() { clearTimeout(timer); timer = setTimeout(poll, 400); }

  PANELS.CarModes = {
    title: 'Car modes (test)',
    render: function () { was = ''; draw(); poll(); },
    onClick: function (e) {
      var b = e.target.closest('button'); if (!b) return; var g = function (n) { return b.getAttribute('data-' + n); };
      if (g('tab')) { tab = g('tab'); $('panelBody').scrollTop = 0; }
      else if (g('stay')) stay = !stay;
      else if (!Host) return;
      else if (g('home')) Host.carHome();
      else if (g('put')) Host.carPutBack();
      else if (g('v')) { Host.carVerdict(g('v') === '1'); D.did = ''; }
      else if (g('c')) Host.carPress(+g('c'), g('a'), g('l'), stay);
      else if (g('s')) { var k = 'set.' + g('s'), x = +D.values[k]; if (isNaN(x)) return; var n = Math.max(0, Math.min(Math.max(+g('m'), x), x + +g('d'))); if (n === x) return; D.values[k] = String(n); Host.carSet(g('s'), n); }
      draw(); soon();
    }
  };
  return { on: function (d) { D = d; draw(); } };
})();
$('carModes').onclick = function () { openPanel('CarModes'); };
