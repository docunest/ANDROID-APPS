import sqlite3,math,json,urllib.request,concurrent.futures as cf,time,sys
def tx(lo,z):return int((lo+180)/360*2**z)
def ty(la,z):r=math.radians(la);return int((1-math.asinh(math.tan(r))/math.pi)/2*2**z)
SP=(-9.6,35.9,4.4,43.9);RG=(-4.15,36.68,-3.2,37.3);HW=(-3.62,37.07,-3.42,37.18);HK=(-3.565,37.105,-3.465,37.155)
R=json.load(open('route.json'))
P=[('topo',SP,5,10),('topo',RG,11,14),('topo',HW,15,16),('topo',HK,17,17),('sat',SP,5,9),('sat',RG,10,13),('sat',HW,14,16),('sat',HK,17,17),('dem',RG,8,11),('dem',HW,12,14)]
U={'topo':'https://www.ign.es/wmts/mapa-raster?layer=MTN&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0&Format=image/jpeg&TileMatrix={z}&TileCol={x}&TileRow={y}',
'sat':'https://www.ign.es/wmts/pnoa-ma?layer=OI.OrthoimageCoverage&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0&Format=image/jpeg&TileMatrix={z}&TileCol={x}&TileRow={y}',
'dem':'https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png'}
J=set()
for l,b,a,c in P:
  for z in range(a,c+1):
    for x in range(tx(b[0],z),tx(b[2],z)+1):
      for y in range(ty(b[3],z),ty(b[1],z)+1):J.add((l,z,x,y))
for lo,la in R:
  for dx in(-.0035,0,.0035):
    for dy in(-.0028,0,.0028):J.add(('sat',18,tx(lo+dx,18),ty(la+dy,18)))
db=sqlite3.connect('pack.db');db.execute('create table if not exists tiles(l text,z int,x int,y int,d blob,primary key(l,z,x,y)) without rowid')
have=set(db.execute('select l,z,x,y from tiles'));J=sorted(J-have,key=lambda j:-j[1]);print('todo',len(J),flush=True)
def get(j):
  l,z,x,y=j
  for i in range(4):
    try:
      with urllib.request.urlopen(urllib.request.Request(U[l].format(z=z,x=x,y=y),headers={'User-Agent':'offline-map-builder'}),timeout=25) as r:return j,r.read()
    except urllib.error.HTTPError as e:
      if e.code in(400,404):return j,b''
      time.sleep(1+2*i)
    except Exception:time.sleep(1+2*i)
  return j,None
n=f=b=0;t=time.time()
with cf.ThreadPoolExecutor(10) as ex:
  for j,d in ex.map(get,J):
    n+=1
    if d is None:f+=1
    elif d:b+=len(d);db.execute('insert or replace into tiles values(?,?,?,?,?)',(*j,d))
    if n%500==0:db.commit();print(n,'fail',f,'MB',b//10**6,int(time.time()-t),'s',flush=True)
db.commit();print('done',n,'fail',f,'MB',b/1e6)
