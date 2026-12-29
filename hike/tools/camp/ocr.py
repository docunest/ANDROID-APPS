import cv2,json
from rapidocr_onnxruntime import RapidOCR
e=RapidOCR(); im=cv2.imread('plan23-1.png'); f=1622/1140; im=cv2.resize(im,(1622*2,2296*2),interpolation=cv2.INTER_CUBIC); res=[]
print(im.shape)
T=900
for y in range(700,4400,600):
    for x in range(150,3100,600):
        r,_=e(im[y:y+T,x:x+T],text_score=.4)
        for b,t,s in r or []: res.append((t,float(s),x+sum(p[0] for p in b)/4,y+sum(p[1] for p in b)/4))
json.dump([(t,s,x/2/f,y/2/f) for t,s,x,y in res],open('ocr.json','w')); print(len(res),[r[0] for r in res][:80])
