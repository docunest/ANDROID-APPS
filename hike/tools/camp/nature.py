#!/usr/bin/env python3
"""What grows and lives in and round the campsite (Camping El Pino, Torrox Costa): data/camp/nature.json + data/camp/nat/<id>.jpg.
usage: nature.py WORK_DIR HIKE_DATA_DIR   Sightings and photos: iNaturalist, 4 km around (planted ones too)."""
import json,os,re,sys,urllib.request,importlib.util,time
from concurrent.futures import ThreadPoolExecutor
here=os.path.dirname(os.path.abspath(__file__))
spec=importlib.util.spec_from_file_location('bn',os.environ.get('BN',here+'/../build_nature.py')); bn=importlib.util.module_from_spec(spec); spec.loader.exec_module(bn)
# taxon | group | emoji | name | text | how likely here in winter, % | 1 = do not touch.   New ones only seen by the coast:
NEW="""
2969|bird|🕊️|Pietinis purplelis|Šviesiai pilkas balandis su juodu lankeliu ant kaklo. Kartoja: gu-gū-gu! Čia jų labai daug.|97|
19349|bird|🦜|Kalita (papūga)|Žalia papūga pilka krūtine! Labai triukšminga. Lizdus iš šakelių krauna palmėse ir pušyse.|88|
3017|bird|🐦|Uolinis karvelis|Paprastas miesto balandis. Kaklas blizga žaliai ir violetiniai. Vaikšto ir linkčioja galva.|85|
59202|bird|🐦|Geltonkojis kiras|Didelis baltas paukštis pilkais sparnais. Kojos ir snapas geltoni. Skraido nuo jūros.|88|
79521|tree|🌴|Vašingtonija|Labai aukšta palmė plonu kamienu. Seni lapai kabo žemyn kaip sijonas.|90|
53169|flower|🌼|Ožinis kiškiakopūstis|Ryškiai geltoni žiedai ir lapai kaip dobilo. Žydi žiemą! Naktį žiedai užsiveria.|82|
331107|bush|🌺|Spalvingoji bugenvilija|Laipiojantis krūmas, visas rožinis! Spalvoti čia ne žiedai, o plonyčiai lapeliai. Turi dyglių.|92|
1628098|bush|🌺|Kininė rožė|Didelis žiedas, o iš vidurio kyšo ilgas geltonas liežuvėlis. Kiekvienas žiedas žydi tik vieną dieną.|80|
64103|bush|🌵|Amerikinė agava|Milžiniški pilki lapai su dygliais. Pražysta tik kartą gyvenime! Galiukai aštrūs – neliesk.|75|1
71956|bush|🪴|Alavijas|Stori, sultingi lapai, viduje – skaidri drebutė. Žiemą išleidžia raudonus žiedus.|78|
49143|flower|🌺|Puošnioji strelicija|Žiedas panašus į paukščio galvą su oranžiniu kuodu! Todėl ją vadina rojaus paukščiu.|68|
370492|bush|🌸|Lantana|Viename žiedyne – kelios spalvos: geltona, oranžinė ir rožinė. Mėgsta drugeliai. Uogos NUODINGOS!|70|1
78631|bush|💠|Ausytasis švinažolis|Krūmas su šviesiai mėlynais žiedais. Žiedų apačia limpa prie drabužių. Pabandyk!|60|
129783|bush|🌴|Paprastasis cikas|Atrodo kaip maža palmė, bet nėra palmė. Tokie augalai augo dar dinozaurų laikais! NUODINGAS.|58|1
127890|tree|🌲|Aukštoji araukarija|Eglė, kurios šakos auga aukštais, kaip laiptai. Atkeliavo iš mažos salos Ramiajame vandenyne.|55|
77541|tree|🌳|Žakaranda|Lapai kaip plunksnos. Ant šakų ieškok plokščių medinių dėžučių – tai jos vaisiai. Vasarą žydi violetiniai.|52|
76949|tree|🌳|Japoninė lokva|Dideli raukšlėti lapai, apačia pūkuota. Žydi žiemą, o pavasarį noksta oranžiniai vaisiai.|55|
331124|tree|🍋|Citrinmedis|Citrinos iš pradžių žalios, o žiemą pagelsta. Patrink lapelį – irgi kvepia citrina.|70|
62911|tree|🍌|Bananas|Didžiulis lapas, vėjo suplėšytas į juosteles. Tai ne medis, o milžiniška žolė!|45|
77976|bush|🌺|Šepečiažiedis|Raudonas žiedas tikrai kaip šepetys buteliams plauti. Mėgsta bitės.|52|
349248|tree|🌳|Tuopalapis bambalis|Lapai panašūs į tuopos ir virpa vėjyje. Kamiene medis laiko vandenį – kaip butelyje!|42|
78592|bush|🌿|Kininė pitospora|Tankus krūmas blizgiais lapais, dažnai auga gyvatvorėse. Pavasarį žiedai kvepia apelsinais.|60|
58334|bush|🌼|Melsvalapis tabakas|Aukštas krūmas geltonais vamzdeliais vietoj žiedų. Lapai melsvi. NUODINGAS – neliesk.|42|1
56739|bush|🍁|Paprastasis ricinmedis|Lapai dideli, kaip žvaigždės. Vaisiai raudoni ir dygliuoti. Labai NUODINGAS – neliesk!|45|1
49322|flower|🌸|Valgomasis karpobrotas|Šliaužia žeme, lapai stori ir trikampiai, kaip pirštai. Žiedas didelis, rožinis arba geltonas.|50|
430581|flower|🌾|Šeriuotoji soruolė|Žolė su minkštomis rausvomis uodegėlėmis. Graži, bet plinta per greitai ir išstumia kitus augalus.|55|
34435|reptile|🦎|Turkinis gekonas|Mažas rausvas driežas dideliais akių vyzdžiais. Vakare prie lempų gaudo vabzdžius.|22|
32864|reptile|🦎|Paprastasis chameleonas|Keičia spalvą, o jo akys žiūri į skirtingas puses! Labai retas. Pamatei? Neliesk ir tyliai pakviesk mus.|4|1
24045|reptile|🐸|Viduržeminė medvarlė|Mažytė žalia varlė su lipniais pirštukais. Gali užlipti langu! Klausyk jos vakare po lietaus.|15|
141725|bug|🪲|Žalioji skydblakė|Žalia, kaip mažas skydas. Išsigandusi paleidžia blogą kvapą.|35|
357357|bug|🐝|Bitė dailidė|Didelė, juoda ir garsiai zvimbia. Kiaurymes savo lizdui graužia medyje. Žiūrėk iš toli.|30|1
119664|bug|🦋|Pelargoninis melsvys|Mažas rudas drugelis su uodegėlėmis ant sparnų. Jo vikšrai valgo balkonų pelargonijas.|22|
119608|bug|🐌|Baltoji sraigė|Balta sraigė su rudomis juostelėmis. Per karštį daug jų sukimba ant vieno stiebo.|50|
"""
# from the trail's own list: id -> how likely here
OLD={82722:93,57140:85,64261:72,60218:55,69936:55,636795:85,47563:78,64119:60,55882:55,78895:35,64017:60,12716:90,13858:95,13695:80,13000:78,9398:55,9236:60,14849:75,13094:60,203153:55,472766:45,3048:45,201192:35,117016:55,15282:50,33602:55,73921:40,47219:60,48548:45,49133:35,55610:40,118487:45,56083:50,125669:40,53905:15,132892:25,59260:35,55576:60}
THINGS={'t-kankorezis':98,'t-plunksna':75,'t-kiautas':60,'t-pedsakai':60}
def main(work,data):
    os.makedirs(work,exist_ok=True); old={x['id']:x for x in json.load(open(data+'/nature.json'))['items']}; groups=json.load(open(data+'/nature.json'))['groups']
    rows=list(bn.rows(NEW,7)); ids=[r[0] for r in rows]; taxa={}
    for k in range(0,len(ids),30):
        for t in bn.cached(f'{work}/t{k}-{sum(map(int,ids))}.json',bn.API+'taxa/'+','.join(ids[k:k+30])+'?locale=lt')['results']: taxa[t['id']]=t
    items=[]; jobs=[]
    for i,p in OLD.items():
        x=old.get('s%d'%i)
        if not x: print('not in the trail list',i); continue
        items.append({**x,'p':p})
    for i,p in THINGS.items(): items.append({**old[i],'p':p})
    for tid,g,e,n,x,p,d in rows:
        t=taxa[int(tid)]; ph=[t['default_photo']]+[q['photo'] for q in t['taxon_photos']]; ph=[q for q in ph if q and q.get('license_code')]; q=ph[PICK.get(tid,0)]
        lic=q['license_code'].upper().replace('CC-','CC '); who=re.sub(r'^\(c\)\s*|,\s*(some|no) rights reserved.*$','',q['attribution']).strip(); who=re.sub(r'^no rights reserved(, uploaded by )?','',who) or 'iNaturalist'
        it=dict(id='s'+tid,g=g,e=e,n=n,sci=t['name'],x=x,p=int(p),cr=f'{who}, {lic}',c=1)
        if d: it['d']=1
        items.append(it); jobs.append((it['id'],re.sub(r'/(square|small|medium)\.','/medium.',q['url'])))
    os.makedirs(data+'/camp/nat',exist_ok=True)
    def load(j): bn.save(bn.get(j[1]),f'{data}/camp/nat/{j[0]}.jpg')
    with ThreadPoolExecutor(5) as ex: list(ex.map(load,jobs))
    items.sort(key=lambda i:(-i['p'],i['n'])); assert len({i['id'] for i in items})==len(items)
    json.dump({'groups':[g for g in groups if any(i['g']==g['id'] for i in items)],'items':items},open(data+'/camp/nature.json','w'),ensure_ascii=False,separators=(',',':'))
    print(len(items),'items',len(jobs),'new;',{i['id']:taxa[int(i['id'][1:])].get('preferred_common_name') for i in items if i.get('c')}); print([i['n'] for i in items if len(i['x'])>140])
    from PIL import Image,ImageDraw
    s=Image.new('RGB',(9*170,4*190),'white'); dr=ImageDraw.Draw(s)
    for k,(i,_) in enumerate(jobs):
        im=Image.open(f'{data}/camp/nat/{i}.jpg'); im.thumbnail((166,166)); s.paste(im,(k%9*170,k//9*190+16)); dr.text((k%9*170,k//9*190),i+' '+taxa[int(i[1:])]['name'][:20],fill='red')
    s.save(work+'/sheet.jpg')
PICK={'331124':1,'49322':7,'62911':5,'349248':3,'56739':2,'64103':1}   # which photo of the species shows best what the text says
if __name__=='__main__': main(sys.argv[1],sys.argv[2])
