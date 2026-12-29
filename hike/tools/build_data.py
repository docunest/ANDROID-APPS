"""Builds the hike data (web/data/*) from downloaded sources.
usage: build_data.py <work dir with osm/all.json, dem.tif, route.json, inat*.json, com*.json> <out dir>
needs: numpy pillow contourpy tifffile. Sources: OpenStreetMap (ODbL), IGN MDT05 (CC BY 4.0), iNaturalist, Wikimedia Commons."""
import json,math,sys,os,glob,io,re,urllib.request,struct
import numpy as np,tifffile
from PIL import Image
from contourpy import contour_generator
from concurrent.futures import ThreadPoolExecutor
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from pois_lt import C,K
W,O=sys.argv[1:3];os.makedirs(O+'/img',exist_ok=True)
LAT=math.cos(math.radians(37.13));B=(-3.565,37.105,-3.465,37.155)
J=lambda f:json.load(open(f'{W}/{f}'))
def m(a,b):return math.hypot((a[0]-b[0])*111195*LAT,(a[1]-b[1])*111195)
# --- heights: 5 m model -> 10 m grid
A=tifffile.imread(f'{W}/dem.tif').astype(float);H,Wd=A.shape
G=(A[0::2,0::2]+A[1::2,0::2]+A[0::2,1::2]+A[1::2,1::2])/4;h,w=G.shape
np.round(G).astype('<i2').tofile(O+'/dem.bin')
json.dump({'bbox':B,'w':w,'h':h},open(O+'/dem.json','w'))
def ele(lo,la):
    x=(lo-B[0])/(B[2]-B[0])*w-.5;y=(B[3]-la)/(B[3]-B[1])*h-.5;i,j=int(x),int(y);u,v=x-i,y-j
    return G[j,i]*(1-u)*(1-v)+G[j,i+1]*u*(1-v)+G[j+1,i]*(1-u)*v+G[j+1,i+1]*u*v
# --- route
R=J('route.json');P=[R[0]]
for a,b in zip(R,R[1:]):
    n=max(1,math.ceil(m(a,b)/15))
    P+=[[a[0]+(b[0]-a[0])*i/n,a[1]+(b[1]-a[1])*i/n] for i in range(1,n+1)]
D=[0]
for a,b in zip(P,P[1:]):D.append(D[-1]+m(a,b))
E0=np.array([ele(*p) for p in P]);D=np.array(D)
E=np.array([np.average(E0,weights=np.exp(-((D-d)/25)**2)) for d in D])   # the trail doesn't follow every 5 m bump
up=dn=0;ref=E[0]
for e in E:
    if e-ref>4:up+=e-ref;ref=e
    elif ref-e>4:dn+=ref-e;ref=e
route={'name':'Cahorros de Monachil','km':round(D[-1]/1000,2),'up':round(up),'down':round(dn),'min':round(E.min()),'max':round(E.max()),
 'pts':[[round(p[0],6),round(p[1],6),round(float(e),1),round(float(d))] for p,e,d in zip(P,E,D)]}
json.dump(route,open(O+'/route.json','w'),separators=(',',':'));print({k:v for k,v in route.items() if k!='pts'},len(P),'southmost',min(P,key=lambda p:p[1]))
top=P[int(E.argmax())]
def near(lo,la):
    d=[m((lo,la),p) for p in P];i=int(np.argmin(d));return d[i],D[i]
# --- vector map
def rdp(p,e):
    if len(p)<3:return p
    a,b=p[0],p[-1];L=math.hypot(b[0]-a[0],b[1]-a[1]) or 1e-12
    q=[abs((b[0]-a[0])*(a[1]-c[1])-(a[0]-c[0])*(b[1]-a[1]))/L if L>1e-9 else math.hypot(c[0]-a[0],c[1]-a[1]) for c in p]
    i=max(range(len(p)),key=lambda i:q[i])
    return rdp(p[:i+1],e)[:-1]+rdp(p[i:],e) if q[i]>e else [a,b]
rnd=lambda g:[[round(x,5),round(y,5)] for x,y in g]
F=[];els=J('osm/all.json')['elements'];poi=[];seen=set()
ROAD={'path':'path','footway':'path','bridleway':'path','cycleway':'path','steps':'steps','track':'track'}
def add(k,g,t,poly=False):
    pr={'k':k};n=t.get('name')
    if n:pr['n']=n
    if t.get('sac_scale') and t['sac_scale']!='hiking':pr['d']=1
    if t.get('bridge'):pr['b']=1
    g=rnd(g if poly else rdp(g,.00001));F.append({'type':'Feature','properties':pr,'geometry':{'type':'Polygon','coordinates':[g]} if poly else {'type':'LineString','coordinates':g}})
for e in els:
    if e['type']!='way' or len(e.get('geometry',[]))<2:continue
    t=e.get('tags',{});g=[(q['lon'],q['lat']) for q in e['geometry']];closed=g[0]==g[-1] and len(g)>3
    if t.get('highway'):add(ROAD.get(t['highway'],'road'),g,t)
    elif t.get('waterway') and t.get('tunnel') is None:
        k={'river':'river','stream':'stream','canal':'canal','ditch':'canal','pressurised':'canal','drain':'canal'}.get(t['waterway'])
        if k:add(k,g,t)
    elif t.get('building') and closed:add('house',g,t,True)
    elif t.get('leisure')=='swimming_pool' and closed:add('pool',g,t,True)
    elif t.get('natural')=='water' and closed:add('water',g,t,True)
    elif t.get('natural')=='cliff':add('cliff',g,t)
    elif t.get('natural') in('wood','scrub','heath','grassland','bare_rock','scree') and closed:add({'bare_rock':'rock','scree':'rock'}.get(t['natural'],'wood' if t['natural']=='wood' else 'scrub'),g,t,True)
    elif t.get('landuse') in('forest','orchard','farmland','meadow') and closed:add('wood' if t['landuse']=='forest' else 'field',g,t,True)
    elif t.get('power')=='line':add('power',g,t)
    elif t.get('historic')=='threshing_floor' and closed:add('era',g,t,True)
json.dump({'type':'FeatureCollection','features':F},open(O+'/map.json','w'),separators=(',',':'),ensure_ascii=False)
# --- contours, 20 m (100 m thicker)
xs=B[0]+(np.arange(w)+.5)*(B[2]-B[0])/w;ys=B[3]-(np.arange(h)+.5)*(B[3]-B[1])/h
g2=np.pad(G,2,mode='edge');ker=[1,4,6,4,1];sm=sum(k*g2[2:-2,i:i+w] for i,k in enumerate(ker))/16;g3=np.pad(sm,((2,2),(0,0)),mode='edge');sm=sum(k*g3[i:i+h] for i,k in enumerate(ker))/16
cg=contour_generator(xs,ys,sm);CF=[]
for z in range(740,1840,20):
    for l in cg.lines(z):
        if len(l)<12:continue
        l=l.tolist()
        half=len(l)//2;s=(rdp(l[:half+1],.00002)[:-1]+rdp(l[half:],.00002))
        CF.append({'type':'Feature','properties':{'e':z,'i':int(z%100==0)},'geometry':{'type':'LineString','coordinates':rnd(s)}})
json.dump({'type':'FeatureCollection','features':CF},open(O+'/contours.json','w'),separators=(',',':'))
# --- places
for (i,c,la,lo,n,x,im,st) in C:
    if i=='virsus':lo,la=round(top[0],5),round(top[1],5)
    d,k=near(lo,la)
    if st and d>25:   # a find must be reachable from the trail
        q=min(P,key=lambda q:m((lo,la),q));lo,la=round(q[0],5),round(q[1],5);d=0
    poi.append({'id':i,'c':c,'p':[lo,la],'n':n,'x':x,**({'im':im} if im else {}),**({'s':1} if st else {}),'r':round(d),'km':round(k/1000,2)})
def cat(t):
    g=t.get
    if g('natural')=='cave_entrance':return'cave'
    if g('natural')=='peak':return'peak'
    if g('natural')=='saddle':return'saddle'
    if g('natural')=='spring':return'spring'
    if g('natural')=='tree':return'tree'
    if g('waterway')=='waterfall':return'fall'
    if g('waterway')=='weir':return'weir'
    if g('ford'):return'ford'
    if g('tourism')=='viewpoint':return'view'
    if g('historic')=='threshing_floor':return'era'
    if g('historic')in('ruins','archaeological_site','tomb')or(g('ruins')=='yes')or g('building')=='ruins':return'ruin'
    if g('historic')or g('man_made')=='cross'or g('tourism')in('attraction','gallery','artwork'):return'sight'
    if g('amenity')in('drinking_water','fountain','watering_place','water_point'):return'water'
    if g('sport')=='climbing':return'climb'
    if g('man_made')=='beehive':return'bee'
    if g('power')=='tower':return'power'
    if g('power')=='plant':return'hydro'
    if g('amenity')in('restaurant','cafe','bar','pub','fast_food'):return'food'
    if g('amenity')in('pharmacy','doctors')or'Emergencias'in g('name',''):return'help'
    if g('shop')and g('name'):return'shop'
    if g('tourism')=='information'or g('highway')=='trailhead':return'info'
    if g('tourism')in('hotel','guest_house','apartment','camp_site','wilderness_hut'):return'sleep'
    if g('tourism')=='picnic_site'or g('leisure')=='picnic_table'or g('amenity')=='bench':return'picnic'
    if g('leisure')=='playground':return'play'
    if g('highway')=='bus_stop':return'bus'
    if g('amenity')=='parking':return'parking'
    if g('barrier')in('gate','hampshire_gate'):return'gate'
    if g('place')in('isolated_dwelling',)or('Cortijo'in g('name','')and not g('highway')):return'farm'
    if g('place')in('village','neighbourhood','hamlet'):return'village'
    if g('place')=='locality':return'place'
    if g('bridge')and g('highway')in('path','footway'):return'bridge'
curated=[(p['c'],p['p']) for p in poi]
for e in els:
    t=e.get('tags',{});c=cat(t)
    if not c:continue
    if e['type']=='node':q=(e['lon'],e['lat'])
    else:
        g=e.get('geometry',[]);q=(sum(a['lon'] for a in g)/len(g),sum(a['lat'] for a in g)/len(g)) if g[0]==g[-1] else (g[len(g)//2]['lon'],g[len(g)//2]['lat'])
    if not(B[0]<q[0]<B[2] and B[1]<q[1]<B[3]):continue
    if any(m(q,p)<(14 if c in('power','gate') else 25) and (c==k or k in('climb','hydro','bridge','info')and c==k) for k,p in curated):continue
    key=(c,t.get('name',''),round(q[0]*4000),round(q[1]*4000))
    if key in seen:continue
    seen.add(key);d,k=near(*q);o={'id':e['type'][0]+str(e['id']),'c':c,'p':[round(q[0],5),round(q[1],5)],'r':round(d)}
    if d<150:o['km']=round(k/1000,2)
    if t.get('name'):o['n']=t['name']
    if t.get('ele'):o['e']=t['ele']
    elif c in('peak','cave','spring','view'):o['e']=str(round(ele(*q)))
    if t.get('opening_hours'):o['h']=t['opening_hours']
    poi.append(o)
# --- photos
UA={'User-Agent':'hike-map-builder'};strip=lambda s:re.sub('<[^>]+>','',s or '').strip()[:60]
IM={'village':'Cuestas de Monachil','gorge':'Лос Кахоррос','bridge2':'Hängebrücke','bridge':'Подвесной мост','cave':'Höhle von Los','meadow':'Живописная','granada':'Вид на Гранаду','encina':'Cerro de la encina'}
todo=[];credits={}
pg={}
for f in glob.glob(W+'/com[1-9].json'):pg.update(json.load(open(f)).get('query',{}).get('pages',{}))
for k,s in IM.items():
    for p in pg.values():
        if p['title'][5:].startswith(s):
            i=p['imageinfo'][0];x=i['extmetadata'];todo.append((k,i['thumburl']));credits[k]=f"{strip(x.get('Artist',{}).get('value'))} · {x['LicenseShortName']['value']}";break
    else:print('no photo',k)
tx={}
for f in('inat.json','inat_w.json'):
    for r in J(f)['results']:tx.setdefault(r['taxon']['name'],r['taxon'])
ib=tx['Capra pyrenaica']['default_photo'];todo.append(('ibex',ib['medium_url']));credits['ibex']=strip(ib['attribution'].replace('(c) ','© ').split(', some')[0])+' · '+ib['license_code'].upper()
def dl(a):
    k,u=a
    if os.path.exists(f'{O}/img/{k}.jpg'):return
    for n in range(4):
        try:
            im=Image.open(io.BytesIO(urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=30).read())).convert('RGB');im.thumbnail((560,560));im.save(f'{O}/img/{k}.jpg',quality=74);return
        except Exception as x:
            err=x;import time;time.sleep(2+3*n)
    print('photo failed',k,err)
with ThreadPoolExecutor(3) as ex:list(ex.map(dl,todo))
# where others saw animals and plants: only kinds that have a card (build_nature.py runs first)
ob=[];ids={o['sci']:o for o in json.load(open(O+'/nature.json'))['items'] if o.get('sci')}
for o in J('inat_obs.json')['results']:
    t=o.get('taxon') or {};n=t.get('name','')
    k=ids.get(n) or next((v for s,v in ids.items() if n.startswith(s)),None)
    if k and o.get('geojson') and (o.get('positional_accuracy') or 0)<200 and not o.get('obscured'):
        ob.append([k['id'],*[round(c,5) for c in o['geojson']['coordinates']]])
json.dump({'cats':{k:{'e':v[0],'n':v[1],'x':v[2]} for k,v in K.items()},'pois':poi,'seen':ob,'credits':credits},open(O+'/places.json','w'),ensure_ascii=False,separators=(',',':'))
from collections import Counter
print(len(poi),Counter(p['c'] for p in poi).most_common(),'stars',sum(1 for p in poi if p.get('s')),'seen',len(ob),'features',len(F),'contours',len(CF))
