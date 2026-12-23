from cat import *
import numpy as np, json, re, sys
from concurrent.futures import ProcessPoolExecutor
# parts.json (which mesh files make each part) and tags.json (artery/vein/tooth colours) are final; this only converts meshes.
if __name__=='__main__':
  need=sorted({f for v in json.load(open('parts.json')).values() for f in v if not f.startswith('v3_')})
  os.makedirs('bin',exist_ok=True)
  with ProcessPoolExecutor() as ex: print(sum(ex.map(__import__('conv1').one,[(f,files[f]) for f in need],chunksize=8)),'triangles')
