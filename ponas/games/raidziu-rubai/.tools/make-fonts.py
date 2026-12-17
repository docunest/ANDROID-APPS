import os, sys
from fontTools.ttLib import TTFont
from fontTools import subset
from fontTools.merge import Merger
SRC='fonts/x'; OUT=sys.argv[1]
os.makedirs(OUT, exist_ok=True); os.makedirs('fk/ttf', exist_ok=True)
FONTS=[('nunito','nunito',700),('andika','andika',700),('courier','courier-prime',700),('slab','roboto-slab',600),
('lora','lora',600),('playfair','playfair-display',600),('mali','mali',600 if False else 700),('patrick','patrick-hand',400),
('kalam','kalam',400),('caveat','caveat',700),('dancing','dancing-script',600)]
chars='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyzĄČĘĖĮŠŲŪŽąčęėįšųūž'
for key,pkg,w in FONTS:
  base=f'{SRC}/{pkg}/package/files/{pkg}'
  parts=[]
  for sub in ['latin','latin-ext']:
    p=f'{base}-{sub}-{w}-normal.woff2'
    if not os.path.exists(p): print('missing',p); continue
    f=TTFont(p); cmap=f.getBestCmap()
    have=''.join(c for c in chars if ord(c) in cmap)
    if not have: continue
    opts=subset.Options(); opts.flavor=None; opts.layout_features=['kern','liga','calt','ccmp','mark','mkmk','locl']
    s=subset.Subsetter(opts); s.populate(text=have); s.subset(f)
    tp=f'fk/ttf/{key}-{sub}.ttf'; f.flavor=None; f.save(tp); parts.append((tp,have))
  allhave=''.join(h for _,h in parts)
  miss=[c for c in chars if c not in allhave]
  # merge parts into one font (latin first wins for duplicates)
  if len(parts)==2:
    # use ext file for ext chars only
    a=TTFont(parts[0][0]); b=TTFont(parts[1][0])
    bc=b.getBestCmap(); ac=a.getBestCmap()
    extonly=''.join(c for c in parts[1][1] if ord(c) not in ac)
    b=TTFont(f'{base}-latin-ext-{w}-normal.woff2'); 
    s=subset.Subsetter(opts); s.populate(text=extonly); s.subset(b); b.flavor=None; b.save(parts[1][0])
  out=f'{OUT}/{key}.woff2'
  if len(parts)==2:
    try:
      m=Merger(); fm=m.merge([p for p,_ in parts]); fm.flavor='woff2'; fm.save(out); mode='merged'
    except Exception as e:
      print(key,'merge failed',e); mode='split'
      for p,_ in parts:
        g=TTFont(p); g.flavor='woff2'; g.save(f'{OUT}/{key}-{os.path.basename(p).split("-",1)[1][:-4]}.woff2')
  else:
    g=TTFont(parts[0][0]); g.flavor='woff2'; g.save(out); mode='single'
  print(key, mode, 'missing:', ''.join(miss) or '-', os.path.getsize(out) if os.path.exists(out) else '')
