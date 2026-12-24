"""Hacker News videos -> channels, by YouTube's public oEmbed. Goes on where it stopped."""
import json,os,time,urllib.request,urllib.error
from concurrent.futures import ThreadPoolExecutor
P='oe.json'; O=json.load(open(P)) if os.path.exists(P) else {}
want=dict(json.load(open('hn.json')))
for f in ('lists.json','lists2.json'):
    if os.path.exists(f):
        for u,(l,v) in json.load(open(f)).items():
            for i in v: want.setdefault(i,[0,''])
todo=sorted((i for i in want if i not in O),key=lambda i:-want[i][0]); end=time.time()+float(os.environ.get('SECS','60')); bad=[0]
def f(i):
    if time.time()>end or bad[0]>20: return i,None
    try: j=json.load(urllib.request.urlopen(f'https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v={i}',timeout=8)); return i,[j['author_url'].split('/')[-1].lstrip('@'),j['author_name']]
    except urllib.error.HTTPError as e:
        if e.code==429: bad[0]+=1; time.sleep(2); return i,None
        return i,[]
    except Exception: return i,None
with ThreadPoolExecutor(10) as ex:
    for i,r in ex.map(f,todo):
        if r is not None: O[i]=r
json.dump(O,open(P,'w'),ensure_ascii=False); print(len(O),'of',len(want),'; channels',len({r[0].lower() for r in O.values() if r}),'; 429s',bad[0])
