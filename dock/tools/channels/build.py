import json,os
A=json.load(open('all.json')); C=json.load(open('cls.json')); M=json.load(open('more.json')); W=json.load(open('wdh.json'))
V=json.load(open('verified.json')) if os.path.exists('verified.json') else {}   # from /api/dock/channels
T='ai tech science space math engineering build history mind business'.split(); P={}
def add(h,n,t,q,s,y):
    k=h.lower()
    if t in T and k not in P and s>=30000 and (y or 2010)<=2022 or (k not in P and t in T and s>=300000): P[k]=[h,n or h,T.index(t),q,round(s/1000),y or 0]
for v in C.values():
    for x in v:
        if isinstance(x,list) and len(x)==3 and isinstance(x[0],int) and x[0]<len(A): a=A[x[0]]; add(a['h'],a['l'],x[1],x[2] if x[2] in (1,2,3) else 1,a['subs'],a['since'])
for k,m in M.items():
    w=V.get(k) or W.get(k)
    if w and w.get('subs'): add(m['h'],m['l'],m['t'],m['q'] if m['q'] in (1,2,3) else 1,w['subs'],w.get('since'))
pick=sorted(P.values(),key=lambda p:(p[2],-p[3],-p[4]))
known=sorted({a['h'].lower() for a in A if a['subs']>=100000 or (a['since'] or 9999)<=2016}|set(P))
json.dump({'topics':T,'known':' '.join(known),'pick':pick},open('channels.json','w'),ensure_ascii=False,separators=(',',':'))
from collections import Counter
print(len(known),'known;',len(pick),'picked',Counter(T[p[2]] for p in pick),os.path.getsize('channels.json')); 
for i,t in enumerate(T): print(t,[p[1] for p in pick if p[2]==i][:12])
