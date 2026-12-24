"""The picked channels, ranked by who recommends them, not by subscribers -> assets/home/channels.json."""
import json,math,os,re,urllib.request,urllib.error,urllib.parse
from concurrent.futures import ThreadPoolExecutor
from collections import Counter
A='/home/user/android-apps/dock/home/app/src/main/assets/home/channels.json'
C=json.load(open('comb.json')); D=json.load(open('judge.json')); T='ai tech science space math engineering build history mind business'.split()
E=json.load(open('exist.json')) if os.path.exists('exist.json') else {}
J={h:(t,q) for v in D.values() for h,t,q in v}
only=lambda o: o['named'] and not(o['hn'] or o['blogs'] or o['feed'] or o['wiki'])
def head(h):
    try: urllib.request.urlopen(urllib.request.Request('https://www.youtube.com/@'+urllib.parse.quote(h),method='HEAD',headers={'User-Agent':'Mozilla/5.0','Cookie':'SOCS=CAI'}),timeout=10); return h,1
    except urllib.error.HTTPError as e: return h,0 if e.code==404 else None
    except Exception: return h,None
with ThreadPoolExecutor(6) as ex:
    for h,r in ex.map(head,[h for h,(t,q) in J.items() if q>1 and only(C[h]) and h not in E]):
        if r is not None: E[h]=r
json.dump(E,open('exist.json','w')); print('named only:',len(E),'exist',sum(E.values()))
P=[]
for h,(t,q) in J.items():
    o=C[h]; one=o['src']<2
    if one and q<2 or only(o) and not E.get(h) or one and (o['since'] or 0)>=2023 or (o['last'] and o['last']<'2019'): continue
    P.append([o['h'],(o['n'] or o['h'])[:60],T.index(t),q,o['src'],o['since'] or 0,o['hn'],q*2+o['src']+math.log10(1+o['pts'])])
P.sort(key=lambda p:(p[2],-p[7])); print(len(P),'picked',Counter(T[p[2]] for p in P))
for i,t in enumerate(T): L=[p for p in P if p[2]==i]; print(t,[p[1] for p in L[:14]],'...',[p[1] for p in L[-6:]])
d=json.load(open(A)); k=set(d['known'].split())|{p[0].lower() for p in P}|{h for h in J}|{h for h,o in C.items() if o['blogs'] or o['hn']>1}
ok=re.compile(r'^[^\s"]{2,60}$'); json.dump({'topics':T,'known':' '.join(sorted(h for h in k if ok.match(h))),'pick':[p[:7] for p in P]},open('channels.json','w'),ensure_ascii=False,separators=(',',':')); print('known',len(k),os.path.getsize('channels.json'))
