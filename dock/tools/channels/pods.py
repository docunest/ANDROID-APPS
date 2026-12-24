import json,re
from concurrent.futures import ThreadPoolExecutor
from ds import ask
T='mind|the biggest English long-form interview podcasts on YouTube;ai|AI podcasts;tech|technology and software podcasts;science|science podcasts;space|space, astronomy and long space documentaries;history|history podcasts and documentary channels;business|startup and founder podcasts;business|business and economics podcasts;engineering|engineering documentary channels;engineering|factories, machines and transport documentary channels;build|makers with long full-build videos;build|workshop, restoration and engineering build channels with long videos;mind|psychology, philosophy and ideas podcasts;science|health and medicine podcasts by real doctors;history|geography, travel and nature documentaries;science|universities, institutes and public lecture series;tech|developer podcasts;build|house, cabin, boat and camper build channels;mind|British podcasts;mind|podcasts by journalists and writers'.split(';')
S='You know YouTube well. Name real, currently existing ENGLISH YouTube channels run by real people or institutions, with their exact @handle as you remember it. No AI-generated or faceless content farms. Answer JSON {"channels":[["handle","Channel name",quality 1-3]]}. Quality 3 = excellent.'
def f(a):
    t,d=a[0].split('|'); r,u=ask(S,f'Topic: {d}. Give 60 channels'+(', the best known first.' if a[1]==0 else ' that are good but less obvious, not the first ones that come to mind.')); return t,(r or {}).get('channels',[])
M=json.load(open('more.json')); n=len(M)
with ThreadPoolExecutor(16) as ex:
    for t,c in ex.map(f,[(x,k) for x in T for k in (0,1)]):
        for x in c:
            if isinstance(x,list) and len(x)>=2 and isinstance(x[0],str):
                h=x[0].strip().lstrip('@'); M.setdefault(h.lower(),dict(h=h,l=x[1],t=t,q=x[2] if len(x)>2 else 1,n=0))['n']+=1
json.dump(M,open('more.json','w'),ensure_ascii=False)
f_='/home/user/android-apps/dock/home/app/src/main/assets/home/channels.json'; d=json.load(open(f_)); ok=re.compile(r'^[\w.·-]{2,60}$')
k=set(d['known'].split())|{h for h in M if ok.match(h)}; d['known']=' '.join(sorted(k)); json.dump(d,open(f_,'w'),ensure_ascii=False,separators=(',',':'))
print(n,'->',len(M),'named; known',len(k)); print([h in M for h in 'thediaryofaceo restishistorypod lennyspodcast astrumspace coolworldspodcast sciencebeforesleep fd_engineering freedocumentary'.split()])
