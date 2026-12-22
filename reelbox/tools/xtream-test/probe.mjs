// Reads the real video/audio/subtitle details out of a file on the server, downloading only the parts
// that hold them (usually 1-5 MB), one request at a time: many accounts allow a single connection.
import MediaInfoFactory from 'mediainfo.js';

const WINDOW = 1024 * 1024;
const MAX_BYTES = 60 * 1024 * 1024;
const LIVE_SAMPLE = 4 * 1024 * 1024;

export class ProbeError extends Error {}

async function readUpTo(res, limit) {
  const parts = [];
  let n = 0;
  // Leaving the loop early cancels the body, which closes the connection.
  for await (const c of res.body) {
    parts.push(c);
    n += c.length;
    if (n >= limit) break;
  }
  return new Uint8Array(Buffer.concat(parts).subarray(0, limit));
}

async function open(url, headers, timeoutMs = 30000) {
  let res;
  try {
    res = await fetch(url, { headers, redirect: 'follow', signal: AbortSignal.timeout(timeoutMs) });
  } catch (e) {
    throw new ProbeError(e?.name === 'TimeoutError' ? 'The server took too long to answer' : `Could not reach the video (${e?.cause?.code || e?.message})`);
  }
  if (!res.ok) {
    await res.body?.cancel().catch(() => {});
    throw new ProbeError(`Server answered HTTP ${res.status} for this video`);
  }
  const type = res.headers.get('content-type') || '';
  if (/text\/html|application\/json/i.test(type)) {
    await res.body?.cancel().catch(() => {});
    throw new ProbeError(`Server sent ${type.split(';')[0]} instead of a video`);
  }
  return res;
}

async function analyze(size, readChunk) {
  const mi = await MediaInfoFactory({ format: 'object' });
  try {
    return await mi.analyzeData(size, readChunk);
  } finally {
    mi.close();
  }
}

export async function probeFile(url, headers = {}) {
  let size = 0;
  let host = null;
  let seekable = true;
  let used = 0;
  let win = { at: 0, data: new Uint8Array(0) };

  const load = async (at) => {
    if (used >= MAX_BYTES) throw new ProbeError('Gave up after 60 MB without finding the video details');
    const last = size ? Math.min(at + WINDOW, size) - 1 : at + WINDOW - 1;
    const res = await open(url, { ...headers, range: `bytes=${at}-${last}` });
    host = new URL(res.url).host;
    if (res.status === 206) {
      const total = /\/(\d+)$/.exec(res.headers.get('content-range') || '');
      if (total) size = Number(total[1]);
    } else {
      seekable = false;
      size = Number(res.headers.get('content-length')) || 0;
      if (at > 0) {
        await res.body?.cancel().catch(() => {});
        return new Uint8Array(0);
      }
    }
    const data = await readUpTo(res, WINDOW);
    used += data.length;
    win = { at, data };
    return data;
  };

  await load(0);
  if (!win.data.length) throw new ProbeError('The server sent an empty file');
  if (!size) size = win.data.length;
  const result = await analyze(size, async (len, offset) => {
    if (offset >= size || len <= 0) return new Uint8Array(0);
    if (offset < win.at || offset >= win.at + win.data.length) await load(offset);
    const from = offset - win.at;
    return from < 0 || from >= win.data.length ? new Uint8Array(0) : win.data.slice(from, from + len);
  });
  return { ...summarize(result), size, host, seekable, downloaded: used };
}

/** Live has no end, so look at the first few MB. */
export async function probeLive(url, headers = {}) {
  const res = await open(url, headers);
  const host = new URL(res.url).host;
  const data = await readUpTo(res, LIVE_SAMPLE);
  if (!data.length) throw new ProbeError('The channel sent no data');
  const result = await analyze(data.length, (len, offset) => data.slice(offset, offset + len));
  const s = summarize(result);
  return { ...s, duration: null, size: null, host, seekable: false, downloaded: data.length };
}

const num = (v) => (Number.isFinite(Number(v)) && v !== '' && v != null ? Number(v) : null);

export function summarize(result) {
  const tracks = result?.media?.track ?? [];
  const of = (t) => tracks.filter((x) => x['@type'] === t);
  const g = of('General')[0] ?? {};
  const v = of('Video')[0];
  if (!v && !of('Audio').length) throw new ProbeError('No video found in this file');
  return {
    container: g.Format ?? null,
    duration: num(g.Duration) ?? num(v?.Duration),
    bitrate: num(g.OverallBitRate),
    video: v
      ? {
          codec: v.Format ?? null,
          profile: v.Format_Profile ?? null,
          width: num(v.Width),
          height: num(v.Height),
          fps: num(v.FrameRate),
          bitDepth: num(v.BitDepth),
          bitrate: num(v.BitRate),
          interlaced: /interlaced|mbaff/i.test(v.ScanType ?? ''),
          hdr: v.HDR_Format || (/PQ|HLG/.test(v.transfer_characteristics ?? '') ? v.transfer_characteristics : null),
        }
      : null,
    audio: of('Audio').map((a) => ({
      language: a.Language ?? null,
      title: a.Title ?? null,
      codec: a.Format_Commercial_IfAny || a.Format || null,
      format: a.Format ?? null,
      channels: num(a.Channels),
      bitrate: num(a.BitRate),
    })),
    subtitles: of('Text').map((t) => ({ language: t.Language ?? null, title: t.Title ?? null, format: t.Format ?? null, forced: t.Forced === 'Yes' })),
  };
}

/** Quality levels offered by an HLS master playlist. */
export function hlsVariants(text) {
  const lines = text.split(/\r?\n/);
  const out = [];
  lines.forEach((l, i) => {
    if (!l.startsWith('#EXT-X-STREAM-INF:')) return;
    const attr = (k) => new RegExp(`[:,]${k}=("([^"]*)"|[^,]*)`).exec(l);
    const val = (k) => attr(k)?.[2] ?? attr(k)?.[1] ?? null;
    out.push({ resolution: val('RESOLUTION'), bandwidth: num(val('BANDWIDTH')), codecs: val('CODECS'), uri: lines.slice(i + 1).find((x) => x && !x.startsWith('#')) ?? null });
  });
  return out;
}
