import json,csv,io,urllib.parse,urllib.request
from concurrent.futures import ThreadPoolExecutor
M=json.load(open('more.json')); H=[x['h'] for x in M.values() if x['h'].replace('_','').replace('-','').replace('.','').isalnum()]
def f(c):
    # handles in Wikidata are written as on YouTube; compared without case
    q='SELECT ?h ?q ?subs ?start ?l WHERE { VALUES ?h { %s } ?q wdt:P11245 ?h . OPTIONAL{ ?q p:P2397 ?st . OPTIONAL{?st pq:P3744 ?subs} OPTIONAL{?st pq:P580 ?start} } OPTIONAL{?q rdfs:label ?l FILTER(lang(?l)="en")} }'%' '.join('"%s"'%h for h in c)
    r=urllib.request.Request('https://query.wikidata.org/sparql',urllib.parse.urlencode({'query':q}).encode(),{'Accept':'text/csv','User-Agent':'channel-index/1.0'})
    try: return list(csv.DictReader(io.StringIO(urllib.request.urlopen(r,timeout=50).read().decode())))
    except Exception as e: return [{'err':str(e)}]
V=[]
for h in H: V+= {h,h.lower()}
V=sorted(set(V)); R={}
with ThreadPoolExecutor(4) as ex:
    for rs in ex.map(f,[V[i:i+400] for i in range(0,len(V),400)]):
        for r in rs:
            if 'err' in r: print(r['err']); continue
            o=R.setdefault(r['h'].lower(),{'subs':0,'since':None,'l':r['l']}); 
            if r['subs']: o['subs']=max(o['subs'],int(float(r['subs'])))
            if r['start'][:4].isdigit(): o['since']=min(o['since'] or 9999,int(r['start'][:4]))
json.dump(R,open('wdh.json','w'),ensure_ascii=False); print(len(M),'named,',len(R),'in Wikidata; with subs',sum(1 for x in R.values() if x['subs']))
