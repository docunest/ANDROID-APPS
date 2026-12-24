"""YouTube videos that Hacker News readers voted up (free public API): id -> points."""
import json,re,time,urllib.parse,urllib.request
from concurrent.futures import ThreadPoolExecutor
now=int(time.time()); Y=31536000; W=[(now-int((i+1)*Y/4),now-int(i*Y/4)) for i in range(48)]
def f(w):
    out=[]
    for q in ('youtube.com','youtu.be'):
        u='https://hn.algolia.com/api/v1/search?'+urllib.parse.urlencode({'query':q,'restrictSearchableAttributes':'url','tags':'story','hitsPerPage':1000,'attributesToRetrieve':'url,points,title','attributesToHighlight':'none','attributesToSnippet':'none','numericFilters':f'created_at_i>{w[0]},created_at_i<={w[1]},points>=15'})
        for t in range(3):
            try: out+=json.load(urllib.request.urlopen(u,timeout=12))['hits']; break
            except Exception as e: err=e; time.sleep(1)
        else: print(w,err)
    return out
V={}
with ThreadPoolExecutor(8) as ex:
    for hs in ex.map(f,W):
        for h in hs:
            m=re.search(r'(?:v=|youtu\.be/|/live/)([\w-]{11})',h.get('url') or '')
            if m: v=V.setdefault(m[1],[0,h['title']]); v[0]+=h['points'] or 0
json.dump(V,open('hn.json','w')); print(len(V),'videos'); print([v[1] for v in list(V.values())[:8]])
