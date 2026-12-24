import csv,json
D={}
for f in ('wd2.csv','wd4.csv'):
    for r in csv.DictReader(open(f)): 
        if r.get('d'): D[r['q']]=(r['l'] or '',r['d'])
C={}
for i in range(1,6):
    for r in csv.DictReader(open(f'a{i}.csv')):
        try: s=int(float(r['subs']))
        except: continue
        h=(r['h'] or '').strip()
        if not h or not h.replace('_','').replace('-','').replace('.','').replace('·','').isalnum(): continue
        k=h.lower(); o=C.get(k) or dict(h=h,subs=0,since=None,q=r['q'])
        o['subs']=max(o['subs'],s); y=(r['start'] or '')[:4]
        if y.isdigit(): o['since']=min(o['since'] or 9999,int(y))
        o['l'],o['d']=D.get(r['q'],('','')); C[k]=o
L=list(C.values()); json.dump(L,open('all.json','w'),ensure_ascii=False)
print(len(L),'with description',sum(1 for x in L if x['d']),'since',sum(1 for x in L if x['since']),'>=100k',sum(1 for x in L if x['subs']>=100000))
for h in 'veritasium lexfridman 3blue1brown practicalengineering twominutepapers dwarkeshpatel markrober colinfurze smartereveryday stuffmadehere pbsspacetime hubermanlab numberphile a16z'.split(): print(h,C.get(h) and (C[h]['subs'],C[h]['since'],C[h]['d']))
