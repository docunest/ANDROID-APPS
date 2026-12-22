const $ = (s) => document.querySelector(s);
const main = $('#main');
const video = $('video');
/** All panel text goes in as text nodes, never as HTML. */
function h(tag, props = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) k in e ? (e[k] = v) : e.setAttribute(k, v);
  e.append(...kids.flat(Infinity).filter((k) => k != null && k !== false));
  return e;
}
async function api(path, body) {
  const r = await fetch(path, body ? { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) } : {});
  const j = await r.json().catch(() => ({ error: `HTTP ${r.status}` }));
  // The login lives in the tool's memory, so a restart or a sign-out in another tab ends it.
  // (A wrong password is also a 401, but that answers the sign-in form itself.)
  if (r.status === 401 && path !== '/api/login' && state?.signedIn) {
    state = { signedIn: false };
    turn++;
    stop();
    top();
    login('You are signed out: the tool was restarted or signed out in another tab. Please sign in again.');
  }
  if (!r.ok) throw new Error(j.error);
  return j;
}
const qs = (o) => new URLSearchParams(Object.fromEntries(Object.entries(o).filter(([, v]) => v !== '' && v != null)));
const size = (n) => (n == null ? '' : n >= 1e9 ? `${(n / 1e9).toFixed(2)} GB` : `${Math.round(n / 1e6)} MB`);
const rate = (n) => (n ? `${(n / 1e6).toFixed(1)} Mbit/s` : '');
const time = (s) => (s ? `${Math.floor(s / 3600)}:${String(Math.floor((s % 3600) / 60)).padStart(2, '0')}:${String(Math.floor(s % 60)).padStart(2, '0')}` : '');
const date = (v) => (Number(v) > 0 ? new Date(v * 1000).toLocaleDateString() : v && v !== '0' ? String(v) : '');
const lines = (list) => list.filter(Boolean).map((x) => h('div', {}, x));
const tagList = (v) => [...v.labels, ...v.tags].map((t) => h('span', { className: 'tag' }, t));

const KINDS = { movie: 'Movies', series: 'Series', live: 'Live' };
const view = { tab: 'data', q: '', cat: '', multi: false, sort: '', page: 0 };
let state;
let probes = {};
let turn = 0; // answers for a screen the user already left are dropped

function top() {
  const tab = (id, label) => h('button', { className: view.tab === id ? 'on' : '', onclick: () => go(id) }, label);
  $('#top').replaceChildren(h('b', {}, 'Xtream test'));
  if (!state.signedIn) return;
  $('#top').append(
    tab('data', 'What I get'),
    ...Object.entries(KINDS).map(([k, l]) => tab(k, l)),
    h('span', { className: 'end' }, state.server),
    h('button', { onclick: async () => (stop(), await api('/api/logout', {}), start()) }, 'Sign out'),
  );
}
function go(tab) {
  Object.assign(view, { tab, q: '', cat: '', page: 0 });
  top();
  tab === 'data' ? data() : browse();
}
const fail = (e) => h('p', { className: 'bad', role: 'alert' }, e.message);

async function start() {
  state = await api('/api/state');
  probes = state.signedIn ? await api('/api/probes') : {};
  top();
  state.signedIn ? go(view.tab) : login();
}

function login(why) {
  const err = h('div', {}, why ? h('p', { className: 'warn', role: 'alert' }, why) : '');
  const field = (label, props) => h('label', {}, label, h('input', props));
  const btn = h('button', { className: 'main' }, 'Sign in');
  main.replaceChildren(
    h('h1', {}, 'Sign in to your Xtream server'),
    h('p', { className: 'dim' }, 'The login stays in this tool’s memory on this Mac until you stop it. Nothing is saved.'),
    h('form', {
      className: 'login',
      onsubmit: async (e) => {
        e.preventDefault();
        btn.disabled = true;
        err.replaceChildren();
        try {
          await api('/api/login', Object.fromEntries(new FormData(e.target)));
          await start();
        } catch (x) {
          err.replaceChildren(fail(x));
          btn.disabled = false;
        }
      },
    },
    field('Server (or a full get.php link)', { name: 'server', placeholder: 'http://example.com:8080', required: true, autocapitalize: 'off', spellcheck: false }),
    field('Username', { name: 'username', autocomplete: 'off', spellcheck: false }),
    field('Password', { name: 'password', type: 'password', autocomplete: 'off' }),
    field('Stremio add-on address (optional, to choose versions)', { name: 'addon', type: 'password', placeholder: 'https://…/manifest.json', autocomplete: 'off' }),
    btn, err),
  );
}

// ---------- what the server sends ----------
async function data() {
  const mine = ++turn;
  main.replaceChildren(h('p', { className: 'dim' }, 'Loading movies, series and channels. A big server can take a minute.'));
  let o;
  try {
    o = await api('/api/overview');
  } catch (e) {
    if (mine === turn) main.replaceChildren(fail(e));
    return;
  }
  if (mine !== turn) return;
  const u = o.account.user_info ?? {};
  const counts = (obj) => Object.entries(obj).sort((a, b) => b[1] - a[1]).slice(0, 30).map(([k, n]) => h('span', { className: 'tag' }, `${k} ${n.toLocaleString()}`));
  main.replaceChildren(
    h('div', { className: 'bar' }, h('h1', { style: 'flex:1' }, 'What the server sends'), h('button', { onclick: report }, 'Save report (no login in it)')),
    h('p', {}, `Account ${u.status ?? '?'}, expires ${date(u.exp_date) || 'never'}, ${u.max_connections ?? '?'} stream(s) at once (${u.active_cons ?? '?'} in use). Live formats: ${(u.allowed_output_formats ?? []).join(', ') || 'not stated'}.`),
    Number(u.max_connections) === 1 ? h('p', { className: 'warn' }, 'One stream at a time: checking a file fails while something else is playing on this account, on any device.') : '',
    h('div', { className: 'scroll' }, h('table', {},
      h('tr', {}, ['', 'Entries', 'Different titles', 'Names listed 2+ times', 'Most entries for one name', 'Matched by TMDB id', 'Categories', 'Download'].map((t) => h('th', {}, t))),
      Object.entries(o.lists).map(([k, l]) => l.error
        ? h('tr', {}, h('td', {}, KINDS[k]), h('td', { colSpan: 7, className: 'bad' }, l.error))
        : h('tr', {}, [KINDS[k], l.entries, l.titles, l.withVersions, l.mostVersions, l.matchedByTmdb, l.categories, `${l.megabytes} MB in ${l.seconds} s`].map((v) => h('td', {}, v.toLocaleString())))))),
    h('div', {}, Object.entries(o.lists).filter(([, l]) => !l.error && l.entries).map(([k, l]) => [
      h('h2', {}, KINDS[k]),
      Object.keys(l.tags).length > 0 && h('p', {}, h('span', { className: 'dim' }, 'Quality and edition in names: '), counts(l.tags)),
      Object.keys(l.labels).length > 0 && h('p', {}, h('span', { className: 'dim' }, 'Language and source labels in names: '), counts(l.labels)),
      Object.keys(l.containers).length > 0 && h('p', {}, h('span', { className: 'dim' }, 'File types: '), counts(l.containers)),
      h('details', {}, h('summary', {}, `Fields sent for each entry (${l.fields.length})`),
        h('div', { className: 'scroll' }, h('table', {}, h('tr', {}, ['Field', 'Filled in', 'Example'].map((t) => h('th', {}, t))),
          l.fields.map((f) => h('tr', {}, h('td', {}, f.field), h('td', {}, `${f.percent}%`), h('td', { className: 'name' }, f.example ?? '')))))),
    ])),
    h('h2', {}, 'Account answer'),
    h('pre', {}, JSON.stringify(o.account, null, 2)),
  );
}
async function report() {
  const url = URL.createObjectURL(new Blob([JSON.stringify(await api('/api/report'), null, 2)], { type: 'application/json' }));
  h('a', { href: url, download: 'xtream-report.json' }).click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

// ---------- lists ----------
async function browse() {
  const kind = view.tab;
  const mine = ++turn;
  const list = h('div', {}, h('p', { className: 'dim' }, 'Loading…'));
  const total = h('span', { className: 'dim' });
  const reload = () => ((view.page = 0), load());
  let wait;
  const cat = h('select', { 'aria-label': 'Category', onchange: (e) => ((view.cat = e.target.value), reload()) }, h('option', { value: '' }, 'All categories'));
  main.replaceChildren(
    h('div', { className: 'bar' },
      h('input', { type: 'search', placeholder: `Search ${KINDS[kind].toLowerCase()}`, value: view.q, oninput: (e) => { view.q = e.target.value; clearTimeout(wait); wait = setTimeout(reload, 250); } }),
      cat,
      h('label', {}, h('input', { type: 'checkbox', checked: view.multi, onchange: (e) => ((view.multi = e.target.checked), reload()) }), ' Only names listed 2+ times'),
      h('select', { 'aria-label': 'Order', value: view.sort, onchange: (e) => ((view.sort = e.target.value), reload()) },
        h('option', { value: 'versions', selected: view.sort === 'versions' }, 'Most entries first'), h('option', { value: '', selected: !view.sort }, 'Server order')),
      total),
    list);
  let loads = 0;
  async function load() {
    const n = ++loads;
    let r;
    try {
      r = await api(`/api/groups?${qs({ kind, q: view.q, cat: view.cat, multi: view.multi ? 1 : '', sort: view.sort, page: view.page })}`);
    } catch (e) {
      if (mine === turn && n === loads) list.replaceChildren(fail(e));
      return;
    }
    if (mine !== turn || n !== loads) return;
    total.textContent = `${r.total.toLocaleString()} titles`;
    const rows = r.groups.map((g) => h('button', { className: 'row', onclick: () => title(kind, g) },
      h('span', { className: 't' }, h('strong', {}, g.title), g.year ? ` (${g.year})` : '', h('br'), [...new Set(g.versions.flatMap((v) => [...v.labels, ...v.tags]))].slice(0, 12).map((t) => h('span', { className: 'tag' }, t))),
      h('span', { className: 'n dim' }, g.versions.length === 1 ? '' : `${g.versions.length} entries`)));
    if (!view.page) list.replaceChildren();
    else list.lastChild?.remove();
    if (!r.total) list.append(h('p', { className: 'dim' }, view.multi ? 'Nothing found. Untick “Only names listed 2+ times” to see everything.' : 'Nothing found.'));
    list.append(...rows);
    if (r.more) list.append(h('button', { style: 'margin-top:12px', onclick: () => (view.page++, load()) }, 'Show more'));
  }
  load();
  api(`/api/categories?kind=${kind}`).then((cs) => {
    cat.append(...cs.map((c) => h('option', { value: c.id, selected: c.id === view.cat }, c.name)));
  }).catch(() => {});
}

// ---------- one title and its versions ----------
function back(kind) {
  return h('button', { onclick: () => ((view.tab = kind), (view.page = 0), top(), browse()) }, `← ${KINDS[kind]}`);
}
async function title(kind, g) {
  const mine = ++turn;
  window.scrollTo(0, 0);
  const raw = h('div');
  const body = h('div');
  main.replaceChildren(
    h('div', { className: 'bar' }, back(kind)),
    h('h1', {}, g.title, g.year ? ` (${g.year})` : ''),
    h('p', { className: 'dim' }, g.versions.length === 1 ? 'One entry on the server.' : `${g.versions.length} entries on the server, matched by ${g.matchedBy === 'tmdb' ? 'TMDB id' : kind === 'live' ? 'name' : 'name and year'}.`,
      g.versions.some((v) => v.yearGuessed) && ' Some have no year in the name, so they could be a different title.'),
    body, raw);
  const showRaw = (v) => async () => {
    raw.replaceChildren(h('p', { className: 'dim' }, 'Loading…'));
    try {
      const i = await api(`/api/info?${qs({ kind, id: v.id })}`);
      raw.replaceChildren(h('h2', {}, `Everything sent for “${v.name}”`), h('h2', {}, 'In the list'), h('pre', {}, JSON.stringify(i.item, null, 2)), h('h2', {}, kind === 'live' ? 'Programme guide' : 'Details'), h('pre', {}, JSON.stringify(i.info, null, 2)));
      raw.scrollIntoView();
    } catch (e) {
      raw.replaceChildren(fail(e));
    }
  };
  if (kind === 'series') return seriesBody(g, body, showRaw, () => mine === turn);
  const vs = g.versions.map((v) => ({ ...v, kind, says: null }));
  body.append(table(vs, showRaw));
  if (kind === 'movie') {
    const own = h('div');
    const films = new Set();
    body.before(own);
    for (const v of vs) {
      if (mine !== turn) return;
      try {
        const d = (await api(`/api/info?${qs({ kind, id: v.id })}`)).info;
        if (mine !== turn) return;
        v.says(panelSays(d?.info));
        if (d?.info?.tmdb_id) films.add(String(d.info.tmdb_id));
        if (films.size > 1 && !own.querySelector('.warn')) own.prepend(h('p', { className: 'warn' }, 'These entries share a name but are different films (different TMDB ids).'));
        own.append(ownVersions(d?.movie_data?.versions ?? d?.info?.versions, v, d?.info?.o_name && `${v.name}, original title “${d.info.o_name}”`, { type: 'movie', id: v.id }));
      } catch (e) {
        v.says(h('span', { className: 'bad' }, e.message));
      }
    }
  }
}

// Some panels (seen on filmai.in) put a "versions" list in the detail answer. It is not standard Xtream.
const LANG = { lt: 'Lithuanian', en: 'English', ru: 'Russian', pl: 'Polish', lv: 'Latvian', ee: 'Estonian' };
// The panel does not explain its codes, so the page shows them next to our reading of them.
const VOICE = { org: 'original (org)', pro: 'professional voice-over (pro)', meg: 'amateur voice-over (meg)' };
function langText(code) {
  const c = String(code ?? '');
  const base = c.replace(/sub$/, '');
  return c.endsWith('sub') && base ? `${LANG[base] ?? base} subtitles` : (LANG[c] ?? (c || '?'));
}
/**
 * The panel's own versions. With the add-on each can be played; `title` is its { type, id } there.
 * Nothing is opened until a button is pressed: a first play or check can cost points or use up a daily limit.
 */
function ownVersions(list, media, label, title) {
  if (!Array.isArray(list) || !list.length) return h('div');
  const cells = list.map(() => ({ found: h('td'), act: h('td', { className: 'act' }) }));
  const status = h('p', { className: 'dim' }, state.addon ? 'Getting the links…' : 'To play a chosen version, sign in again with your Stremio add-on address.');
  // Checking the entry itself reveals which version the normal link gives: sizes match to the byte.
  const mark = () => {
    const bytes = probes[`${media.kind}:${media.id}`]?.file?.size;
    list.forEach((x, i) => {
      const file = probes[`version:${x.file_id}`];
      const f = file?.file;
      cells[i].found.replaceChildren(...lines([
        bytes && Number(x.size_bytes) === bytes && h('strong', {}, 'Xtream plays this one'),
        file?.error && h('span', { className: 'bad' }, file.error),
        f?.video && `${f.video.width}×${f.video.height} ${f.video.codec}`,
        f && (f.audio.map((a) => `${a.language ?? 'no language set'}, ${a.codec}`).join('; ') || 'no sound'),
        f?.size && Number(x.size_bytes) > 0 && f.size !== Number(x.size_bytes) && h('span', { className: 'warn' }, 'Not the size the server promised'),
      ]));
    });
  };
  media.onChecked = mark;
  mark();
  if (state.addon) {
    api(`/api/versions?${qs(title)}`).then((links) => {
      const byId = new Map(links.map((l) => [l.id, l]));
      list.forEach((x, i) => {
        const link = byId.get(String(x.file_id));
        if (!link) return cells[i].act.replaceChildren(h('span', { className: 'dim' }, 'no link'));
        const m = { kind: 'version', id: link.id, ext: 'mp4', name: `${media.name}: ${langText(x.lang)}, ${String(x.quality ?? '').toUpperCase()}` };
        const check = h('button', { onclick: async () => {
          stop();
          check.disabled = true;
          try {
            probes[`version:${m.id}`] = await api('/api/probe', m);
          } catch (e) {
            probes[`version:${m.id}`] = { error: e.message };
          }
          check.disabled = false;
          mark();
        } }, 'Check');
        cells[i].act.replaceChildren(h('button', { className: 'main', onclick: () => play(m) }, 'Play'), h('button', { onclick: () => openVlc(m) }, 'VLC'), check,
          h('div', { className: 'dim' }, link.text.replace(/\s*\n\s*/g, ' · ')));
      });
      status.textContent = links.length ? '' : 'The add-on lists no links for this title.';
    }).catch((e) => status.replaceChildren(fail(e)));
  }
  return h('div', {}, h('h2', {}, `${list.length} version${list.length > 1 ? 's' : ''} listed by the server`), label && h('p', { className: 'dim' }, label),
    h('div', { className: 'scroll' }, h('table', {}, h('tr', {}, ['', 'Language', 'Voice', 'Quality', 'Size', 'Added', 'Real file'].map((t) => h('th', {}, t))),
      list.map((x, i) => h('tr', {}, cells[i].act, h('td', {}, langText(x.lang)), h('td', {}, VOICE[x.voice] ?? x.voice ?? ''), h('td', {}, String(x.quality ?? '').toUpperCase()), h('td', {}, size(Number(x.size_bytes) || null)), h('td', {}, date(x.added)), cells[i].found)))), status);
}
async function openVlc(m) {
  stop();
  try {
    await api('/api/vlc', m);
  } catch (e) {
    alert(e.message);
  }
}

/** What the panel itself claims about the file. Many leave this empty or copy it between versions. */
function panelSays(i) {
  const v = i?.video ?? {};
  const a = i?.audio ?? {};
  const out = lines([
    v.width && `${v.width}×${v.height} ${v.codec_name ?? ''}`,
    a.codec_name && `${a.codec_name} ${a.channels ? `${a.channels} ch` : ''} ${a.tags?.language ?? ''}`,
    Number(i?.bitrate) > 0 && `${(i.bitrate / 1000).toFixed(1)} Mbit/s`,
    Number(i?.duration_secs) > 0 && time(Number(i.duration_secs)),
  ]);
  return out.length ? out : h('span', { className: 'dim' }, 'nothing');
}

function table(vs, showRaw, { series } = {}) {
  const checks = [];
  const live = vs[0]?.kind === 'live';
  const all = h('button', { className: 'main', onclick: async () => {
    all.disabled = true;
    // One after another: accounts often allow a single connection.
    for (const [i, c] of checks.entries()) {
      if (!all.isConnected) return;
      all.textContent = `Checking ${i + 1} of ${checks.length}…`;
      await c();
    }
    all.disabled = false;
    all.textContent = 'Check all again';
  } }, vs.length === 1 ? 'Check the real file' : `Check all ${vs.length} real files`);
  const rows = vs.map((v) => {
    const media = { kind: v.kind, id: v.id, ext: v.ext, name: v.name, tags: v.tags };
    const cells = { picture: h('td'), sound: h('td'), file: h('td'), notes: h('td', { className: 'name' }) };
    const btn = h('button', { onclick: () => check() }, 'Check');
    const show = (p) => {
      Object.values(cells).forEach((c) => c.replaceChildren());
      if (!p) return cells.picture.append(h('span', { className: 'dim' }, 'not checked'));
      if (p.error) return cells.picture.append(h('span', { className: 'bad' }, p.error));
      const f = p.file;
      if (f.video) cells.picture.append(h('strong', {}, p.quality ?? ''), ...lines([`${f.video.width}×${f.video.height}${f.video.interlaced ? ' interlaced' : ''}`, `${f.video.codec}${f.video.bitDepth ? ` ${f.video.bitDepth}-bit` : ''}`, f.video.fps && `${Math.round(f.video.fps * 100) / 100} fps`, f.video.hdr && `HDR: ${f.video.hdr}`]));
      cells.sound.append(...lines([
        ...f.audio.map((a) => [a.language ?? 'no language set', a.codec, a.channels && `${a.channels} ch`, a.title].filter(Boolean).join(', ')),
        f.subtitles.length && `Subtitles: ${f.subtitles.map((s) => (s.language ?? s.title ?? '?') + (s.forced ? ' (forced)' : '')).join(', ')}`,
      ]));
      cells.file.append(...lines([size(f.size), rate(f.bitrate), time(f.duration), f.container]));
      const notes = [...p.notes];
      if (!live && !f.seekable) notes.push('Server does not support skipping in this file');
      if (f.audio.length && f.audio.every((a) => /AC-3|DTS|MLP|TrueHD/i.test(`${a.format} ${a.codec}`))) notes.push('Browsers may play this without sound; use VLC');
      if (p.hls) notes.push(!p.hls.works ? 'HLS (m3u8) does not work; use VLC' : p.hls.variants.length > 1 ? `HLS offers ${p.hls.variants.map((x) => x.resolution ?? rate(x.bandwidth)).join(', ')}` : 'HLS works, one quality');
      cells.notes.append(...notes.map((n) => h('div', { className: /^HLS (works|offers)|^Better/.test(n) ? 'dim' : 'warn' }, n)));
    };
    const check = async () => {
      stop();
      btn.disabled = true;
      cells.picture.replaceChildren(h('span', { className: 'dim' }, 'checking…'));
      let p;
      try {
        p = await api('/api/probe', media);
        probes[`${v.kind}:${v.id}`] = p;
      } catch (e) {
        p = { error: e.message };
      }
      show(p);
      v.onChecked?.();
      btn.disabled = false;
    };
    checks.push(check);
    show(probes[`${v.kind}:${v.id}`]);
    const says = h('td', {}, v.saysNow ?? h('span', { className: 'dim' }, '…'));
    v.says = (x) => says.replaceChildren(...[x].flat());
    return h('tr', {},
      h('td', { className: 'name' }, v.name, h('br'), tagList(v)),
      h('td', {}, lines(v.categories ?? []), h('div', { className: 'dim' }, [v.ext, date(v.added)].filter(Boolean).join(', '))),
      !live && says, cells.picture, cells.sound, cells.file, cells.notes,
      h('td', { className: 'act' },
        h('button', { onclick: () => play(media) }, 'Play'),
        h('button', { onclick: () => openVlc(media) }, 'VLC'),
        btn,
        showRaw && h('button', { onclick: showRaw(v) }, 'Raw')));
  });
  return h('div', {}, h('div', { className: 'bar' }, all, h('span', { className: 'dim' }, 'Reads a few MB of each file. On some servers the first play or check of a file costs points or counts toward a daily limit.')),
    h('div', { className: 'scroll' }, h('table', {},
      h('tr', {}, ['Name on the server', series ? 'Listed under' : 'Category', !live && 'Server says', 'Real picture', 'Real sound', 'File', 'Notes', ''].filter((t) => t !== false).map((t) => h('th', {}, t))), rows)));
}

// ---------- series: line up the same episode across the entries ----------
async function seriesBody(g, body, showRaw, alive) {
  const status = h('p', { className: 'dim' });
  body.append(h('div', { className: 'scroll' }, h('table', {},
    g.versions.map((v) => h('tr', {}, h('td', { className: 'name' }, v.name, h('br'), tagList(v)), h('td', {}, lines(v.categories)), h('td', { className: 'act' }, h('button', { onclick: showRaw(v) }, 'Raw')))))), status);
  const eps = new Map();
  for (const [i, v] of g.versions.entries()) {
    status.textContent = `Loading episodes, ${i + 1} of ${g.versions.length}…`;
    try {
      const { info } = await api(`/api/info?${qs({ kind: 'series', id: v.id })}`);
      if (!alive()) return;
      for (const [season, group] of Object.entries(info?.episodes ?? {})) {
        for (const e of [group].flat()) {
          if (!e?.id) continue;
          const s = Number(e.season ?? season);
          const n = Number(e.episode_num);
          const key = `${s}|${n}`;
          if (!eps.has(key)) eps.set(key, { s, n, versions: [] });
          eps.get(key).versions.push({ id: String(e.id), kind: 'episode', name: e.title || `Episode ${n}`, ext: e.container_extension, added: e.added, labels: v.labels, tags: v.tags, categories: [v.name], saysNow: panelSays(e.info), own: e.info?.versions, title: { type: 'series', id: `${v.id}-${s}-${n}` } });
        }
      }
    } catch (e) {
      if (!alive()) return;
      body.append(h('p', { className: 'bad' }, `${v.name}: ${e.message}`));
    }
  }
  const list = [...eps.values()].sort((a, b) => a.s - b.s || a.n - b.n);
  const count = (e) => e.versions.reduce((n, v) => n + (v.own?.length || 1), 0);
  status.textContent = list.length ? `${list.length} episodes. ${list.filter((e) => count(e) > 1).length} of them have 2+ versions.` : 'The server lists no episodes.';
  for (const s of [...new Set(list.map((e) => e.s))]) {
    body.append(h('h2', {}, `Season ${s}`), ...list.filter((e) => e.s === s).map((e) => {
      const d = h('details', {}, h('summary', { style: 'padding:6px 0' }, `Episode ${e.n}: ${e.versions[0].name} `, h('span', { className: 'dim' }, count(e) > 1 ? `${count(e)} versions` : '')));
      d.addEventListener('toggle', () => d.open && d.children.length === 1 && d.append(...e.versions.map((v) => ownVersions(v.own, v, e.versions.length > 1 ? v.categories[0] : null, v.title)), table(e.versions, null, { series: true })));
      return d;
    }));
  }
}

// ---------- player ----------
let hls;
function stop() {
  hls?.destroy();
  hls = null;
  video.pause();
  video.removeAttribute('src');
  video.load(); // closes the connection to the server
  $('#player').hidden = true;
}
$('#stop').onclick = stop;
function play(m) {
  stop();
  $('#player').hidden = false;
  const now = (text, cls = '') => $('#now').replaceChildren(h('strong', {}, m.name), ' ', h('span', { className: cls }, text));
  const cannot = 'This browser cannot play it. Try the VLC button.';
  now('Loading…', 'dim');
  const src = `/play/${m.kind}/${m.id}.${m.kind === 'live' ? 'm3u8' : m.ext || 'mp4'}`;
  video.onplaying = () => now(video.videoWidth ? `playing ${video.videoWidth}×${video.videoHeight}` : 'Sound only: this browser cannot show the picture. Try the VLC button.', video.videoWidth ? 'dim' : 'warn');
  video.onerror = async () => {
    if (!video.getAttribute('src') || hls) return;
    // Tell "the server refused" apart from "the browser cannot decode".
    const c = new AbortController();
    const r = await fetch(src, { headers: { range: 'bytes=0-1' }, signal: c.signal }).catch(() => null);
    const status = r?.status;
    c.abort();
    now(r && !r.ok ? `The server refused this video (HTTP ${status}).` : cannot, 'bad');
  };
  if (m.kind === 'live' && window.Hls?.isSupported()) {
    hls = new Hls();
    hls.on(Hls.Events.ERROR, (_, d) => d.fatal && now(d.response?.code >= 400 ? `The server refused this channel (HTTP ${d.response.code}).` : cannot, 'bad'));
    hls.loadSource(src);
    hls.attachMedia(video);
  } else video.src = src;
  video.play().catch(() => {});
}

start().catch((e) => main.replaceChildren(fail(e)));
