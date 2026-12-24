"""Everything known about a channel, by handle: who recommends it."""
import json,re
from collections import Counter
Y='../'; hn=json.load(open('hn.json')); oe=json.load(open('oe.json')); ids=json.load(open('ids.json')); more=json.load(open(Y+'more.json')); al={a['h'].lower():a for a in json.load(open(Y+'all.json'))}; W=json.load(open(Y+'wdh.json'))
C={}
def c(h,n=''): 
    o=C.setdefault(h.lower(),dict(h=h,n=n,hn=0,pts=0,t=[],blogs=0,feed=[],named=0,since=None,last='',subs=0,wiki=0)); o['n']=o['n'] or n; return o
for v,(p,t) in hn.items():
    r=oe.get(v)
    if r: o=c(*r); o['hn']+=1; o['pts']+=p; o['t'].append((p,re.sub(r'\s*\[video\]','',t)))
for f in ('lists.json','lists2.json'):
    for u,(l,vs) in json.load(open(f)).items():
        hs=set()
        for x in l:
            if x[0]=='@': hs.add((x[1:],''))
            elif ids.get(x,{}).get('h'):
                r=ids[x]; hs.add((r['h'],r['n'])); o=c(r['h'],r['n']); o['since']=r['y']; o['last']=r['last']
        for v in vs:
            if oe.get(v): hs.add(tuple(oe[v]))
        for h,n in hs:
            o=c(h,n)
            if 'feedspot' in u: o['feed'].append(re.search(r'com/(.*)_youtube',u)[1])
            else: o['blogs']+=1
for h,m in more.items():
    if h in C or m['n']>1: o=c(m['h'],m['l']); o['named']=m['n']; o['tip']=m['t']
for h,o in C.items():
    a=al.get(h) or W.get(h)
    if a: o['wiki']=1; o['subs']=a['subs']; o['since']=o['since'] or a['since']; o['d']=a.get('d','')
    o['t']=[t for _,t in sorted(o['t'],reverse=True)[:3]]; o['feed']=sorted(set(o['feed']))
    # independent places: Hacker News, blog lists, Feedspot, Wikidata, DeepSeek
    o['src']=(o['hn']>0)+(o['pts']>=150)+min(o['blogs'],3)+(len(o['feed'])>0)+o['wiki']+(o['named']>0)
json.dump(C,open('comb.json','w'),ensure_ascii=False); print(len(C),Counter(o['src'] for o in C.values())); print([ (o['h'],o['hn'],o['pts'],o['src']) for o in sorted(C.values(),key=lambda o:-o['pts'])[:25]])
