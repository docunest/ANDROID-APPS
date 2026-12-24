"""Confirms the names in more.json with YouTube's own data through MapPal (/api/dock/channels) -> verified.json.
TOKEN=<dock token> python3 verify.py  - goes on where it stopped; 1 quota unit a channel (10,000 a day)."""
import json,os,re,sys,time,urllib.request
from concurrent.futures import ThreadPoolExecutor
M=json.load(open('more.json')); V=json.load(open('verified.json')) if os.path.exists('verified.json') else {}
ok=re.compile(r'^[\w.·-]{2,60}$'); todo=[h for h in sorted(M,key=lambda h:-M[h]['n']) if ok.match(h) and h not in V]
end=time.time()+float(os.environ.get('SECS','100'))
def f(c):
    if time.time()>end: return {}
    r=urllib.request.Request('https://map-pal-mike-base.vercel.app/api/dock/channels',json.dumps({'handles':c}).encode(),{'content-type':'application/json','authorization':'Bearer '+os.environ['TOKEN']})
    try: return json.load(urllib.request.urlopen(r,timeout=60))['channels']
    except urllib.error.HTTPError as e: print(e.code,e.read()[:200].decode()); return {}
    except Exception as e: print(e); return {}
with ThreadPoolExecutor(4) as ex:
    for r in ex.map(f,[todo[i:i+50] for i in range(0,len(todo),50)]): V.update(r)
json.dump(V,open('verified.json','w'),ensure_ascii=False)
print(len(V),'answered of',len(M),'; exist',sum(1 for x in V.values() if x))
