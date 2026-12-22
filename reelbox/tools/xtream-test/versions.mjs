// Finds the different versions of the same title in an Xtream catalog. Pure functions, no network.
//
// Panels have no "versions" field: a 4K copy, a dubbed copy and a CAM copy are separate entries whose
// names differ ("LT - Dune (2021)", "4K-EN - Dune 2021", "Dune [Multi-Sub]"). So the name is split into
// title + year + tags, and entries are grouped by TMDB id when the panel sends one, else by title + year.

const TAGS = [
  ['4K', /\b(4K|UHD|2160p)\b/gi],
  ['1080p', /\b(FHD|1080[pi]|Full ?HD)\b/gi],
  ['720p', /\b720p\b/gi],
  ['CAM', /\b(HD-?)?(CAM|TS|TC)(-?RIP)?\b/g],
  ['HD', /\bHD\b/g],
  ['SD', /\b(SD|480p|576p)\b/g],
  ['HEVC', /\b(HEVC|[hx]\.?265)\b/gi],
  ['H.264', /\b(AVC|[hx]\.?264)\b/gi],
  ['AV1', /\bAV1\b/g],
  ['HDR', /\bHDR(10)?\b\+?/gi],
  ['Dolby Vision', /\b(DV|DoVi|Dolby ?Vision)\b/g],
  ['50/60fps', /\b[56]0 ?fps\b/gi],
  ['BluRay', /\b(Blu-?Ray|BDRip|BRRip)\b/gi],
  ['WEB', /\bWEB-?(DL|Rip)\b/gi],
  ['Remux', /\bremux\b/gi],
  ['3D', /\b3D\b/g],
  ['IMAX', /\bIMAX\b/g],
  ['Extended', /\bextended( (cut|edition|version))?\b/gi],
  ["Director's cut", /\bdirector['’]?s cut\b/gi],
  ['Unrated', /\bunrated\b/gi],
  ['Remastered', /\bremastered\b/gi],
  ['Multi audio', /\b(MULTI|DUAL)([- ]?(AUDIO|LANG))?\b(?![- ]?SUB)/g],
  ['Subtitles', /\b(MULTI[- ]?)?(SUBS?|SUBBED|VOST(FR)?|OMU)\b/gi],
  ['Dubbed', /\b(DUB|DUBBED)\b/gi],
];
const LANGS = new Set(
  ('AL AR AF AT AU BE BG BR BA CA CH CN CZ DE DK EE EN ENG ES ESP EU EX EXYU FI FR GE GER GR HE HI HR HU IE IL IN IR IS IT ITA ' +
    'JP KR KU LAT LT LTU LV MK MX NL NO NOR PK PL POL PT RO RS RU RUS SE SI SK SR SW TR UA UK US USA VO VIP').split(' '),
);

// Codes that are also words or titles need to be common in the catalog before they count as labels.
const AMBIGUOUS = new Set('AT BE EX HE IN IS IT NO SE UP US VIP VO'.split(' '));

const tagsIn = (s) => TAGS.filter(([, re]) => ((re.lastIndex = 0), re.test(s))).map(([t]) => t);
const PREFIXES = [
  { re: /^\s*[|[(]\s*([A-Z0-9+][A-Z0-9+\-/ ]{1,11}?)\s*[|\])]\s*[-:|]?\s*/, strong: true },
  { re: /^\s*([A-Z0-9+]{2,8}(?:[-/ ][A-Z0-9+]{2,8})?)\s*[|★]\s*/, strong: true },
  { re: /^\s*([A-Z0-9+]{2,8}(?:[-/ ][A-Z0-9+]{2,8})?)(?::\s+|\s+[-–]\s+|-\s+)/, strong: false },
];
function prefixOf(s) {
  for (const { re, strong } of PREFIXES) {
    const m = re.exec(s);
    if (m && /[A-Z]/.test(m[1])) return { code: m[1].trim(), length: m[0].length, strong };
  }
  return null;
}
// NFKC turns the decorative letters some panels use (ᴴᴰ, ⁴ᴷ) into plain ones.
const clean = (s) => String(s ?? '').normalize('NFKC').replace(/[┃│❘]/g, '|').trim();

/** How often each prefix occurs. "LT - " on 900 films is a label; "CSI: " on two series is a title. */
export function countPrefixes(items) {
  const n = new Map();
  for (const it of items) {
    const p = prefixOf(clean(it.name));
    if (p) n.set(p.code, (n.get(p.code) ?? 0) + 1);
  }
  return n;
}
function isLabel(p, counts) {
  const parts = p.code.split(/[-/ ]/).filter(Boolean);
  if (parts.some((x) => tagsIn(x).length)) return true;
  const seen = counts?.get(p.code) ?? 0;
  if (parts.every((x) => LANGS.has(x))) return p.strong || seen >= 3 || !parts.some((x) => AMBIGUOUS.has(x));
  return seen >= 25;
}

export function parseName(raw, { counts, year: knownYear } = {}) {
  let s = clean(raw);
  const whole = s;
  const tags = new Set();
  const labels = new Set();
  for (let i = 0; i < 2; i++) {
    const p = prefixOf(s);
    if (!p || !isLabel(p, counts) || s.length === p.length) break;
    s = s.slice(p.length);
    for (const part of p.code.split(/[-/ ]/).filter(Boolean)) {
      const t = tagsIn(part);
      if (t.length) t.forEach((x) => tags.add(x));
      else labels.add(part);
    }
  }
  // "(LT)", "[EN/FR]" anywhere after the title
  s = s.replace(/(?!^)[[(|]\s*([A-Z]{2,4}(?:[-/+ ,][A-Z]{2,4})*)\s*[\])|]/g, (m, codes) => {
    const parts = codes.split(/[-/+ ,]/).filter(Boolean);
    if (!parts.every((x) => LANGS.has(x))) return m;
    parts.forEach((x) => labels.add(x));
    return ' ';
  });
  const beforeTags = s;
  for (const [tag, re] of TAGS) {
    re.lastIndex = 0;
    s = s.replace(re, () => (tags.add(tag), ' '));
  }
  s = s.replace(/[[(|]\s*[-/,+ ]*\s*[\])|]/g, ' ');
  // A film really called "CAM" or "Unrated"
  if (!/[\p{L}\p{N}]/u.test(s.replace(/\(\d{4}\)/, ''))) {
    s = beforeTags;
    tags.clear();
  }

  const maxYear = new Date().getFullYear() + 1;
  const known = Number(String(knownYear ?? '').slice(0, 4)) || null;
  let year = null;
  const paren = [...s.matchAll(/[[(]\s*((?:19|20)\d{2})(?:\s*[-–]\s*(?:\d{4})?)?\s*[\])]/g)].pop();
  if (paren) {
    year = Number(paren[1]);
    s = s.replace(paren[0], ' ');
  } else {
    const bare = /^(.*[\p{L}\p{N}].*?)[\s\-–|]+((?:19|20)\d{2})\s*$/u.exec(s.trim());
    if (bare && Number(bare[2]) <= maxYear && (!known || known === Number(bare[2]))) {
      year = Number(bare[2]);
      s = bare[1];
    }
  }
  const title = s.replace(/\s+/g, ' ').replace(/^[\s\-–|:.]+|[\s\-–|:]+$/g, '').trim() || whole;
  return { title, year: year ?? known, labels: [...labels], tags: [...tags] };
}

export const titleKey = (s) =>
  s
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/\+/g, ' plus ')
    .replace(/['’`]/g, '')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();

const idOf = (kind, it) => String(kind === 'series' ? it.series_id : it.stream_id);
const tmdbOf = (it) => {
  const v = String(it.tmdb_id ?? it.tmdb ?? '').trim();
  return /^[1-9]\d*$/.test(v) ? v : null;
};

/** items → [{ key, title, year, matchedBy, versions: [{ id, name, labels, tags, ext, ... }] }] */
export function groupVersions(kind, items, categories = []) {
  const catName = new Map(categories.map((c) => [String(c.category_id), c.category_name]));
  const counts = countPrefixes(items);
  const parsed = items.map((it) => {
    const p = parseName(it.name, { counts, year: it.year || it.releaseDate || it.release_date });
    // "UK: Discovery" and "PL: Discovery" are different channels, not versions of one.
    const base = titleKey(p.title) + (kind === 'live' && p.labels.length ? ` @${[...p.labels].sort().join()}` : '');
    return { it, p, base, year: kind === 'live' ? null : p.year, tmdb: kind === 'live' ? null : tmdbOf(it) };
  });

  // An entry without a year (or TMDB id) joins the others only when there is exactly one candidate.
  const years = new Map();
  for (const x of parsed) if (x.year) add(years, x.base, x.year);
  for (const x of parsed) {
    const c = years.get(x.base);
    if (!x.year && c?.size === 1) {
      x.year = [...c][0];
      x.guessed = true;
    }
  }
  const tmdbs = new Map();
  for (const x of parsed) if (x.tmdb) add(tmdbs, `${x.base}|${x.year ?? ''}`, x.tmdb);

  const groups = new Map();
  for (const x of parsed) {
    const nameKey = `${x.base}|${x.year ?? ''}`;
    const c = tmdbs.get(nameKey);
    const tmdb = x.tmdb ?? (c?.size === 1 ? [...c][0] : null);
    const key = tmdb ? `tmdb:${tmdb}` : `name:${nameKey}`;
    let g = groups.get(key);
    if (!g) groups.set(key, (g = { key, title: x.p.title, year: x.year, matchedBy: tmdb ? 'tmdb' : 'name', versions: [] }));
    const cats = [...new Set([x.it.category_id, ...(Array.isArray(x.it.category_ids) ? x.it.category_ids : [])].filter((v) => v != null).map(String))];
    g.versions.push({
      id: idOf(kind, x.it),
      name: String(x.it.name ?? ''),
      labels: x.p.labels,
      tags: x.p.tags,
      ext: x.it.container_extension || null,
      added: x.it.added || x.it.last_modified || null,
      categories: cats.map((id) => catName.get(id) ?? `#${id}`),
      categoryIds: cats,
      yearGuessed: !!x.guessed,
    });
  }
  return [...groups.values()];
}
function add(map, k, v) {
  let s = map.get(k);
  if (!s) map.set(k, (s = new Set()));
  s.add(v);
}

/** Which fields a list really carries: how often each is filled, and one example. */
export function fieldCoverage(items) {
  const f = new Map();
  for (const it of items) {
    for (const [k, v] of Object.entries(it ?? {})) {
      let e = f.get(k);
      if (!e) f.set(k, (e = { field: k, filled: 0, example: null }));
      const empty = v === null || v === '' || v === 0 || v === '0' || (Array.isArray(v) && !v.length);
      if (empty) continue;
      e.filled++;
      if (e.example === null) e.example = (typeof v === 'string' ? v : JSON.stringify(v)).slice(0, 120);
    }
  }
  return [...f.values()].map((e) => ({ ...e, percent: Math.round((e.filled / items.length) * 1000) / 10 }));
}

const RANK = { SD: 1, '720p': 2, '1080p': 3, '4K': 4 };
/** By width or height, so a 1920×800 widescreen film still counts as 1080p. */
export function resolutionClass(w, h) {
  if (!w || !h) return null;
  if (w >= 3200 || h >= 1800) return '4K';
  if (w >= 1800 || h >= 1000) return '1080p';
  if (w >= 1200 || h >= 700) return '720p';
  return 'SD';
}

/** Where the entry's name and the real file disagree. */
export function compareClaim(tags, file) {
  const out = [];
  const v = file.video;
  if (!v) return out;
  const real = resolutionClass(v.width, v.height);
  const claim = ['4K', '1080p', '720p', 'SD'].find((t) => tags.includes(t)) ?? (tags.includes('HD') ? '720p' : null);
  if (claim && real && RANK[real] < RANK[claim]) out.push(`Name says ${tags.includes(claim) ? claim : 'HD'}, file is ${v.width}×${v.height}`);
  if (claim && real && RANK[real] > RANK[claim] && !tags.includes('HD')) out.push(`Better than named: file is ${v.width}×${v.height}`);
  if ((tags.includes('HDR') || tags.includes('Dolby Vision')) && !v.hdr) out.push('Name says HDR, file is not HDR');
  if (tags.includes('HEVC') && v.codec && !/hevc/i.test(v.codec)) out.push(`Name says HEVC, file is ${v.codec}`);
  if (tags.includes('Multi audio') && file.audio.length < 2) out.push('Name says multi audio, file has one audio track');
  return out;
}
