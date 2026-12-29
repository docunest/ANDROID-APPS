import json,math,heapq,numpy as np
from PIL import Image
from scipy.ndimage import distance_transform_edt
im=np.array(Image.open('/private/tmp/claude-501/-Users-lukas-Documents-Claude-ANDROID-APPS/eb26d22f-1a8f-4d4f-9e12-b1417f75e1b8/images/1.webp').convert('RGB')).astype(int)
print(im.shape)
H,W=im.shape[:2]; f=W/2000
r,g,b=im[...,0],im[...,1],im[...,2]
mask=(g>200)&(r<175)&(b<150)&(g-b>80)
print('green',mask.sum())
C=math.cos(math.radians(37.128))
K=66023.*f
def my(lat): return math.degrees(math.log(math.tan(math.pi/4+math.radians(lat)/2)))
def fit(p): x0,y0,k=p; return lambda la,lo:(x0+(lo+3.53586)*k, y0-(my(la)-my(37.13035))*k)
E=json.load(open('osm/all.json'))['elements']
ways=[e for e in E if e['type']=='way' and e.get('tags',{}).get('highway') and e.get('geometry')]
D=distance_transform_edt(~mask)
# refine georeference: green pixels -> nearest highway raster
from PIL import ImageDraw
def raster(p):
    t=fit(p); I=Image.new('L',(W,H),0); d=ImageDraw.Draw(I)
    for w in ways: d.line([t(q['lat'],q['lon']) for q in w['geometry']],fill=255)
    return distance_transform_edt(np.array(I)==0)
ys,xs=np.nonzero(mask); s=np.random.RandomState(0).permutation(len(xs))[:6000]; gx,gy=xs[s],ys[s]
def score(p): return np.minimum(raster(p)[gy,gx],15).mean()
p=[149*f,416*f,K]; best=score(p); print('init',best)
for step in ((8,8,.004),(4,4,.002),(2,2,.001),(1,1,.0004)):
    imp=True
    while imp:
        imp=False
        for d in((step[0],0,0),(-step[0],0,0),(0,step[1],0),(0,-step[1],0),(0,0,K*step[2]),(0,0,-K*step[2])):
            q=[a+b for a,b in zip(p,d)]; sc=score(q)
            if sc<best-1e-3: best,p,imp=sc,q,True
print('fit',best,p,'k ratio',p[2]/K)
t=fit(p)
def ll(x,y):
    m=my(37.13035)-(y-p[1])/p[2]; return (math.degrees(2*math.atan(math.exp(math.radians(m)))-math.pi/2), -3.53586+(x-p[0])/p[2])
# graph
adj={};pos={}
def key(q): return (round(q['lat'],7),round(q['lon'],7))
def dist(a,b): return math.hypot((a[0]-b[0])*111195,(a[1]-b[1])*111195*C)
def off(a):
    x,y=t(*a); x,y=int(round(x)),int(round(y))
    if x>1895*f and 60*f<y<440*f: return 4   # hidden under the map buttons
    return D[y,x] if 0<=x<W and 0<=y<H else 60
nw={}
for w in ways:
    g=[key(q) for q in w['geometry']]
    for a,b in zip(g,g[1:]):
        L=dist(a,b); n=max(1,int(L/6)); o=np.mean([min(60,off((a[0]+(b[0]-a[0])*i/n,a[1]+(b[1]-a[1])*i/n))/f) for i in range(n+1)])
        c=L*(1+(o/5)**2)
        adj.setdefault(a,[]).append((b,c,L,w['id']));adj.setdefault(b,[]).append((a,c,L,w['id']))
WP=[(62,347),(115,400),(150,418),(238,424),(330,520),(383,650),(392,735),(530,760),(620,820),(682,790),(720,730),(800,718),(950,685),(1048,675),(1180,606),(1240,634),(1330,648),(1427,560),(1510,610),(1556,598),(1632,697),(1630,805),(1650,855),(1625,930),(1665,972),(1665,940),(1685,820),(1720,770),(1738,707),(1715,645),(1800,575),(1880,510),(1800,500),(1860,430),(1890,380),(1915,280),(1870,275),(1690,260),(1650,240),(1700,205),(1735,130),(1610,115),(1440,140),(1287,203),(1110,265),(1000,350),(917,378),(780,406),(630,412),(521,447),(425,465),(390,437),(300,368),(205,370),(175,410),(150,418),(115,400),(62,347)]
def near(pt):
    a=ll(pt[0]*f,pt[1]*f); return min(adj,key=lambda n:dist(n,a)),a
def dj(s,e):
    d={s:0};pr={};h=[(0,s)]
    while h:
        c,u=heapq.heappop(h)
        if u==e:break
        if c>d[u]:continue
        for v,w,L,i in adj[u]:
            if c+w<d.get(v,1e18): d[v]=c+w;pr[v]=(u,L,i);heapq.heappush(h,(c+w,v))
    if e not in d:return None
    o=[e]
    while o[-1]!=s:o.append(pr[o[-1]][0])
    return o[::-1]
path=[];pn=None
for q in WP:
    n,a=near(q)
    dd=dist(n,a)
    if dd>25: print('far wp',q,round(dd)); 
    if pn is None: pn=n;path=[n];continue
    s=dj(pn,n)
    if s is None: print('no path',q);continue
    path+=s[1:];pn=n
# remove spurs (a,b,a)
ch=True
while ch:
    ch=False;i=1
    while i<len(path)-1:
        if path[i-1]==path[i+1] and i>3 and i<len(path)-4: del path[i:i+2];ch=True;i=max(1,i-1)
        else:i+=1
L=sum(dist(a,b) for a,b in zip(path,path[1:]));print('pts',len(path),'len',L)
o=[off(a)/f for a in path];print('offset px mean/max',np.mean(o),max(o),'m/px',111195*C/(p[2]/f))
# coverage: green pixels far from path
I=Image.new('L',(W,H),0);ImageDraw.Draw(I).line([t(*a) for a in path],fill=255,width=2)
dd=distance_transform_edt(np.array(I)==0);far=(dd>10*f)&mask;print('uncovered green',far.sum()/mask.sum(),[ (int(x/f),int(y/f)) for y,x in list(zip(*np.nonzero(far)))[::max(1,far.sum()//25)]])
json.dump([[round(a[1],6),round(a[0],6)] for a in path],open('route.json','w'))
V=Image.fromarray(im.astype('uint8'));ImageDraw.Draw(V).line([t(*a) for a in path],fill=(255,0,0),width=2);V.save('check.png')
