#!/usr/bin/env python3
"""Mapped height, weight, width and length limits on drivable roads (OpenStreetMap, ODbL) -> assets/road/limits.txt.

    python3 build.py [cache folder] [cached]      minutes to an hour; a cached box isn't fetched again;
                                              "cached": only what is there already

A line per road: <h|w|b|l><value> <lat> <lng> <lat> <lng>... (1e-5 degrees; the first point whole, then the steps).
h height m, w weight t, b width m, l length m. Points at most ~60 m apart, so a road joined half way is found too.
"""
import json, math, os, re, sys, time, urllib.parse, urllib.request
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, '../../home/app/src/main/assets/road/limits.txt')
CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, 'cache')
HOSTS = ['overpass.private.coffee', 'overpass-api.de']  # both are often busy: patience
ROADS = '^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service)(_link)?$'
KEYS = {'maxheight': 'h', 'maxweight': 'w', 'maxwidth': 'b', 'maxlength': 'l'}
# Spain and Portugal, the mainland and the Balearics, in boxes of 2 degrees.
BOXES = [(s, w) for s in range(36, 44, 2) for w in range(-10, 4, 2) if not (s == 36 and w >= 0)]

def fetch(s, w):
    p = os.path.join(CACHE, f'{s}_{w}.json')
    if os.path.exists(p): return json.load(open(p))
    q = '[out:json][timeout:60][bbox:%d,%d,%d,%d];(%s)->.a;way.a["highway"~"%s"];out tags geom;' % (s, w, s + 2, w + 2, ''.join(f'way["{k}"];' for k in KEYS), ROADS)
    for i in range(60):
        try:
            r = urllib.request.Request(f'https://{HOSTS[i % 2]}/api/interpreter', urllib.parse.urlencode({'data': q}).encode(), {'User-Agent': 'road-limits-build'})
            j = json.load(urllib.request.urlopen(r, timeout=65))
            if 'remark' in j: raise RuntimeError(j['remark'][:80])
            json.dump(j, open(p, 'w')); time.sleep(2); return j
        except Exception as e: print(s, w, 'try', i, e, flush=True); time.sleep(15)
    raise SystemExit(f'box {s},{w} failed')

def value(v):
    m = re.fullmatch(r'\s*(\d+(?:[.,]\d+)?)\s*(m|t)?\s*', v)
    return float(m.group(1).replace(',', '.')) if m else None

def points(g):
    out = [g[0]]
    for a, b in zip(g, g[1:]):
        d = math.hypot((b['lat'] - a['lat']) * 111320, (b['lon'] - a['lon']) * 111320 * math.cos(math.radians(a['lat'])))
        n = max(1, math.ceil(d / 60))
        out += [{'lat': a['lat'] + (b['lat'] - a['lat']) * i / n, 'lon': a['lon'] + (b['lon'] - a['lon']) * i / n} for i in range(1, n + 1)]
    keep, last = [out[0]], out[0]
    for p in out[1:-1]:
        if math.hypot((p['lat'] - last['lat']) * 111320, (p['lon'] - last['lon']) * 85000) >= 35: keep.append(p); last = p
    return keep + [out[-1]]

def main():
    os.makedirs(CACHE, exist_ok=True); seen, lines = set(), []
    for s, w in BOXES:
        if 'cached' in sys.argv[2:] and not os.path.exists(os.path.join(CACHE, f'{s}_{w}.json')): continue
        els = fetch(s, w)['elements']; print(s, w, len(els), flush=True)
        for e in els:
            if e['id'] in seen or len(e.get('geometry', [])) < 2: continue
            seen.add(e['id'])
            for k, c in KEYS.items():
                v = value(e['tags'].get(k, ''))
                # What no caravan reaches is no limit for one; under the least is a typing mistake.
                if v is None or not {'h': 1.5 <= v <= 4.2, 'w': 0.5 <= v <= 7.5, 'b': 1.2 <= v <= 3.5, 'l': 3 <= v <= 19}[c]: continue
                pt = [(round(p['lat'] * 1e5), round(p['lon'] * 1e5)) for p in points(e['geometry'])]
                lines.append(f'{c}{v:g} {pt[0][0]} {pt[0][1]}' + ''.join(f' {b[0] - a[0]} {b[1] - a[1]}' for a, b in zip(pt, pt[1:])))
    lines.sort()
    open(OUT, 'w').write('\n'.join(lines) + '\n')
    print(len(lines), 'limits', os.path.getsize(OUT) // 1024, 'KB')
main()
