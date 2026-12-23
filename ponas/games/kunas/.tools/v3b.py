import glob,os,json,re,numpy as np,conv1
from concurrent.futures import ProcessPoolExecutor
nm=dict(l.rstrip('\n').split('\t')[:2] for l in open('v3.txt') if '\t' in l)
if __name__=='__main__':
  need={}
  F={os.path.basename(p)[:-4]:p for p in glob.glob('v3/**/*.obj',recursive=True)}
  for k,p in F.items():
    n=nm.get(k,'')
    if re.search(r'lobe of (right |left )?lung|rectus abd|occipitofront|frontalis|masseter|orbicular|temporal|zygomatic(us)?|buccin|levator lab|depressor|risor|nasalis|mentalis|procerus|platysma|stomach|^skin',n,re.I) and not re.search('bone|arter|vein|lobe of brain|gyrus|sulc',n): need[k]=n
  with ProcessPoolExecutor() as e:list(e.map(conv1.one,[('v3_'+k,F[k]) for k in need],chunksize=4))
  json.dump(need,open('v3need.json','w'))
  for k,n in need.items():
    b=open(f'bin/v3_{k}.bin','rb').read();N=np.frombuffer(b,np.uint32,1)[0];v=np.frombuffer(b,np.float32,N*3,8).reshape(-1,3);print(k,n,v.min(0).round(),v.max(0).round())
