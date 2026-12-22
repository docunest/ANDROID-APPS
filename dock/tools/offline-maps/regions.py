"""Lists the offline map regions (mapsforge.org) with size and box → regions.json; copied by hand to
home/app/src/main/assets/offline-maps.json (Portugal's box there is the mainland only)."""
import re,json,struct,urllib.request as u
from concurrent.futures import ThreadPoolExecutor
B="https://download.mapsforge.org/maps/v5/europe/"
def get(url,h={}): return u.urlopen(u.Request(url,headers={"User-Agent":"DockCarHome map list",**h}),timeout=25)
def ls(d): return [d+x for x in re.findall(r'href="([a-z0-9-]+\.map)"',get(B+d).read().decode())]
paths=["portugal.map"]
for d in("spain/","france/","italy/","germany/"):
    try: l=ls(d); print(d,len(l)); paths+=l
    except Exception as e: print(d,e)
def one(p):
    for _ in range(3):
        try:
            r=get(B+p,{"Range":"bytes=0-79"}); b=r.read(80); n=int(r.headers["Content-Range"].split("/")[1])
            assert b[:20]==b"mapsforge binary OSM"
            s,w,n2,e=struct.unpack(">4i",b[44:60]); return [p,n]+[round(x/1e6,3) for x in(s,w,n2,e)]
        except Exception as ex: err=ex
    print(p,err)
with ThreadPoolExecutor(4) as ex: out=[x for x in ex.map(one,paths) if x]
out=[x for x in out if x[2]>35 and x[3]>-12]  # Europe only
json.dump(out,open("regions.json","w")); print(len(out),sum(x[1] for x in out)/1e9,"GB"); print(*out[:22],sep="\n")
