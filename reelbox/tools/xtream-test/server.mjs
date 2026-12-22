#!/usr/bin/env node
// Local Xtream test client: npm start, then open http://localhost:8099 and sign in there.
// The login stays in this process's memory: it is never written to disk or logged.
//
//   PORT=8099          USER_AGENT="..."   some panels only answer known players
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { Readable } from 'node:stream';
import { compareClaim, fieldCoverage, groupVersions, resolutionClass } from './versions.mjs';
import { hlsVariants, probeFile, probeLive } from './probe.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const UA = { 'user-agent': process.env.USER_AGENT || 'Reelbox' };
/** For videos, say truthfully which browser is asking: filmai.in's version links refuse clients they don't know. */
function clientHeaders(req) {
  const out = { ...UA };
  if (process.env.USER_AGENT) return out;
  for (const k of ['user-agent', 'accept', 'accept-language']) if (req.headers[k]) out[k] = req.headers[k];
  return out;
}
const KINDS = ['movie', 'series', 'live'];
const LISTS = {
  movie: ['get_vod_streams', 'get_vod_categories'],
  series: ['get_series', 'get_series_categories'],
  live: ['get_live_streams', 'get_live_categories'],
};
const PAGE = 60;

class UserError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.status = status;
  }
}

/** Accepts "host:port", a full address, or a pasted get.php / player_api.php link that holds the login. */
export function parseLogin({ server = '', username = '', password = '' }) {
  let s = String(server).trim();
  if (!s) throw new UserError('Enter the server address');
  if (!/^https?:\/\//i.test(s)) s = `http://${s}`;
  let u;
  try {
    u = new URL(s);
  } catch {
    throw new UserError('That server address is not valid');
  }
  const login = {
    username: String(username).trim() || u.searchParams.get('username') || '',
    password: String(password) || u.searchParams.get('password') || '',
    base: u.origin + u.pathname.replace(/\/(player_api|get|xmltv)\.php.*$/i, '').replace(/\/+$/, ''),
  };
  if (!login.username || !login.password) throw new UserError('Enter the username and password');
  return login;
}

/** A Stremio add-on address, as shown for Nuvio: https://host/stremio/<key>/manifest.json. The key is a secret. */
export function parseAddon(address) {
  let u;
  try {
    u = new URL(String(address).trim().replace(/^stremio:/i, 'https:'));
  } catch {
    throw new UserError('That add-on address is not valid');
  }
  const m = /^(.*\/([^/]+))\/manifest\.json$/.exec(u.pathname);
  if (!/^https?:$/.test(u.protocol) || !m) throw new UserError('The add-on address must end with /manifest.json');
  return { base: u.origin + m[1], key: m[2] };
}

export function createApp() {
  let session = null; // { login, account, lists: Map, groups: Map, probes: Map, origins: Set }
  const need = () => {
    if (!session) throw new UserError('Sign in first', 401);
    return session;
  };

  async function panel(s, action, params = {}) {
    const q = new URLSearchParams({ username: s.login.username, password: s.login.password, ...(action && { action }), ...params });
    let res;
    try {
      res = await fetch(`${s.login.base}/player_api.php?${q}`, { headers: UA, signal: AbortSignal.timeout(120000) });
    } catch (e) {
      throw new UserError(e?.name === 'TimeoutError' ? 'The server took too long to answer' : `Could not connect to the server (${e?.cause?.code || 'network error'})`, 502);
    }
    if (res.status === 401 || res.status === 403) throw new UserError(`The server refused this login (HTTP ${res.status})`, 502);
    if (!res.ok) throw new UserError(`The server answered HTTP ${res.status}`, 502);
    const text = await res.text();
    try {
      return { data: JSON.parse(text), bytes: Buffer.byteLength(text) };
    } catch {
      throw new UserError('The server did not answer with Xtream data. Check the address and port.', 502);
    }
  }

  /** Lists are big (tens of MB on large panels), so each is fetched once per sign-in. */
  function list(s, kind) {
    if (!s.lists.has(kind)) {
      const started = Date.now();
      const p = Promise.all(LISTS[kind].map((a) => panel(s, a))).then(([items, cats]) => ({
        items: Array.isArray(items.data) ? items.data : [],
        categories: Array.isArray(cats.data) ? cats.data : [],
        bytes: items.bytes,
        ms: Date.now() - started,
      }));
      p.catch(() => s.lists.delete(kind));
      s.lists.set(kind, p);
    }
    return s.lists.get(kind);
  }
  async function groups(s, kind) {
    if (!s.groups.has(kind)) {
      const l = await list(s, kind);
      s.groups.set(kind, groupVersions(kind, l.items, l.categories));
    }
    return s.groups.get(kind);
  }

  const seg = encodeURIComponent;
  const upstream = (s, kind, id, ext, query) =>
    `${s.login.base}/${kind === 'episode' ? 'series' : kind}/${seg(s.login.username)}/${seg(s.login.password)}/${seg(id)}.${seg(ext)}${query ? `?${query}` : ''}`;
  function mediaOf(q) {
    const kind = String(q.kind);
    const id = String(q.id ?? '');
    const ext = String(q.ext || (kind === 'live' ? 'm3u8' : 'mp4'));
    if (!['movie', 'episode', 'live', 'version'].includes(kind) || !/^[\w-]+$/.test(id) || !/^\w{1,8}$/.test(ext)) throw new UserError('Unknown video');
    // Extra link options, for panels that offer several files per title.
    const query = String(q.query ?? '');
    if (!/^[\w=&-]{0,200}$/.test(query)) throw new UserError('Unknown video');
    return { kind, id, ext, ...(query && { query }) };
  }

  /** Where a video really is. A version's address comes from the add-on and is only known here, not in the page. */
  function linkOf(s, m) {
    if (m.kind !== 'version') return upstream(s, m.kind, m.id, m.ext, m.query);
    const url = s.files.get(m.id);
    if (!url) throw new UserError('Open the title again to get a fresh link for this version');
    return url;
  }

  async function addonGet(addon, path) {
    let r;
    try {
      r = await fetch(addon.base + path, { headers: UA, signal: AbortSignal.timeout(20000) });
    } catch {
      throw new UserError('Could not reach the Stremio add-on', 502);
    }
    if (!r.ok) throw new UserError(`The Stremio add-on answered HTTP ${r.status}`, 502);
    return r.json().catch(() => {
      throw new UserError('That address is not a Stremio add-on', 502);
    });
  }

  /** Panels echo the password in user_info and sometimes inside links. Keep it out of the page and the report. */
  function hideLogin(s, value) {
    const secrets = [s.login.password, s.login.username, s.addon?.key ?? ''].flatMap((v) => [v, seg(v)]).filter((v) => v.length >= 4);
    return JSON.parse(
      JSON.stringify(value, (k, v) => {
        if (k === 'password' || (k === 'username' && typeof v === 'string')) return '•••';
        // Only inside links: a numeric username could also be part of a video id.
        return typeof v === 'string' && v.includes('/') ? secrets.reduce((t, x) => t.split(x).join('•••'), v) : v;
      }) ?? 'null',
    );
  }

  async function overview(s) {
    const lists = {};
    for (const kind of KINDS) {
      try {
        const l = await list(s, kind);
        const g = await groups(s, kind);
        const tags = {};
        const labels = {};
        const containers = {};
        for (const v of g.flatMap((x) => x.versions)) {
          v.tags.forEach((t) => (tags[t] = (tags[t] ?? 0) + 1));
          v.labels.forEach((t) => (labels[t] = (labels[t] ?? 0) + 1));
          if (v.ext) containers[v.ext] = (containers[v.ext] ?? 0) + 1;
        }
        lists[kind] = {
          entries: l.items.length,
          titles: g.length,
          withVersions: g.filter((x) => x.versions.length > 1).length,
          mostVersions: g.reduce((m, x) => Math.max(m, x.versions.length), 0),
          matchedByTmdb: g.filter((x) => x.matchedBy === 'tmdb').length,
          categories: l.categories.length,
          megabytes: Math.round(l.bytes / 1e5) / 10,
          seconds: Math.round(l.ms / 100) / 10,
          tags,
          labels,
          containers,
          fields: fieldCoverage(l.items),
        };
      } catch (e) {
        lists[kind] = { error: e.message };
      }
    }
    return hideLogin(s, { account: s.account, lists });
  }

  const routes = {
    'GET /api/state': () => ({ signedIn: !!session, server: session ? new URL(session.login.base).host : null, addon: !!session?.addon, account: session && hideLogin(session, session.account) }),

    'POST /api/login': async (_, body) => {
      const login = parseLogin(body);
      const s = { login, lists: new Map(), groups: new Map(), probes: new Map(), files: new Map(), addon: null, origins: new Set([new URL(login.base).origin]) };
      const { data } = await panel(s);
      if (Number(data?.user_info?.auth) !== 1) throw new UserError('Wrong username or password', 401);
      s.account = data;
      if (String(body.addon ?? '').trim()) {
        const addon = parseAddon(body.addon);
        if (!(await addonGet(addon, '/manifest.json'))?.resources) throw new UserError('That address is not a Stremio add-on', 502);
        s.addon = addon;
      }
      session = s;
      return { ok: true };
    },
    'POST /api/logout': () => ((session = null), { ok: true }),

    'GET /api/overview': () => overview(need()),

    'GET /api/categories': async (q) => {
      const s = need();
      if (!LISTS[q.kind]) throw new UserError('Unknown list');
      return (await list(s, q.kind)).categories.map((c) => ({ id: String(c.category_id), name: c.category_name }));
    },

    'GET /api/groups': async (q) => {
      const s = need();
      if (!LISTS[q.kind]) throw new UserError('Unknown list');
      const words = String(q.q ?? '').toLowerCase().split(/\s+/).filter(Boolean);
      const found = (await groups(s, q.kind)).filter((g) => {
        if (q.multi === '1' && g.versions.length < 2) return false;
        if (q.cat && !g.versions.some((v) => v.categoryIds.includes(q.cat))) return false;
        return !words.length || g.versions.some((v) => words.every((w) => v.name.toLowerCase().includes(w)));
      });
      if (q.sort === 'versions') found.sort((a, b) => b.versions.length - a.versions.length);
      const page = Math.max(0, Number(q.page) || 0);
      return { total: found.length, more: found.length > (page + 1) * PAGE, groups: hideLogin(s, found.slice(page * PAGE, (page + 1) * PAGE)) };
    },

    // Everything the panel says about one entry: its row in the list and its detail call.
    'GET /api/info': async (q) => {
      const s = need();
      if (!LISTS[q.kind]) throw new UserError('Unknown list');
      const key = q.kind === 'series' ? 'series_id' : 'stream_id';
      const item = (await list(s, q.kind)).items.find((x) => String(x[key]) === q.id) ?? null;
      let info = null;
      if (q.kind === 'movie') info = (await panel(s, 'get_vod_info', { vod_id: q.id })).data;
      if (q.kind === 'series') info = (await panel(s, 'get_series_info', { series_id: q.id })).data;
      if (q.kind === 'live') info = (await panel(s, 'get_short_epg', { stream_id: q.id, limit: '4' })).data;
      return hideLogin(s, { item, info });
    },

    // The add-on's separate link per version. Reading this list plays nothing. Its links carry the panel's file_id.
    'GET /api/versions': async (q) => {
      const s = need();
      if (!s.addon) return [];
      if (!/^(movie|series)$/.test(q.type) || !/^\d+(-\d+-\d+)?$/.test(q.id)) throw new UserError('Unknown video');
      const { streams } = await addonGet(s.addon, `/stream/${q.type}/id-${q.id}.json`);
      return (Array.isArray(streams) ? streams : []).flatMap((x) => {
        const id = /[?&]file_id=(\d+)/.exec(x?.url ?? '')?.[1];
        if (!id || !/^https?:/.test(x.url)) return [];
        s.files.set(id, x.url);
        return [{ id, name: String(x.name ?? ''), text: String(x.title ?? x.description ?? '') }];
      });
    },

    // Downloads the header parts of the real file. Uses the account's stream connection while it runs.
    'POST /api/probe': async (_, body, req) => {
      const as = clientHeaders(req);
      const s = need();
      const m = mediaOf(body);
      const out = { ...m, name: String(body.name ?? '').slice(0, 300) };
      try {
        if (m.kind === 'live') {
          out.file = await probeLive(upstream(s, 'live', m.id, 'ts'), as);
          out.hls = await fetch(upstream(s, 'live', m.id, 'm3u8'), { headers: as, signal: AbortSignal.timeout(15000) })
            .then(async (r) => (r.ok ? { works: true, variants: hlsVariants(await r.text()).map(({ uri, ...v }) => v) } : { works: false, status: r.status }))
            .catch(() => ({ works: false }));
        } else out.file = await probeFile(linkOf(s, m), as);
        out.quality = resolutionClass(out.file.video?.width, out.file.video?.height);
        out.notes = compareClaim(Array.isArray(body.tags) ? body.tags : [], out.file);
      } catch (e) {
        out.error = e.message;
      }
      s.probes.set(`${m.kind}:${m.id}`, out);
      return hideLogin(s, out);
    },
    'GET /api/probes': () => {
      const s = need();
      return hideLogin(s, Object.fromEntries(s.probes));
    },

    'POST /api/vlc': async (_, body) => {
      const s = need();
      const m = mediaOf(body);
      if (process.platform !== 'darwin') throw new UserError('Opening VLC works on the Mac only');
      const url = linkOf(s, m.kind === 'live' ? { ...m, ext: 'ts' } : m);
      const code = await new Promise((ok) => spawn('open', ['-a', 'VLC', url], { stdio: 'ignore' }).on('exit', ok).on('error', () => ok(1)));
      if (code !== 0) throw new UserError('Could not open VLC. Is it installed?');
      return { ok: true };
    },

    // Tries one address on the signed-in server and reports what came back, following redirects one by one.
    // {u} and {p} stand for the login, so it never has to be typed or shown.
    'POST /api/try': async (_, body) => {
      const s = need();
      const target = (t) => String(t).replaceAll('{u}', seg(s.login.username)).replaceAll('{p}', seg(s.login.password));
      if (!/^\/(?!\/)/.test(String(body.path))) throw new UserError('Give a path that starts with /');
      let url = new URL(s.login.base + target(body.path));
      const hops = [];
      for (let i = 0; i < 6; i++) {
        let r;
        try {
          r = await fetch(url, { headers: { ...UA, range: `bytes=0-${body.text ? 200000 : 1}` }, redirect: 'manual', signal: AbortSignal.timeout(15000) });
        } catch (e) {
          hops.push({ error: e?.cause?.code || e?.name });
          break;
        }
        const type = r.headers.get('content-type') || '';
        const total = /\/(\d+)$/.exec(r.headers.get('content-range') || '')?.[1] ?? r.headers.get('content-length');
        const hop = { url: url.href, status: r.status, type, total: total ? Number(total) : null };
        hops.push(hop);
        const next = r.headers.get('location');
        if (r.status >= 300 && r.status < 400 && next) {
          await r.body?.cancel().catch(() => {});
          url = new URL(next, url);
          continue;
        }
        if (body.text && /text|json|mpegurl|xml/i.test(type)) {
          let text = '';
          const dec = new TextDecoder();
          for await (const c of r.body ?? []) if ((text += dec.decode(c, { stream: true })).length > 200000) break;
          hop.text = text.slice(0, 200000);
        } else await r.body?.cancel().catch(() => {});
        break;
      }
      return hideLogin(s, hops);
    },

    'GET /api/report': async () => {
      const s = need();
      return { made: new Date().toISOString(), ...(await overview(s)), checkedFiles: hideLogin(s, [...s.probes.values()]) };
    },
  };

  // ---------- playback: same-origin, because panels send no CORS headers ----------
  const abs = (s, href) => {
    const u = new URL(href);
    s.origins.add(u.origin);
    return `/abs/${Buffer.from(u.href).toString('base64url')}`;
  };
  async function stream(s, req, res, url) {
    const ctrl = new AbortController();
    res.on('close', () => ctrl.abort());
    let up;
    try {
      up = await fetch(url, { headers: { ...clientHeaders(req), ...(req.headers.range && { range: req.headers.range }) }, signal: ctrl.signal });
    } catch (e) {
      if (!ctrl.signal.aborted) res.writeHead(502).end(`Could not reach the video (${e?.cause?.code || 'network error'})`);
      return;
    }
    const type = up.headers.get('content-type') || '';
    if (up.ok && (/mpegurl/i.test(type) || /\.m3u8$/i.test(new URL(up.url).pathname))) {
      const fix = (u) => abs(s, new URL(u, up.url).href);
      const text = (await up.text())
        .split(/\r?\n/)
        .map((l) => (!l.trim() ? l : l.startsWith('#') ? l.replace(/URI="([^"]+)"/g, (_, u) => `URI="${fix(u)}"`) : fix(l.trim())))
        .join('\n');
      return res.writeHead(200, { 'content-type': 'application/vnd.apple.mpegurl', 'cache-control': 'no-store' }).end(text);
    }
    const out = { 'cache-control': 'no-store' };
    for (const h of ['content-type', 'content-length', 'content-range', 'accept-ranges']) if (up.headers.get(h)) out[h] = up.headers.get(h);
    // Never let a panel's error page run as a page of this tool.
    if (/html|svg|xml|javascript/i.test(type)) out['content-type'] = 'text/plain';
    out['x-content-type-options'] = 'nosniff';
    res.writeHead(up.status, out);
    if (!up.body) return res.end();
    Readable.fromWeb(up.body).on('error', () => res.destroy()).pipe(res);
  }

  const files = {
    '/': ['index.html', 'text/html; charset=utf-8'],
    '/app.js': ['app.js', 'text/javascript; charset=utf-8'],
    '/hls.js': ['node_modules/hls.js/dist/hls.min.js', 'text/javascript; charset=utf-8'],
  };
  const json = (res, status, v) => res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store' }).end(JSON.stringify(v));

  return http.createServer(async (req, res) => {
    try {
      // Only this computer's own page may use the signed-in session.
      const host = req.headers.host || '';
      if (!/^(localhost|127\.0\.0\.1)(:\d+)?$/.test(host)) return res.writeHead(403).end();
      if (req.headers.origin && req.headers.origin !== `http://${host}`) return res.writeHead(403).end();
      if (req.headers['sec-fetch-site'] === 'cross-site') return res.writeHead(403).end();

      const url = new URL(req.url, `http://${host}`);
      const p = url.pathname;
      const route = routes[`${req.method} ${p}`];
      if (route) {
        let body = {};
        if (req.method === 'POST') {
          let text = '';
          for await (const c of req) if ((text += c).length > 1e5) throw new UserError('Too much data');
          try {
            body = JSON.parse(text || '{}');
          } catch {
            throw new UserError('Bad request');
          }
        }
        return json(res, 200, await route(Object.fromEntries(url.searchParams), body, req));
      }
      if (req.method !== 'GET') return res.writeHead(405).end();
      if (files[p]) return res.writeHead(200, { 'content-type': files[p][1], 'cache-control': 'no-cache' }).end(fs.readFileSync(path.join(here, files[p][0])));
      const media = /^\/play\/(\w+)\/([\w-]+)\.(\w+)$/.exec(p);
      if (media) {
        const s = need();
        const m = mediaOf({ kind: media[1], id: media[2], ext: media[3], query: url.search.slice(1) });
        return await stream(s, req, res, linkOf(s, m));
      }
      if (p.startsWith('/abs/')) {
        const s = need();
        const target = new URL(Buffer.from(p.slice(5), 'base64url').toString());
        if (!s.origins.has(target.origin)) return res.writeHead(403).end();
        return await stream(s, req, res, target.href);
      }
      res.writeHead(404).end();
    } catch (e) {
      if (res.headersSent) return res.destroy();
      if (!(e instanceof UserError)) console.error(e.name, e.stack?.split('\n')[1] ?? '');
      json(res, e.status ?? 500, { error: e instanceof UserError ? e.message : 'Something went wrong in the test tool' });
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const port = Number(process.env.PORT || 8099);
  createApp().listen(port, '127.0.0.1', () => console.log(`Xtream test client: http://localhost:${port}`));
}
