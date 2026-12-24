import json
from concurrent.futures import ThreadPoolExecutor
from ds import ask
d=json.load(open('channels.json')); P=d['pick']; T=d['topics']
S='You are a strict editor of a list of English YouTube channels for a curious technical adult who loves Veritasium, Mark Rober, Lex Fridman and Practical Engineering. Topics: '+', '.join(T)+'. DROP: news outlets and TV networks, company advertising, not mainly English, gadget unboxing and lifestyle, get-rich and hustle content, partisan politics, clip or second channels, pseudoscience. FIX the topic when wrong. Answer JSON {"drop":[numbers],"topic":[[number,"topic"]]}'
def f(i): return ask(S,'\n'.join(f"{i+j}. @{p[0]} ({p[1]}) - {T[p[2]]}" for j,p in enumerate(P[i:i+100])))[0]
drop=set(); fix={}
with ThreadPoolExecutor(5) as ex:
    for r in ex.map(f,range(0,len(P),100)):
        drop|={x for x in r.get('drop',[]) if isinstance(x,int)}; fix.update({x[0]:x[1] for x in r.get('topic',[]) if x[1] in T})
for i,t in fix.items(): P[i][2]=T.index(t)
print('dropped',len(drop),[P[i][0] for i in sorted(drop) if i<len(P)][:60]); d['pick']=sorted([p for i,p in enumerate(P) if i not in drop],key=lambda p:(p[2],-p[3],-p[4]))
from collections import Counter; print(len(d['pick']),Counter(T[p[2]] for p in d['pick']))
json.dump(d,open('/home/user/android-apps/dock/home/app/src/main/assets/home/channels.json','w'),ensure_ascii=False,separators=(',',':'))
