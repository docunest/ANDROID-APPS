# Fetch: npm pack @fontsource/<name> for each, untar into fontdl/x/<name>; then: python3 make-fonts-2.py fontdl/x out name1,name2,...
# (variants per font: see scan.json / the FONTS list in game.js; keys were renamed when copied into fonts/)
import os, sys, json, io
from fontTools.ttLib import TTFont
from fontTools import subset
from fontTools.merge import Merger
from fontTools.pens.boundsPen import BoundsPen
ROOT, OUT, TMP = sys.argv[1], sys.argv[2], '/home/claude/scratch/fb'
os.makedirs(TMP, exist_ok=True)
scan = {n: v for n, v, b, m in json.load(open('/home/claude/scratch/scan.json'))}
NEW = sys.argv[3].split(',')
CH = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyzĄČĘĖĮŠŲŪŽąčęėįšųūž '
res = {}
def opts():
    o = subset.Options(); o.flavor = None; o.layout_features = ['kern','liga','calt','ccmp','mark','mkmk','locl']; o.name_IDs = ['*']; o.notdef_outline = True
    return o
for n in NEW:
    v = scan[n]; d = os.path.join(ROOT, n, 'package', 'files'); parts = []; have = ''
    for sub in ['latin', 'latin-ext']:
        p = os.path.join(d, f'{n}-{sub}-{v}.woff2')
        if not os.path.exists(p): continue
        f = TTFont(p); cm = f.getBestCmap()
        h = ''.join(c for c in CH if ord(c) in cm and c not in have)
        if not h.strip(): continue
        s = subset.Subsetter(opts()); s.populate(text=h); s.subset(f)
        tp = f'{TMP}/{n}-{sub}.ttf'; f.flavor = None; f.save(tp); parts.append(tp); have += h
    key = n.replace('-', '')[:14]
    out = f'{OUT}/{key}.woff2'
    try:
        if len(parts) == 2:
            fm = Merger().merge(parts)
        else:
            fm = TTFont(parts[0])
        fm.flavor = 'woff2'; fm.save(out); files = [key + '.woff2']
    except Exception as e:
        print(n, 'merge failed:', str(e)[:80])
        files = []
        for i, p in enumerate(parts):
            g = TTFont(p); g.flavor = 'woff2'; fn = f'{key}{"-x" if i else ""}.woff2'; g.save(f'{OUT}/{fn}'); files.append(fn)
    # metrics from the latin part
    f = TTFont(parts[0]); gs = f.getGlyphSet(); cm = f.getBestCmap(); upm = f['head'].unitsPerEm
    def bounds(c):
        bp = BoundsPen(gs); gs[cm[ord(c)]].draw(bp); return bp.bounds
    bx = bounds('x'); bH = bounds('H')
    xh = (bx[3] - bx[1]) / upm; capH = (bH[3] - bH[1]) / upm
    adv = sum(f['hmtx'][cm[ord(c)]][0] for c in 'namas') / 5 / upm
    wid = max(f['hmtx'][cm[ord(c)]][0] for c in 'mwMW') / upm
    lic = json.load(open(os.path.join(ROOT, n, 'package', 'package.json'))).get('license', '?')
    res[n] = dict(key=key, files=files, xh=round(xh, 3), cap=round(capH, 3), adv=round(adv, 3), wid=round(wid, 3), var=v, lic=lic,
                  bytes=sum(os.path.getsize(f'{OUT}/{x}') for x in files))
    print(f"{n:22s} {key:14s} {res[n]['bytes']:6d} xh={xh:.3f} cap={capH:.3f} adv={adv:.3f} wid={wid:.3f} {lic} {files}", flush=True)
json.dump(res, open('/home/claude/scratch/built.json', 'w'), indent=1)
