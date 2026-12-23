/* Sound page: equalizer presets for music and movies, bass, treble and the radio's level. Data: H.sound, H.radio. */
'use strict';
var SoundUI = (function () {
  var D = {}, R = {}, kind = null, was = '';
  function db(v) { return (v > 0 ? '+' : '') + (v || 0) + ' dB'; }
  function step(label, val, what) {
    return '<div class="hg12 eqrow"><span class="eqlab">' + label + '</span><button class="round64" data-step="' + what + '" data-d="-2" aria-label="' + label + ' down">\u2212</button>' +
      '<span class="eqval">' + val + '</span><button class="round64" data-step="' + what + '" data-d="2" aria-label="' + label + ' up">+</button></div>';
  }
  function draw() {
    var box = $('eqBox'); if (!box || !D.MUSIC) return;
    var k = kind || D.kind || 'MUSIC', s = D[k];
    var html = '<div class="hg8">' + [['MUSIC', 'Music'], ['MOVIE', 'Movies']].map(function (x) {
      return '<button class="sect' + (x[0] === k ? ' on' : '') + '" data-kind="' + x[0] + '">' + x[1] + (x[0] === D.kind ? ' \u00b7 now' : '') + '</button>'; }).join('') + '</div>' +
      '<div class="wfbtns">' + s.presets.map(function (p) { return '<button class="chip' + (p.id === s.preset ? ' sel' : '') + '" data-preset="' + p.id + '">' + esc(p.label) + '</button>'; }).join('') + '</div>' +
      step('Bass', db(s.bass), 'bass') + step('Treble', db(s.treble), 'treble') +
      (k === 'MUSIC' ? step('Radio level', R.levelDb ? db(R.levelDb) : 'Full', 'level') : '') +
      '<span style="font-size:18px;color:#8D9AAB">' + (D.error ? 'Equalizer: ' + esc(D.error) + '. ' : '') + 'Switches by itself: radio = Music, videos = Movies. The radio goes quieter while Waze speaks.</span>';
    if (html === was) return;
    was = html; box.innerHTML = html; fixGaps(box);
  }
  $('eqBox').addEventListener('click', function (e) {
    var b = e.target.closest('button'); if (!b || !D.MUSIC) return;
    var k = kind || D.kind, s = D[k], g = function (n) { return b.getAttribute('data-' + n); };
    if (g('kind')) kind = g('kind');
    else if (g('preset')) { s.preset = g('preset'); s.bass = s.treble = 0; if (Host) Host.sound(k, 'preset', s.preset); }
    else if (g('step') === 'level') { R.levelDb = Math.max(-20, Math.min(0, (R.levelDb || 0) + +g('d'))); if (Host) Host.radio('level', String(R.levelDb)); }
    else if (g('step')) { var w = g('step'); s[w] = Math.max(-6, Math.min(6, (s[w] || 0) + +g('d'))); if (Host) Host.sound(k, w, String(s[w])); }
    draw();
  });
  return {
    /** Opened: shows the kind that plays. */
    open: function () { kind = null; draw(); },
    onHost: function (h) { D = h.sound || {}; R = h.radio || {}; if (S.page === 7) draw(); }
  };
})();
