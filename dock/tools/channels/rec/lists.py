"""YouTube links in articles that recommend channels: page -> links."""
import json,re,html,urllib.request
from concurrent.futures import ThreadPoolExecutor
def f(u):
    try:
        s=urllib.request.urlopen(urllib.request.Request(u,headers={'User-Agent':'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/124 Safari/537.36','Accept-Language':'en'}),timeout=15).read(4_000_000).decode('utf8','replace')
    except Exception as e: return u,None,str(e)[:60]
    s=html.unescape(s).replace('\\/','/'); L=set(re.findall(r'youtube\.com/(@[\w.·-]{2,60}|channel/UC[\w-]{22}|c/[\w.%-]{2,60}|user/[\w.-]{2,60})',s)); V=set(re.findall(r'(?:youtube(?:-nocookie)?\.com/(?:watch\?v=|embed/)|youtu\.be/)([\w-]{11})',s))
    return u,[sorted(L),sorted(V)],''
R={}
with ThreadPoolExecutor(12) as ex:
    for u,r,e in ex.map(f,open('urls.txt').read().split()):
        if r: R[u]=r
        print(u.split('//')[1][:70], e or f'{len(r[0])} channels {len(r[1])} videos')
json.dump(R,open('lists.json','w'))
