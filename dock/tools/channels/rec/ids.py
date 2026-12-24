"""Channel ids and @handles from the lists -> name, year, last video, handle (public feed, then oEmbed on its newest video)."""
import json,os,re,time,urllib.request,urllib.error
from concurrent.futures import ThreadPoolExecutor
from collections import Counter
P='ids.json'; O=json.load(open(P)) if os.path.exists(P) else {}
C=Counter()
for f in ('lists.json','lists2.json'):
    for u,(l,v) in json.load(open(f)).items():
        for c in l: C[c]+=1
todo=[c for c,_ in C.most_common() if c not in O and c[0]!='@' and not c.startswith('c/')]
end=time.time()+float(os.environ.get('SECS','60')); err=Counter()
g=lambda u: urllib.request.urlopen(u,timeout=10).read().decode('utf8','replace')
def f(c):
    if time.time()>end or err[429]>20: return c,None
    k,n=c.split('/',1)
    try:
        s=g('https://www.youtube.com/feeds/videos.xml?'+('channel_id=' if k=='channel' else 'user=')+n); h,*e=s.split('<entry>')
        r=dict(n=re.search(r'<title>(.*?)</title>',h)[1],y=int(re.search(r'<published>(\d{4})',h)[1]),last=max(re.findall(r'<published>([\d-]{10})',''.join(e)),default=''))
        v=re.search(r'<yt:videoId>([\w-]{11})',''.join(e))
        if v:
            j=json.loads(g('https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v='+v[1])); r['h']=j['author_url'].split('/')[-1].lstrip('@')
        return c,r
    except urllib.error.HTTPError as e: err[e.code]+=1; return c,{} if e.code in(404,401,403) else None
    except Exception as e: err[type(e).__name__]+=1; return c,None
with ThreadPoolExecutor(12) as ex:
    for c,r in ex.map(f,todo):
        if r is not None: O[c]=r
json.dump(O,open(P,'w'),ensure_ascii=False); print(len(C),'listed;',len(O),'answered, left',len([c for c in todo if c not in O]),'; with handle',sum('h' in r for r in O.values()),dict(err), 'as @handle',sum(c[0]=='@' for c in C),'c/',sum(c.startswith('c/') for c in C))
