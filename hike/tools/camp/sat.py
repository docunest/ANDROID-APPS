import math,subprocess,io,concurrent.futures as f
from PIL import Image
Z=19; W,S,E_,N=-3.9525,36.7380,-3.9455,36.7425
def t(lon,lat): n=2**Z; return (lon+180)/360*n,(1-math.asinh(math.tan(math.radians(lat)))/math.pi)/2*n
x0,y0=map(int,t(W,N)); x1,y1=map(int,t(E_,S))
def g(a):
    x,y=a; u=f"https://www.ign.es/wmts/pnoa-ma?layer=OI.OrthoimageCoverage&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0&Format=image/jpeg&TileMatrix={Z}&TileCol={x}&TileRow={y}"
    for _ in range(3):
        b=subprocess.run(['curl','-s','-m','20',u],capture_output=True).stdout
        try: return a,Image.open(io.BytesIO(b)).convert('RGB')
        except Exception: pass
    return a,None
T=[(x,y) for x in range(x0,x1+1) for y in range(y0,y1+1)]
o=Image.new('RGB',((x1-x0+1)*256,(y1-y0+1)*256)); miss=0
for (x,y),i in f.ThreadPoolExecutor(8).map(g,T):
    if i: o.paste(i,((x-x0)*256,(y-y0)*256))
    else: miss+=1
o.save('sat.png'); print(o.size,x0,y0,'miss',miss,len(T))
