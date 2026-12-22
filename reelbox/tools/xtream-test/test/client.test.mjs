import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { compareClaim, groupVersions, parseName, resolutionClass } from '../versions.mjs';
import { hlsVariants } from '../probe.mjs';
import { createApp, parseAddon, parseLogin } from '../server.mjs';

const vod = (names) => names.map((n, i) => ({ stream_id: i + 1, ...(typeof n === 'string' ? { name: n } : n) }));

test('names split into title, year and tags', () => {
  const p = parseName('4K-EN - Dune: Part Two (2024) [HDR] HEVC');
  assert.equal(p.title, 'Dune: Part Two');
  assert.equal(p.year, 2024);
  assert.deepEqual(p.labels, ['EN']);
  assert.deepEqual(p.tags.sort(), ['4K', 'HDR', 'HEVC']);
  assert.equal(parseName('|LT| Dune ᴴᴰ').title, 'Dune');
  assert.equal(parseName('EN - Dune').title, 'Dune');
});

test('titles that look like labels stay whole', () => {
  for (const n of ['IT: Chapter Two', 'CSI: Miami', 'WALL-E', 'X-Men', '[REC] 2', '1917', 'Blade Runner 2049', '(500) Days of Summer', 'CAM', 'Unrated'])
    assert.equal(parseName(n).title, n);
});

test('versions of one film group together, remakes do not', () => {
  const g = groupVersions('movie', vod(['|LT| Dune (2021)', '|EN| Dune 2021 4K', 'Dune', 'Heat (1995)', 'Heat (1995) HEVC', 'Solaris (1972)', 'Solaris (2002)', 'Solaris']));
  const n = (t) => g.filter((x) => x.title === t).map((x) => x.versions.length).sort();
  assert.deepEqual(n('Dune'), [3]);
  assert.deepEqual(n('Heat'), [2]);
  assert.deepEqual(n('Solaris'), [1, 1, 1]);
  assert.ok(g.find((x) => x.title === 'Dune').versions[2].yearGuessed);
});

test('a TMDB id joins different names and splits equal ones', () => {
  const g = groupVersions('movie', vod([{ name: 'Kopa (2021)', tmdb: '438631' }, { name: 'Dune (2021)', tmdb: 438631 }, { name: 'Dune (2021) 4K' }, { name: 'Up', tmdb: '1' }, { name: 'Up', tmdb: '2' }]));
  assert.deepEqual(g.map((x) => x.versions.length).sort(), [1, 1, 3]);
});

test('channels group by quality but not across countries', () => {
  const g = groupVersions('live', vod(['|UK| Discovery HD', '|UK| Discovery FHD', '|PL| Discovery HD', '|UK| ITV', '|UK| ITV +1']));
  assert.deepEqual(g.map((x) => x.versions.length), [2, 1, 1, 1]);
});

test('names are compared with the real file', () => {
  const file = (width, height, more = {}) => ({ video: { width, height, codec: 'AVC', hdr: null, ...more }, audio: [{}] });
  assert.equal(resolutionClass(1920, 800), '1080p');
  assert.equal(compareClaim(['4K'], file(1920, 1080)).length, 1);
  assert.deepEqual(compareClaim(['4K'], file(3840, 1600)), []);
  assert.deepEqual(compareClaim(['HD'], file(1920, 1080)), []);
  assert.equal(compareClaim(['HDR', 'HEVC', 'Multi audio'], file(3840, 2160)).length, 3);
});

test('HLS quality levels', () => {
  const v = hlsVariants('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1,mp4a"\nlow.m3u8\n');
  assert.deepEqual(v, [{ resolution: '640x360', bandwidth: 800000, codecs: 'avc1,mp4a', uri: 'low.m3u8' }]);
});

test('login accepts a pasted playlist link', () => {
  assert.deepEqual(parseLogin({ server: 'http://a.test:8080/get.php?username=u&password=p&type=m3u' }), { base: 'http://a.test:8080', username: 'u', password: 'p' });
  assert.equal(parseLogin({ server: 'a.test:80/', username: 'u', password: 'p' }).base, 'http://a.test');
});

test('add-on versions play through the tool, and the add-on key stays out of the page', async (t) => {
  const key = 'addonKey12345';
  const server = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    const self = `http://${req.headers.host}`;
    if (u.pathname === `/stremio/${key}/manifest.json`) return res.end('{"resources":["stream"]}');
    if (u.pathname === `/stremio/${key}/stream/movie/id-7.json`) return res.end(JSON.stringify({ streams: [{ name: 'en', title: 'free', url: `${self}/link?authkey=${key}&file_id=71` }, { name: 'bad', url: 'file:///etc/passwd?file_id=72' }] }));
    if (u.pathname === '/link' && !/^Browser/.test(req.headers['user-agent'])) return res.writeHead(403).end('notallowed');
    if (u.pathname === '/link') return res.writeHead(302, { location: `/file${u.searchParams.get('file_id')}.mp4` }).end();
    if (u.pathname === '/file71.mp4') return res.writeHead(200, { 'content-type': 'video/mp4' }).end('english');
    res.end(JSON.stringify(u.searchParams.get('action') ? [] : { user_info: { auth: 1 } }));
  });
  const app = createApp();
  const up = async (s) => (await new Promise((ok) => s.listen(0, '127.0.0.1', ok)), `http://127.0.0.1:${s.address().port}`);
  const [from, base] = [await up(server), await up(app)];
  t.after(() => [server, app].forEach((s) => (s.closeAllConnections(), s.close())));
  const login = (addon) => fetch(`${base}/api/login`, { method: 'POST', body: JSON.stringify({ server: from, username: 'u', password: 'p', addon }) });
  assert.equal((await login(`${from}/stremio/${key}/`)).status, 400);
  assert.equal((await login(`${from}/stremio/${key}/manifest.json`)).status, 200);
  assert.equal((await fetch(`${base}/play/version/71.mp4`)).status, 400);
  const list = await fetch(`${base}/api/versions?type=movie&id=7`).then((r) => r.text());
  assert.deepEqual(JSON.parse(list), [{ id: '71', name: 'en', text: 'free' }]);
  assert.equal(await fetch(`${base}/play/version/71.mp4`, { headers: { 'user-agent': 'Browser/1' } }).then((r) => r.text()), 'english');
  assert.equal((await fetch(`${base}/play/version/71.mp4`, { headers: { 'user-agent': 'other' } })).status, 403);
  for (const p of ['/api/state', '/api/report']) assert.doesNotMatch(await fetch(base + p).then((r) => r.text()), new RegExp(key));
  assert.throws(() => parseAddon('file:///x/manifest.json'));
});

test('the password never reaches the page, and other sites cannot use the session', async (t) => {
  const panel = http.createServer((req, res) => {
    const q = new URL(req.url, 'http://x').searchParams;
    const a = q.get('action');
    const link = 'http://x/movie/someuser/s3cret-pw/1.mp4';
    res.end(JSON.stringify(!a ? { user_info: { auth: q.get('password') === 's3cret-pw' ? 1 : 0, username: 'someuser', password: 's3cret-pw' } } : a === 'get_vod_streams' ? [{ stream_id: 1, name: 'A', direct_source: link }] : []));
  });
  const app = createApp();
  const up = async (s) => (await new Promise((ok) => s.listen(0, '127.0.0.1', ok)), `http://127.0.0.1:${s.address().port}`);
  const [server, base] = [await up(panel), await up(app)];
  t.after(() => [panel, app].forEach((s) => (s.closeAllConnections(), s.close())));
  const login = (password, headers = {}) => fetch(`${base}/api/login`, { method: 'POST', headers, body: JSON.stringify({ server, username: 'someuser', password }) });
  assert.equal((await fetch(`${base}/api/overview`)).status, 401);
  assert.equal((await login('nope')).status, 401);
  assert.equal((await login('s3cret-pw', { origin: 'http://evil.test' })).status, 403);
  assert.equal((await login('s3cret-pw')).status, 200);
  for (const p of ['/api/state', '/api/overview', '/api/report', '/api/groups?kind=movie', '/api/info?kind=movie&id=1']) {
    const r = await fetch(base + p);
    assert.equal(r.status, 200, p);
    assert.doesNotMatch(await r.text(), /s3cret-pw|someuser/, p);
  }
  const tried = await fetch(`${base}/api/try`, { method: 'POST', body: JSON.stringify({ path: '/movie/{u}/{p}/1.mp4?file_id=2', text: true }) }).then((r) => r.text());
  assert.match(tried, /file_id=2/);
  assert.doesNotMatch(tried, /s3cret-pw|someuser/);
  assert.equal((await fetch(`${base}/api/try`, { method: 'POST', body: JSON.stringify({ path: '//other.test/' }) })).status, 400);
  assert.equal((await fetch(`${base}/abs/${Buffer.from('http://other.test/').toString('base64url')}`)).status, 403);
});
