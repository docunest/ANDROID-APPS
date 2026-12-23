import numpy as np
def one(a):
  f,p=a; V=[];F=[]
  for l in open(p):
    if l[:2]=='v ':V.append(l.split()[1:4])
    elif l[:2]=='f ':
      i=[int(x.split('/')[0])-1 for x in l.split()[1:]]
      for k in range(1,len(i)-1):F.append((i[0],i[k],i[k+1]))
  V=np.array(V,np.float32);F=np.array(F,np.uint32)
  u,inv=np.unique(V.round(3),axis=0,return_inverse=True);inv=inv.reshape(-1)
  F=inv[F].astype(np.uint32);n=np.zeros_like(u)
  fn=np.cross(u[F[:,1]]-u[F[:,0]],u[F[:,2]]-u[F[:,0]])
  for k in range(3):np.add.at(n,F[:,k],fn)
  n/=np.linalg.norm(n,axis=1,keepdims=True)+1e-9
  open(f'bin/{f}.bin','wb').write(np.array([len(u),len(F)],np.uint32).tobytes()+u.astype(np.float32).tobytes()+n.astype(np.float32).tobytes()+F.tobytes())
  return len(F)
