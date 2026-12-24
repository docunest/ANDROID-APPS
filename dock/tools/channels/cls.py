import json,sys
from concurrent.futures import ThreadPoolExecutor
from ds import ask
A=json.load(open('all.json')); T='ai tech science space math engineering build history mind business'.split()
S='''You sort YouTube channels for a curious, technical adult. For each numbered channel decide whether it is mainly ENGLISH-language and makes informative, human-made long videos or podcasts on one of: ai (AI, machine learning), tech (software, computers, gadgets explained), science (physics, chemistry, biology, medicine, nature explained), space, math, engineering (how things work, infrastructure, vehicles, aviation), build (makers, inventions, workshops, restoration, DIY, tiny houses, camper builds), history (history, geography, archaeology explained), mind (thoughtful interviews, psychology, philosophy, ideas), business (economics, startups explained).
Leave out: musicians, gaming, comedy, sport, beauty, vlogs, politics and party people, news channels, company advertising, kids' cartoons, religion, pseudoscience, and anything you don't recognise and can't judge from the description.
Answer JSON {"keep":[[number,"topic",quality 1-3]]} with only the ones to keep; quality 3 = excellent like Veritasium, 1 = fine.'''
def f(i):
    c=A[i:i+120]; r,u=ask(S,'\n'.join(f"{i+j}. {x['l']} (@{x['h']}, {x['subs']//1000}k): {x['d'][:90]}" for j,x in enumerate(c)))
    return i,r,u
import os
done=json.load(open('cls.json')) if os.path.exists('cls.json') else {}
todo=[i for i in range(0,len(A),120) if str(i) not in done]
with ThreadPoolExecutor(16) as ex:
    for i,r,u in ex.map(f,todo):
        if r and 'keep' in r: done[str(i)]=r['keep']
json.dump(done,open('cls.json','w'))
k=[(A[x[0]],x[1],x[2]) for v in done.values() for x in v if isinstance(x,list) and len(x)==3 and isinstance(x[0],int) and x[0]<len(A) and x[1] in T]
print(len(done),'of',len(range(0,len(A),120)),'batches; kept',len(k)); from collections import Counter; print(Counter(t for _,t,_ in k),Counter(q for *_,q in k)); print([x['h'] for x,_,q in k if q==3][:40])
