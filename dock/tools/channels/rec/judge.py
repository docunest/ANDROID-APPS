"""DeepSeek sorts the recommended channels by topic and quality, from what is known about each. Goes on where it stopped."""
import json,os,sys,time
from concurrent.futures import ThreadPoolExecutor
sys.path.insert(0,'..'); from ds import ask
C=json.load(open('comb.json')); K=sorted(C); P='judge.json'; D=json.load(open(P)) if os.path.exists(P) else {}
T='ai tech science space math engineering build history mind business'.split()
S='''You pick YouTube channels for a curious technical adult who loves Veritasium, Practical Engineering, Stuff Made Here, Colin Furze, 3Blue1Brown and Lex Fridman. Each numbered line is a channel with what is known about it (titles are videos Hacker News readers voted up; "lists" are blog lists it appears in).
KEEP a channel only if it is mainly ENGLISH, made by real people or institutions, and makes informative or well-crafted videos or long talks in one topic: ai (AI, machine learning), tech (software, computers, hardware, conference talks), science (physics, chemistry, biology, medicine, nature explained), space, math, engineering (how things work, infrastructure, vehicles, aviation, energy, manufacturing), build (makers, inventions, workshops, wood, metal, restoration, electronics projects, homes, boats, campers), history (history, geography, archaeology), mind (thoughtful interviews, psychology, philosophy, ideas), business (economics, startups, companies explained).
LEAVE OUT: news outlets and TV, company advertising and product channels, music, gaming, comedy, sport, vlogs, beauty, party politics, religion, conspiracy and pseudoscience, get-rich, exam cramming and tutorials in other languages, kids' cartoons, AI-generated or faceless content farms, clip channels, private people with one viral clip, and anything you can't judge.
quality: 3 = excellent, original, people would thank you for it; 2 = good; 1 = fine but ordinary.
Answer JSON {"keep":[[number,"topic",quality]]}'''
def line(j,h):
    o=C[h]; e=[]
    if o['t']: e.append('videos: '+' / '.join(t[:70] for t in o['t'][:2]))
    if o['feed']: e.append('lists: '+', '.join(o['feed'][:3]))
    if o.get('d'): e.append(o['d'][:70])
    if o.get('tip') and not e: e.append('topic '+o['tip'])
    return f"{j}. {o['n'][:50]} (@{o['h']}"+(f", since {o['since']}" if o['since'] else '')+') '+'; '.join(e)
def f(i):
    if time.time()>end: return i,None
    r,u=ask(S,'\n'.join(line(i+j,h) for j,h in enumerate(K[i:i+80]))); return i,r
end=time.time()+float(os.environ.get('SECS','70'))
with ThreadPoolExecutor(20) as ex:
    for i,r in ex.map(f,[i for i in range(0,len(K),80) if str(i) not in D]):
        if r and isinstance(r.get('keep'),list): D[str(i)]=[[K[x[0]],x[1],x[2]] for x in r['keep'] if isinstance(x,list) and len(x)==3 and isinstance(x[0],int) and i<=x[0]<min(i+80,len(K)) and x[1] in T and x[2] in (1,2,3)]
json.dump(D,open(P,'w'))
from collections import Counter
k=[(C[h],t,q) for v in D.values() for h,t,q in v]; print(len(D),'of',-(-len(K)//80),'batches; kept',len(k),Counter(q for *_,q in k)); print(Counter(t for _,t,_ in k)); print(Counter((min(o['src'],3),q) for o,_,q in k))
only=[o for o,_,_ in k if o['src']==1]; print('single source:',Counter('hn' if o['hn'] else 'feedspot' if o['feed'] else 'blog' if o['blogs'] else 'named' for o in only))
