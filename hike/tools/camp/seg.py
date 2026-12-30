import cv2,numpy as np,json
im=cv2.imread('plan.png'); im=cv2.resize(im,None,fx=2,fy=2,interpolation=cv2.INTER_CUBIC); hsv=cv2.cvtColor(im,cv2.COLOR_BGR2HSV); h,s,v=cv2.split(hsv)
yel=((h>=20)&(h<=33)&(s>50)&(v>205)); big=((h>=6)&(h<=14)&(s>165)&(v>175)); med=((h>=6)&(h<=17)&(s>70)&(s<=165)&(v>205))
S=2.4; out=[]
ln=cv2.cvtColor(im,cv2.COLOR_BGR2GRAY)
for kind,m in (('y',yel),('b',big),('m',med)):
    m=m.astype('uint8'); m[:, :]=m
    # below the legend only
    m[:int(265*S)]=0; m[:int(790*S),:int(445*S)]=np.where(np.arange(int(445*S))[None]<int(195*S),0,m[:int(790*S),:int(445*S)]); 
    m=cv2.erode(m,np.ones((3,3),'uint8'))
    n,lab,st,c=cv2.connectedComponentsWithStats(m,connectivity=4)
    for i in range(1,n):
        a=st[i,4]
        if a<700 or a>400000: continue
        q=(lab==i)[st[i,1]:st[i,1]+st[i,3],st[i,0]:st[i,0]+st[i,2]].astype('uint8'); q=cv2.copyMakeBorder(q,20,20,20,20,cv2.BORDER_CONSTANT); q=cv2.morphologyEx(q,cv2.MORPH_CLOSE,np.ones((13,13),'uint8')); q=cv2.dilate(q,np.ones((3,3),'uint8'))
        cs,_=cv2.findContours(q,cv2.RETR_EXTERNAL,cv2.CHAIN_APPROX_SIMPLE); k=max(cs,key=cv2.contourArea); k=cv2.approxPolyDP(k,5,True)[:,0]+[st[i,0]-20,st[i,1]-20]
        if len(k)>=3: out.append(dict(k=kind,p=(k/S).round(1).tolist(),a=int(a)))
json.dump(out,open('pitch.json','w')); print(len(out),{k:sum(o['k']==k for o in out) for k in 'ybm'})
d=np.full_like(im,255)
for o in out: cv2.fillPoly(d,[(np.array(o['p'])*S).astype(int)],{'y':(150,240,250),'b':(30,110,220),'m':(130,180,240)}[o['k']]); cv2.polylines(d,[(np.array(o['p'])*S).astype(int)],True,(60,60,60),2)
cv2.imwrite('seg.png',cv2.resize(d,(1140,1600),interpolation=cv2.INTER_AREA))
