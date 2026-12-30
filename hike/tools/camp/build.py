import json,math,re,numpy as np,cv2,os
from fit import *
from scipy.interpolate import RBFInterpolator as R
OUT='/home/user/mappal/public/hike/data/camp'; os.makedirs(OUT+'/nat',exist_ok=True)
Z=19;X0,Y0=256387,204537; cx,cy=json.load(open('crop.json')); cx,cy=int(cx),int(cy); n=2**Z
i=[j for j,k in enumerate(K) if k not in ('l1','l2','l3')]; f=R(A[i],B[i],kernel='thin_plate_spline',smoothing=20)
def ll(px):
    x=(px[:,0]+cx)/256+X0; y=(px[:,1]+cy)/256+Y0
    return np.c_[x/n*360-180,np.degrees(np.arctan(np.sinh(math.pi*(1-2*y/n))))].round(6)
def P2(p): return ll(f(np.array(p,float)))
pit=[o for o in json.load(open('pitch.json')) if not (o['a']<1500 and (min(q[0] for q in o['p'])>1030 and min(q[1] for q in o['p'])<700)) and min(q[1] for q in o['p'])<1430 and not (o['k']=='y' and o['a']>900 and all(915<q[0]<960 and 1000<q[1]<1060 for q in o['p']))]
flat=[q for o in pit for q in o['p']]; L=P2(flat); out=[];j=0
for o in pit: m=len(o['p']); r=L[j:j+m].tolist(); j+=m; out.append([o['k'],r])
nums=[]
for t,s,x,y in json.load(open('ocr.json')):
    if not re.fullmatch(r'\d{1,3}',t) or y<280: continue
    if any(a[0]==t and math.hypot(a[1]-x,a[2]-y)<14 for a in nums): continue
    if max(cv2.pointPolygonTest(np.array(o['p'],'f4'),(x,y),True) for o in pit)<-7: continue
    nums.append([t,x,y])
# a cut piece of a longer number read at the edge of a window
nums=[a for a in nums if not any(b is not a and len(b[0])>len(a[0]) and a[0] in b[0] and math.hypot(a[1]-b[1],a[2]-b[2])<11 for b in nums)]
print('numbers',len(nums),'pitches',len(pit)); q=P2([a[1:] for a in nums]); N=[[a[0],*p] for a,p in zip(nums,q.tolist())]
E=json.load(open('osmapi.json'))['elements']; ND={e['id']:(e['lon'],e['lat']) for e in E if e['type']=='node'}; W={e['id']:e for e in E if e['type']=='way'}
ring=[list(p) for p in json.load(open('bound.json'))]; poly=np.array([[(a+3.95)*89000,(b-36.74)*111000] for a,b in ring],'f4')
inside=lambda a,b:cv2.pointPolygonTest(poly,((a+3.95)*89000,(b-36.74)*111000),False)>0
blds=[]
for e in W.values():
    t=e.get('tags',{}); g=[ND[k] for k in e['nodes'] if k in ND]
    if 'building' in t and all(inside(*p) for p in g): blds.append(g)
pool=[[ND[k] for k in W[546834709]['nodes']]]
POI=[
('in','gate','🚪','ĮĖJIMAS',(938,1306),'Čia įvažiuoja ir įeina svečiai. Už vartų – gatvė su mašinomis. Vienas neik!'),
('out','gate','🚪','IŠĖJIMAS',(880,1306),'Čia išvažiuoja mašinos. Vienas pro vartus neik!'),
('em1','exit','🏃','Atsarginis išėjimas',(258,668),'Jei gaisras ar kita bėda, čia galima greitai išeiti. Šiaip pro čia nevaikštom.'),
('em2','exit','🏃','Atsarginis išėjimas',(508,1387),'Jei gaisras ar kita bėda, čia galima greitai išeiti. Šiaip pro čia nevaikštom.'),
('em3','exit','🏃','Atsarginis išėjimas',(260,1470),'Jei gaisras ar kita bėda, čia galima greitai išeiti. Šiaip pro čia nevaikštom.'),
('rec','info','ℹ️','Registratūra',(887,1268),'Čia dirba stovyklos žmonės. Pasiklydai? Ateik čia ir pasakyk savo vardą.'),
('play','fun','🛝','Žaidimų aikštelė',(622,552),'Čiuožyklos ir sūpynės! Pasakyk tėvams, kad eini čia.'),
('ping','fun','🏓','Stalo tenisas',(637,473),'Reikia dviejų rakečių ir kamuoliuko. Kas laimės?'),
('boule','fun','🎳','Petankė',(592,497),'Žaidimas su sunkiais metaliniais kamuoliais. Mesk kuo arčiau mažojo kamuoliuko!'),
('fit','fun','💪','Mankštos aikštelė',(938,1032),'Treniruokliai lauke. Pabandyk ir tu!'),
('pool','pool','🏊','Baseinas',(367,722),'Veikia tik vasarą. Prie vandens – tik su suaugusiu!'),
('beachbar','food','🌴','Baras prie baseino',(452,768),'Vasarą čia parduoda gėrimus ir ledus.'),
('rest','food','🍴','Restoranas',(772,1282),'Čia galima pavalgyti.'),
('shop','food','🛒','Parduotuvė',(814,1277),'Čia perka duoną, pieną ir ledus.'),
('social','info','👥','Bendra salė',(420,673),'Čia žmonės susitinka ir žaidžia, kai lyja.'),
('wc1','wc','🚻','Tualetas ir dušai',(540,540),''),('wc2','wc','🚻','Tualetas ir dušai',(810,647),''),('wc3','wc','🚻','Tualetas ir dušai',(805,975),''),('wc4','wc','🚻','Tualetas ir dušai',(462,1076),''),('wc5','wc','🚻','Tualetas prie baseino',(312,685),''),('wc6','wc','🚻','Tualetas prie vartų',(950,1250),''),
('tap1','water','🚰','Vandens čiaupas',(571,565),''),('tap2','water','🚰','Vandens čiaupas',(757,660),''),('tap3','water','🚰','Vandens čiaupas',(838,667),''),('tap4','water','🚰','Vandens čiaupas',(508,848),''),('tap5','water','🚰','Vandens čiaupas',(546,893),''),('tap6','water','🚰','Vandens čiaupas',(845,982),''),('tap7','water','🚰','Vandens čiaupas',(497,1090),''),
('bbq1','food','🍖','Kepsninė',(757,600),'Karšta! Tik su suaugusiu.'),('bbq2','food','🍖','Kepsninė',(870,1032),'Karšta! Tik su suaugusiu.'),
('wash1','info','🧺','Skalbykla',(327,1142),'Čia skalbia ir džiovina drabužius.'),('wash2','info','🧺','Skalbykla',(882,1247),'Čia skalbia ir džiovina drabužius.'),
('bin1','info','♻️','Rūšiavimas',(597,752),'Stiklas, popierius, plastikas – kiekvienam savo dėžė.'),('bin2','info','♻️','Rūšiavimas',(305,1168),'Stiklas, popierius, plastikas – kiekvienam savo dėžė.'),
('dog','info','🐶','Šunų prausykla',(348,627),'Vonia šunims! Ar pavyks pamatyti šlapią šunį?'),('car','info','🚿','Mašinų plovykla',(522,458),'Saugokis mašinų.'),
('park','info','🅿️','Stovėjimo aikštelė',(447,603),'Virš mašinų – stogas, kuris iš saulės gamina elektrą. Saugokis mašinų.'),
('drain','info','🚐','Kemperių stotelė',(886,1221),'Čia kemperiai išpila nešvarų ir prisipila švaraus vandens.'),
('med','info','➕','Pirmoji pagalba',(957,1226),'Susižeidei? Čia yra vaistinėlė.')]
TXT={'wc':'Prisimink, kur jis. Pravers!','water':'Švarus geriamas vanduo. Prisipildyk gertuvę.'}
p=P2([x[4] for x in POI]).tolist()
pois=[dict(id=a,k=k,e=e,n=nm,p=q,x=t or TXT[k]) for (a,k,e,nm,_,t),q in zip(POI,p)]
# aerial photo, cut round the campsite, for an image source (corners in lon/lat)
sat=cv2.imread('sat.png'); m=60; H,Wd=1143,1372; x0,y0=cx-m,cy-m; x1,y1=min(sat.shape[1],cx+Wd+m),min(sat.shape[0],cy+H+m)
cv2.imwrite(OUT+'/sat.jpg',sat[y0:y1,x0:x1],[cv2.IMWRITE_JPEG_QUALITY,72])
c=ll(np.array([[x0-cx,y0-cy],[x1-cx,y0-cy],[x1-cx,y1-cy],[x0-cx,y1-cy]],float)).tolist()
r=lambda g:[[round(a,6),round(b,6)] for a,b in g]
d=dict(id='elpino',name='Camping El Pino',bearing=47,ring=r(ring),pitches=out,nums=N,blds=[r(g) for g in blds],pool=[r(g) for g in pool],pois=pois,sat=c)
json.dump(d,open(OUT+'/camp.json','w'),ensure_ascii=False,separators=(',',':'))
print(os.path.getsize(OUT+'/camp.json')//1024,'KB',os.path.getsize(OUT+'/sat.jpg')//1024,'KB sat; bld',len(blds)); print(c)
print('pois outside:',[q['id'] for q in pois if not inside(*q['p'])])
# check picture: everything over the aerial, upright
M=np.load('M.npy'); im=cv2.imread('rot.jpg')
def scr(lo,la): x=((lo+180)/360*n-X0)*256-cx; y=((1-math.asinh(math.tan(math.radians(la)))/math.pi)/2*n-Y0)*256-cy; return tuple((M@np.array([x,y,1])).astype(int).tolist())
for k,g in out: cv2.polylines(im,[np.array([scr(*q) for q in g])],True,{'y':(0,255,255),'b':(0,90,255),'m':(80,170,255)}[k],1)
for t,a,b in N: x,y=scr(a,b); cv2.putText(im,t,(x-9,y+4),0,.36,(255,255,255),1,cv2.LINE_AA)
for q in pois: x,y=scr(*q['p']); cv2.circle(im,(x,y),7,(255,0,255),-1); cv2.putText(im,q['id'],(x+8,y+4),0,.45,(255,120,255),1,cv2.LINE_AA)
cv2.polylines(im,[np.array([scr(*q) for q in ring])],True,(0,0,255),2); cv2.circle(im,scr(-3.948265,36.739995),9,(0,255,0),3); cv2.imwrite('chk.jpg',im)
