#!/usr/bin/env python3
"""Nature index for the hike app: nature.json + nat/<id>.jpg.

usage: build_nature.py WORK_DIR OUT_DIR   (needs Pillow; re-runnable, WORK_DIR is a cache)

Sightings and photos: iNaturalist, 8 km around the trail. Photos of things: Wikimedia Commons.
Only Creative Commons / public domain photos are used; the credit goes into "cr".
"""
import hashlib, html, io, json, os, re, sys, time, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor
from PIL import Image, ImageDraw, ImageOps

UA = {"User-Agent": "nature-index/1.0"}
AREA = "lat=37.127&lng=-3.515&radius=8"
API = "https://api.inaturalist.org/v1/"

GROUPS = [("tree", "🌳", "Medžiai"), ("bush", "🌿", "Krūmai"), ("flower", "🌼", "Gėlės ir žolės"),
          ("bird", "🐦", "Paukščiai"), ("mammal", "🐐", "Žvėreliai"), ("reptile", "🐸", "Driežai ir varliagyviai"),
          ("bug", "🐞", "Vabalai ir drugeliai"), ("fungus", "🍄", "Grybai ir kerpės"), ("thing", "💎", "Akmenys ir radiniai")]

# taxon | group | emoji | name | text | p | d (1 = poisonous/stinging/don't touch)
LIVING = """
82946|tree|🌳|Akmeninis ąžuolas|Žalias net žiemą! Lapai maži, tamsūs ir kieti, kartais dygliuoti. Pavasarį jis nenumeta visų lapų iš karto.|98|
82722|tree|🌲|Alepinė pušis|Spygliai ploni ir minkšti, auga po du. Senus kankorėžius pušis laiko ant šakų daugybę metų.|92|
57140|tree|🌳|Alyvmedis|Lapai siauri: viršus žalias, apačia sidabrinė. Žiemą ant šakų būna juodų alyvuogių. Gali gyventi ilgiau nei 1000 metų!|95|
69936|tree|🌳|Migdolas|Žiemą be lapų, tamsia žieve, ant šakų dažnai lieka seni riešutai. Žydi labai anksti – kartais jau sausį.|90|
47565|tree|🌳|Juodoji tuopa|Aukštas, tiesus medis prie upės. Žiemą plikas – ieškok ant žemės širdelės formos lapų.|85|
47570|tree|🌳|Baltoji tuopa|Lapų apačia balta kaip sniegas, o žievė šviesi su tamsiais rombais. Mėgsta augti prie upės.|55|
773660|tree|🌳|Gluosnis|Auga prie pat vandens, šakelės plonos ir lanksčios. Iš gluosnių vytelių žmonės pina krepšius.|65|
60218|tree|🌳|Figmedis|Žiemą plikas, žievė pilka ir lygi, šakos storos. Lapai dideli, tarsi plaštaka su pirštais. Baltos sultys dirgina odą.|65|
58722|tree|🌲|Paprastoji pušis|Kamieno viršus oranžinis, spygliai trumpi ir susisukę. Tokios pačios pušys auga ir Lietuvoje!|28|
64261|tree|🌲|Kiparisas|Aukštas ir siauras, lyg žalia žvakė. Jo kankorėžiai apvalūs – panašūs į mažus futbolo kamuolius.|45|
636795|bush|🌿|Rozmarinas|Lapeliai siauri kaip spygliukai, žiedai žydri. Švelniai patrink šakelę ir pauostyk pirštus!|96|
82673|bush|🌿|Baltalapis švitrūnas|Lapai pilki ir minkšti, kaip zuikio ausys. Pavasarį pražysta rožiniais žiedais, panašiais į suglamžytą popierių.|85|
82731|bush|🌿|Retama|Krūmas iš plonų žalių rykščių, beveik be lapų. Saulės šviesą jis gaudo savo žaliomis šakelėmis!|78|
82836|bush|🌿|Viduržemio žalčialunkis|Tiesios šakelės su siaurais lapais, uogos raudonos arba oranžinės. NUODINGAS: neliesk ir neragauk!|65|1
133994|bush|🌿|Raudonuogis kadagys|Labai dygus! Ant kiekvieno spyglio – dvi baltos juostelės. Uogos rausvai rudos, tai iš tikrųjų kankorėžiai.|65|
82942|bush|🌿|Krūminis ąžuolas|Mažas ąžuolas – krūmas! Lapai blizga ir dygūs kaip bugienio. Ant jo gyvenančius vabzdžius seniau naudojo raudoniems dažams.|50|
82727|bush|🌿|Dygliuotasis geltonkrūmis|Vien spygliai ir geltoni žiedeliai! Gali žydėti viduryje žiemos. Žiūrėk akimis, o ne pirštais – labai bado.|60|
78895|bush|🌿|Gervuogė|Ilgos lenktos šakos su aštriais dygliais. Tankiuose jos krūmuose slepiasi maži paukšteliai.|88|
55884|bush|🌹|Erškėtis|Laukinė rožė! Žiemą ant dygliuotų šakų lieka raudoni vaisiai, kuriuos lesa strazdai.|45|
51147|bush|🌿|Gudobelė|Dygliuotas krūmas su mažomis raudonomis uogomis. Vienoje uogoje – viena sėkla. Uogas mėgsta strazdai.|45|
55882|bush|🌿|Gebenė|Lipa medžiais ir sienomis mažomis šaknelėmis. Žalia visus metus. Uogos NUODINGOS – neragauk!|75|1
160697|bush|🌿|Raganė|Laipiojantis augalas. Žiemą jį puošia balti pūkuoti kamuoliukai su sėklomis. Neskink: sultys dirgina odą.|45|1
210513|bush|🌿|Laukinis šparagas|Dygi žalia raizgalynė: vietoj lapų – trumpi spygliukai. Pavasarį iš žemės išlenda ploni ūgliai.|55|
82900|bush|🌿|Ispaninis čiobrelis|Žemas krūmelis mažais lapeliais. Labai stipriai kvepia! Vasarą žiedai atrodo kaip balti pūkų kamuoliukai.|55|
47563|bush|🌺|Oleandras|Ilgi, siauri, kieti lapai. Dažnai sodinamas prie namų. Labai NUODINGAS visas – neliesk!|25|1
64119|bush|🌵|Opuncija|Kaktusas iš plokščių žalių „blynų“. NELIESK: maži spygliukai lieka odoje. Atkeliavo iš Amerikos.|30|1
1403424|flower|🌾|Espartas|Dideli kietos žolės kuokštai ant sausų šlaitų. Iš jų nuo seno pina virves, krepšius ir net batus.|80|
55827|flower|🌿|Dvokiantysis eleboras|Žali žiedai, panašūs į varpelius, pasirodo pačią žiemą. Lapai tarsi pirštai. NUODINGAS – neliesk!|60|1
734833|flower|🌱|Uolinis šilokas|Stori, sultingi lapeliai kaupia vandenį – kaip maža gertuvė. Todėl jis auga net ant plikos uolos.|65|
181594|flower|🌿|Viduržemio karpažolė|Aukšti stiebai su melsvais lapais, viršuje žalsvi žiedai. Baltos sultys NUODINGOS ir degina odą – neliesk!|50|1
129454|flower|🌱|Uolų bambutė|Apvalus lapelis su duobute viduryje – kaip bamba! Po lietaus duobutėje blizga vandens lašas.|50|
63916|flower|🌿|Adiantas|Švelnus papartis plonais juodais koteliais. Auga ten, kur nuo uolų laša vanduo. Lašai nuo jo lapų nurieda.|45|
82591|flower|🌿|Uolų papartėlis|Mažas papartis uolos plyšyje. Per sausrą susisuka ir atrodo negyvas, o po lietaus vėl atsigauna!|45|
236876|flower|🌼|Baltasis žiemos narcizas|Baltas žiedas kaip mažas piltuvėlis. Žydi žiemą! Neskink: jis retas, o svogūnėlis NUODINGAS.|25|1
61168|flower|🌿|Italinis aronas|Dideli lapai kaip strėlės galas, su šviesiomis gyslomis. Vasarą – raudonos uogos. NUODINGAS – neliesk!|35|1
52586|flower|🌿|Tikrasis margainis|Dygūs žali lapai, lyg aplieti pienu. Žiemą matysi lapus prie žemės, vasarą – violetinę galvutę.|45|
59260|flower|🌼|Dirvinė medetka|Maža oranžinė saulutė, žydinti net žiemą. Ieškok tarp alyvmedžių. Vakare žiedas užsimerkia.|50|
64017|flower|🌾|Nendrinis arundas|Milžiniška žolė prie upės – iki 6 metrų! Iš jos stiebų daro liežuvėlius klarnetams.|60|
311249|flower|🌱|Samanos|Minkšti žali kilimėliai ant drėgnų akmenų. Samanos neturi šaknų – vandenį geria lapeliais.|92|
13688|bird|🐦|Kalninė kielė|Geltona apačia ir ilga uodega, kurią vis kilnoja. Striksi upės akmenimis ir gaudo vabzdžius.|75|
13695|bird|🐦|Baltoji kielė|Juoda, balta ir pilka. Bėgioja žeme ir vis linguoja uodega. Lietuvoje ją matai vasarą, o čia – ir žiemą.|72|
13000|bird|🐦|Dūminė raudonuodegė|Tamsus paukštelis su rūdžių raudonumo uodega. Uodega virpa! Tupi ant uolų ir stogų.|80|
13094|bird|🐦|Liepsnelė|Oranžinė krūtinė ir didelės juodos akys. Gieda net žiemą ir drąsiai gina savo kiemą.|78|
12716|bird|🐦|Juodasis strazdas|Patinas juodas, snapas geltonas. Patelė ruda. Garsiai čeža lapuose – ieško sliekų.|75|
7278|bird|🐦|Ilgauodegė zylė|Mažas pūkų kamuoliukas su labai ilga uodega. Skraido būreliu, o naktį visos susispaudžia, kad nesušaltų.|60|
144849|bird|🐦|Mėlynoji zylė|Mėlyna kepurė, geltonas pilvas. Tikra akrobatė: kabo ant šakelės žemyn galva!|65|
203153|bird|🐦|Didžioji zylė|Juoda galva, balti skruostai, geltonas pilvas su juodu „kaklaraiščiu“. Didžiausia iš mūsų zylių.|65|
10070|bird|🐦|Kikilis|Patinas rausva krūtine ir pilkai melsva galva, ant sparnų – baltos juostos. Žiemą renkasi į būrius.|68|
9236|bird|🐦|Svilikėlis|Mažytis geltonas dryžuotas paukštelis trumpu snapu. Jo giesmė skamba tarsi skambučiukas.|50|
9398|bird|🐦|Dagilis|Raudonas veidukas ir ryški geltona juosta ant sparno. Smailiu snapu lesa dagių sėklas.|55|
15282|bird|🐦|Juodagalvė devynbalsė|Pilka, su kepure: patino ji juoda, o patelės – ruda. Žiemą mėgsta uogas ir vaisius.|55|
117016|bird|🐦|Pilkoji pečialinda|Mažytė, žalsvai ruda, nuolat juda. Žiemą atskrenda iš šiaurės – gal net iš Lietuvos pusės!|65|
1289472|bird|🐦|Sardininė devynbalsė|Juoda galva ir raudonas žiedas aplink akį. Slapstosi krūmuose ir barasi: „trr-tr-tr“!|55|
1720028|bird|🐦|Karietaitė|Maža ruda, uodegėlė stačia. Mažytė, bet gieda labai garsiai! Slepiasi prie upelio.|38|
201192|bird|🐦|Juodagalvė kiauliukė|Oranžinė krūtinė, juoda galva. Tupi pačioje krūmo viršūnėje ir viską stebi.|40|
9193|bird|🐦|Uolų starta|Pilka galva su juodais dryžiais, lyg su kauke. Pilvas rūdžių spalvos. Ieško sėklų ant akmenuotų šlaitų.|42|
10411|bird|🐦|Eglinis kryžiasnapis|Snapo galai sukryžiuoti kaip žirklės! Taip jis ištraukia sėklas iš kankorėžių. Patinas raudonas.|25|
8088|bird|🐦|Kėkštas|Rausvai rudas, ant sparno – ryškiai mėlynos plunksnos. Užkasa giles, o iš pamirštų išauga ąžuolai.|45|
891696|bird|🐦|Šarka|Juodai balta su ilga blizgančia uodega. Labai protinga: gali atpažinti save veidrodyje!|60|
8349|bird|🐦|Raudonsnapė alpinė kuosa|Visa juoda, bet snapas ir kojos raudoni! Prie uolų vartosi ore kaip akrobatas.|45|
8010|bird|🐦|Kranklys|Didžiulis, juodas, storu snapu. Vienas protingiausių paukščių. Balsas žemas: „kronk, kronk!“|28|
14849|bird|🐦|Vienaspalvis varnėnas|Juodas ir blizgus, tupi ant stogų ir laidų. Moka mėgdžioti kitų paukščių balsus.|60|
13858|bird|🐦|Naminis žvirblis|Rudas, linksmas ir triukšmingas. Gyvena šalia žmonių – ieškok jo kaime.|78|
3048|bird|🐦|Keršulis|Didelis laukinis balandis: balta dėmė ant kaklo ir baltos juostos sparnuose. Kildamas garsiai plaka sparnais.|65|
7647|bird|🐦|Vandeninis strazdas|Rudas, su balta krūtine. Neria į šaltą upę ir vaikšto jos dugnu! Ieškok jo ant akmenų vandenyje.|32|
6930|bird|🦆|Didžioji antis|Patino galva žalia ir blizga, patelė rudai marga. Plunksnos riebios, todėl vanduo nurieda.|25|
144788|bird|🐦|Uolinė kregždė|Rusvai pilka kregždė, skraidanti palei uolas. Kitos kregždės žiemą išskrenda, o ši dažnai lieka.|42|
13141|bird|🐦|Mėlynasis akmeninis strazdas|Patinas tamsiai mėlynas kaip vakaro dangus. Tupi ant aukštų uolų ir gražiai gieda.|28|
867|bird|🐦|Raudonkojis keklikas|Apvalus, raudonu snapu ir kojomis, šonai dryžuoti. Pabūgęs dažniau bėga, nei skrenda.|32|
472766|bird|🦅|Pelėsakalis|Mažas sakalas. Moka kaboti ore vietoje ir plakti sparnais – taip dairosi pelių.|48|
5366|bird|🦅|Palšasis grifas|Milžinas: ištiesti sparnai – iki 2,8 metro! Sklando ratais beveik neplakdamas sparnais.|28|
5074|bird|🦅|Kilnusis erelis|Didelis, tamsiai rudas erelis auksiniu pakaušiu. Iš labai toli pamato triušį. Tikra retenybė!|10|
144242|bird|🐦|Iberinė žalioji meleta|Žalias genys raudona kepure. Ilgu lipniu liežuviu renka skruzdėles. Balsas skamba kaip juokas!|22|
42350|mammal|🐐|Pirėnų kalnų ožys|Laipioja beveik stačiomis uolomis! Patino ragai ilgi ir lenkti, patelės – trumpi. Žiūrėk aukštyn į uolas.|72|
46001|mammal|🐿️|Voverė|Pūkuota uodega padeda išlaikyti pusiausvyrą. Ieškok po pušimis jos apgraužtų kankorėžių.|45|
42134|mammal|🐗|Šernas|Dieną miega krūmuose, tad greičiau rasi jo išknistą žemę. Jei pamatysi – neik artyn, ramiai atsitrauk.|10|
42069|mammal|🦊|Lapė|Rausva, uodega pūkuota, galiukas baltas. Vaikšto dažniausiai naktį. Girdi net pelę po žeme!|8|
43119|mammal|🐇|Granadinis kiškis|Ilgos ausys juodais galiukais, baltas pilvas. Gyvena tik Ispanijoje ir Portugalijoje. Bėga labai greitai!|8|
35519|reptile|🦎|Ilgauodegis driežas|Rudas su šviesiomis juostomis šonuose. Uodega daug ilgesnė už kūną! Žiemą išlenda tik šiltą dieną.|15|
73921|reptile|🦎|Andalūzinis sieninis driežas|Mažas ir vikrus, šildosi ant saulėtų akmenų. Jei gresia pavojus, numeta uodegą, o paskui užaugina naują.|30|
33602|reptile|🦎|Sieninis gekonas|Plokščias, gumbuota oda. Lipa siena ir net lubomis: ant pirštų turi lipnias pagalvėles.|18|
540247|reptile|🦎|Akytasis driežas|Vienas didžiausių Europos driežų – gali būti ilgesnis už pusę metro! Šonuose mėlynos dėmės. Žiemą miega.|3|
66331|reptile|🐸|Iberinė žalioji varlė|Žalia, dažnai su šviesia juosta per nugarą. Pliumpt – ir jau po vandeniu! Ieškok ramiose upės vietose.|15|
61293|bug|🐛|Pušinio keliauninko vikšrai|Pūkuoti vikšrai eina eilute vienas paskui kitą. NELIESK: jų plaukeliai labai degina odą ir akis!|30|1
967162|bug|🐛|Pūkuotasis meškutės vikšras|Tamsus ir labai plaukuotas. Žiemą maži vikšrai gyvena kartu voratinklio palapinėje. Tik žiūrėk – neliesk.|45|1
51702|bug|🐞|Septyntaškė boružė|Raudona su 7 juodais taškais. Žiemą tūno po akmenimis ir žieve. Pavasarį ji valgys amarus.|40|
47219|bug|🐝|Naminė bitė|Šiltą žiemos dieną skrenda prie rozmarino žiedų. Neliesk – gali įgelti. Bitės šoka, kad parodytų kelią kitoms.|45|1
49133|bug|🦋|Admirolas|Juodas drugelis raudonomis juostomis ir baltomis dėmėmis. Saulėtą dieną skraido net žiemą!|40|
48548|bug|🦋|Usninukas|Oranžinis su juodais ir baltais taškais. Didelis keliautojas: atskrenda net iš Afrikos!|22|
55122|bug|🌿|Šalmuotasis maldininkas|Atrodo kaip sausa šakelė su smailia kepure! Žiemą gyvena jaunikliai, užrietę pilvelį aukštyn.|12|
53905|bug|🌿|Europinis maldininkas|Priekines kojas laiko lyg melstųsi. Žiemą ieškok ant akmenų jo kiaušinėlių – kietų rusvų putų gumulėlio.|15|
118487|bug|🐜|Skruzdė grūdų rinkėja|Juoda, kai kurios didelėmis raudonomis galvomis. Neša sėklas į sandėlius, o iš jų kramto „skruzdžių duoną“.|25|
132892|bug|🌿|Egiptinis skėrys|Labai didelis žiogas dryžuotomis akimis! Suaugę skėriai gyvena ir žiemą. Žmonėms nekanda.|22|
55610|bug|🐞|Blakė kareivėlis|Raudonai juoda, nugaroje lyg kaukė su akimis. Būriais šildosi saulėje prie medžių.|20|
209660|bug|🐞|Rozmarininis lapgraužis|Mažas, žalias su violetinėmis juostelėmis, blizga kaip brangakmenis! Ieškok ant rozmarino šakelių.|35|
488332|bug|🌿|Amarų „ragai“|Žali, raudoni ar rudi ragai ant pistacijos šakų – tai amarų nameliai! Augalas užaugina juos aplink vabzdžius.|22|
1324595|bug|🦂|Geltonasis skorpionas|Slepiasi po akmenimis. PAVOJINGAS: labai skausmingai gelia! Todėl nekilnok akmenų ir nekišk rankų į plyšius.|5|1
461070|bug|🐛|Skolopendra|Plokščia, greita, daug kojų. NELIESK: skaudžiai kanda! Slepiasi po akmenimis, todėl jų nevartyk.|8|1
1237535|bug|🐛|Apvalusis šimtakojis|Juda kaip mažas traukinukas. Beveik ant kiekvieno narelio – dvi poros kojų. Išsigandęs susisuka į spiralę.|25|
56083|bug|🐛|Susiriečiantis vėdarėlis|Išsigandęs susisuka į kamuoliuką, kaip šarvuotis! Jis ne vabalas, o krabų ir vėžių giminaitis.|35|
125669|bug|🐌|Nupjautinė sraigė|Kiautas ilgas, bet be viršūnės: augdama ji pati ją nulaužia! Medžioja kitas sraiges.|40|
55576|fungus|🍄|Sieninė geltonkerpė|Geltonos ar oranžinės dėmės ant akmenų ir šakų. Kerpė – tai grybas ir dumblis, gyvenantys kartu!|88|
47392|fungus|🍄|Gauruotasis mėšlagrybis|Baltas, pailgas, su žvyneliais. Senas ištirpsta į juodą „rašalą“! Grybų neliesk – tik fotografuok.|30|
54573|fungus|🍄|Paprastoji alksniabudė|Maža pūkuota balta vėduoklė ant sausos šakos. Išdžiūsta, o po lietaus vėl atgyja!|38|
55950|fungus|🍄|Paprastasis kelmutis|Auga būriais prie medžių. Vienas jo giminaitis Amerikoje – tarp didžiausių pasaulio organizmų! Tik žiūrėk.|15|
48767|fungus|🍄|Puokštinė kelmabudė|Geltoni grybai, augantys puokštėmis ant kelmų. NUODINGI – neliesk ir neragauk!|10|1
"""

# slug | emoji | name | text | p | d | Commons file, or "inat <observation id>"
THINGS = """
tiltas|🌉|Kabantis tiltas|Tiltas, kuris kabo ant lynų ir siūbuoja. Ilgiausias Kahorų tiltas – apie 63 metrai! Eik ramiai ir laikykis.|100||Cahorros de Monachil (15061056206).jpg
dolomitas|⛰️|Dolomito uola|Pilkos, šviesios ir šiurkščios kanjono uolos. Labai seniai čia buvo jūros dugnas!|100||Cahorros de Monachil (14897565098).jpg
urvas|🌑|Urvas|Tamsi skylė uoloje. Urvus dažnai išgraužia vanduo. Žiūrėk po kojomis ir saugok galvą!|92||Cahorros de Monachil (15084095585).jpg
akveda|💧|Vandens griovys (acequia)|Siauras kanalas neša upės vandenį į laukus. Tokius čia kasė jau maždaug prieš 1000 metų.|92||Acequia del Nogueral.jpg
kankorezis|🌲|Kankorėžis|Pušies sėklų namelis. Kai sausa, atsidaro, kai drėgna – užsidaro. Apgraužtas? Čia pietavo voverė!|95||A pine cone.jpg
siena|🗿|Akmeninė siena|Akmenys sudėti be cemento ir laiko vienas kitą. Plyšiuose gyvena driežai ir sraigės.|88||Cantabria 1979 16.jpg
kilpa|🔩|Laipiotojų kilpa|Metalinė ąselė, pritvirtinta uoloje. Prie jos laipiotojai segasi virvę. Kiek jų suskaičiuosi?|85||Baden-Baden-Battert-510-Kletterhaken-2007-gje.jpg
gile|🌰|Gilė|Ąžuolo vaisius su maža kepurėle. Kėkštai giles slepia žemėje, o iš pamirštų išdygsta ąžuoliukai.|78||Acorn (1923810686).jpg
zenklas|➡️|Tako ženklas|Dažų brūkšneliai ant medžio, akmens ar stulpo rodo kelią. Spalvos gali skirtis. Kryžius reiškia: ne ten!|80||Gr marca.JPG
aikstele|⭕|Kūlimo aikštelė (era)|Apvali akmenimis grįsta aikštelė. Čia iš varpų kuldavo grūdus, o vėjas nupūsdavo pelus.|70||Almería (provincia) 1985 05.jpg
krioklys|💦|Krioklys|Vanduo krenta nuo uolos. Paklausyk – dažnai jį pirmiau išgirsi, nei pamatysi.|60||Cerrada de la Magdalena (44922647002).jpg
ozkospiros|🐐|Kalnų ožio spiros|Maži tamsūs rutuliukai krūvelėje. Vadinasi, čia neseniai buvo ožys! Neliesk rankomis – tik fotografuok.|66|1|inat 321888032
lizdas|🕸️|Keliauninkų lizdas|Baltas šilko maišas pušies šakose, jame gyvena vikšrai. NELIESK ir nestovėk po juo: plaukeliai degina!|65|1|inat 151327897
pedsakai|🐾|Gyvūno pėdsakai|Ieškok purve prie upės. Dvi kanopos – ožys arba šernas, pagalvėlės su nagais – šuo arba lapė.|62||inat 383715246
plunksna|🐦|Plunksna|Paukščiai senas plunksnas numeta ir užaugina naujas. Atspėk, kieno ji! Nufotografuok ir palik.|58||inat 70328257
kiautas|🐌|Sraigės kiautas|Sraigės namelis auga kartu su ja ir sukasi spirale – dažniausiai į dešinę. Ar jis tuščias, ar kas nors namie?|60||inat 162041337
skalunas|✨|Žėrutinis skalūnas|Akmuo iš plonų sluoksnių, blizga saulėje lyg su blizgučiais. Blizga mineralas žėrutis.|50||Granatglimmerschiefer Rindernock.jpg
kvarcas|💎|Kvarcas|Baltas, labai kietas akmuo – gali įbrėžti stiklą! Dažnai matosi kaip balta juosta kitame akmenyje.|45||Roihuvuoren-kallio5.JPG
"""

# taxon -> clearer iNaturalist photo than the default: a taxon photo id, or "o" + observation id (first photo)
PHOTO = {"78895": 49950892, "82731": 108724949, "13000": 3322604, "42350": 13404818, "64017": 106238751,
         "52586": 33212985, "55884": 5899774, "61168": 681219, "82900": 133671624, "209660": 2879513,
         "311249": 4223, "82942": 8962850, "160697": "o262863593", "967162": "o80496344",
         "61293": "o143945480", "64261": "o335400693"}


def get(url, tries=4):
    for i in range(tries):
        try:
            return urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30).read()
        except Exception as e:
            if i == tries - 1:
                raise
            time.sleep(2 + 2 * i)


def cached(path, url):
    if not os.path.exists(path):
        b = get(url)
        with open(path, "wb") as f:
            f.write(b)
        time.sleep(1)
    with open(path, "rb") as f:
        return json.loads(f.read())


def counts(work, name, extra):
    out, page = {}, 1
    while True:
        r = cached(f"{work}/{name}{page}.json", f"{API}observations/species_counts?{AREA}&locale=lt&per_page=500&page={page}{extra}")
        out.update((x["taxon"]["id"], x["count"]) for x in r["results"])
        if page * 500 >= r["total_results"]:
            return out
        page += 1


def rows(text, n):
    for line in text.strip().splitlines():
        r = line.split("|")
        assert len(r) == n, line
        yield r


def save(blob, path):
    im = ImageOps.exif_transpose(Image.open(io.BytesIO(blob))).convert("RGB")
    im.thumbnail((480, 480), Image.LANCZOS)
    q = 72
    while True:
        b = io.BytesIO()
        im.save(b, "JPEG", quality=q, optimize=True, progressive=True)
        if b.tell() < 45000 or q <= 50:
            break
        q -= 6
    with open(path, "wb") as f:
        f.write(b.getvalue())


def main(work, out):
    os.makedirs(work, exist_ok=True)
    os.makedirs(out + "/nat", exist_ok=True)
    rg, win = "&quality_grade=research", "&month=11,12,1,2"
    year, winter = counts(work, "all", rg), counts(work, "win", rg + win)
    living = list(rows(LIVING, 7))
    ids = [r[0] for r in living]
    # planted or hard-to-confirm species have no research-grade record: count verifiable ones too
    rest = ",".join(sorted(i for i in ids if int(i) not in year))
    if rest:
        tag = "".join(c for c in rest if c.isdigit())[:40]
        for name, extra, into in (("any", "", year), ("anywin", win, winter)):
            r = cached(f"{work}/{name}-{tag}.json", f"{API}observations/species_counts?{AREA}&per_page=500&taxon_id={rest}{extra}")
            for x in r["results"]:
                for t in x["taxon"]["ancestor_ids"]:
                    if str(t) in rest.split(","):
                        into[t] = into.get(t, 0) + x["count"]
        print("no research-grade record:", {i: year.get(int(i), 0) for i in rest.split(",")})
    taxa = {}
    for k in range(0, len(ids), 30):
        part = ids[k:k + 30]
        tag = f"{len(part)}-{sum(map(int, part))}"
        for t in cached(f"{work}/taxa-{tag}.json", API + "taxa/" + ",".join(part) + "?locale=lt")["results"]:
            taxa[t["id"]] = t

    want = sorted({str(v)[1:] for v in PHOTO.values() if str(v)[0] == "o"} | {r[6][5:] for r in rows(THINGS, 7) if r[6].startswith("inat ")})
    seen = cached(f"{work}/obs-{len(want)}-{sum(map(int, want))}.json", f"{API}observations?per_page=100&id=" + ",".join(want))["results"]
    obs = {}
    for o in seen:
        obs[str(o["id"])] = o["photos"][0]
        obs[str(o["id"])]["taxa"] = o["taxon"]["ancestor_ids"]

    def inat(ph):
        assert ph.get("license_code"), "photo without a licence"
        lic = ph["license_code"].upper().replace("CC-", "CC ")
        who = re.sub(r"^\(c\)\s*|,\s*(some|no) rights reserved.*$", "", ph["attribution"]).strip()
        who = re.sub(r"^no rights reserved(, uploaded by )?", "", who) or "iNaturalist"
        return f"{who}, {lic}", re.sub(r"/(square|small|medium)\.", "/medium.", ph["url"])

    items, jobs = [], []
    for tid, g, e, n, x, p, d in living:
        t = taxa[int(tid)]
        photos = [t["default_photo"]] + [q["photo"] for q in t["taxon_photos"]]
        photos = [q for q in photos if q and q.get("license_code")]
        pick = PHOTO.get(tid)
        if isinstance(pick, str):
            ph = obs[pick[1:]]
            assert int(tid) in ph["taxa"], f"{n}: photo of another species"
        else:
            ph = next(q for q in photos if pick in (None, q["id"]))
        cr, url = inat(ph)
        it = dict(id="s" + tid, g=g, e=e, n=n, sci=t["name"], x=x, w=winter.get(int(tid), 0), y=year.get(int(tid), 0), p=int(p))
        assert it["y"], f"{n}: never recorded here"
        items.append((it, d, cr))
        jobs.append((it["id"], url))

    things = list(rows(THINGS, 7))
    title = urllib.parse.quote("|".join("File:" + r[6] for r in things if not r[6].startswith("inat ")))
    tag = sum(map(ord, title))
    info = cached(f"{work}/commons-{tag}.json", "https://commons.wikimedia.org/w/api.php?action=query&format=json&prop=imageinfo"
                  f"&iiprop=url|extmetadata&iiurlwidth=500&titles={title}".replace("|", "%7C"))["query"]
    pages = {p["title"]: p for p in info["pages"].values()}
    for slug, e, n, x, p, d, f in things:
        it = dict(id="t-" + slug, g="thing", e=e, n=n, sci="", x=x, w=0, y=0, p=int(p))
        if f.startswith("inat "):
            cr, url = inat(obs[f[5:]])
            items.append((it, d, cr))
            jobs.append((it["id"], url))
            continue
        ii = pages["File:" + f.replace("_", " ")]["imageinfo"][0]
        m = {k: re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", str(v["value"])))).strip() for k, v in ii["extmetadata"].items()}
        who = m.get("Artist") or "Wikimedia Commons"
        items.append((it, d, f"{who[:60]}, {m['LicenseShortName']}"))
        jobs.append(("t-" + slug, ii["thumburl"]))

    def load(job):
        iid, url = job
        raw = f"{work}/p-{iid}-{hashlib.md5(url.encode()).hexdigest()[:10]}"
        if not os.path.exists(raw):
            b = get(url)
            with open(raw, "wb") as f:
                f.write(b)
        with open(raw, "rb") as f:
            save(f.read(), f"{out}/nat/{iid}.jpg")

    with ThreadPoolExecutor(4) as ex:
        list(ex.map(load, jobs))

    final = []
    for it, d, cr in items:
        if d:
            it["d"] = 1
        it["cr"] = cr
        final.append(it)
    final.sort(key=lambda i: (-i["p"], -i["w"], i["n"]))
    keep = {i["id"] + ".jpg" for i in final}
    for f in os.listdir(out + "/nat"):
        if f not in keep:
            os.remove(f"{out}/nat/{f}")
    with open(out + "/nature.json", "w", encoding="utf-8") as f:
        json.dump({"groups": [dict(id=a, e=b, n=c) for a, b, c in GROUPS], "items": final}, f, ensure_ascii=False, separators=(",", ":"))

    # checks
    assert len(keep) == len(final), "duplicate ids"
    assert {i["g"] for i in final} == {g[0] for g in GROUPS}
    size = 0
    for i in final:
        size += os.path.getsize(f"{out}/nat/{i['id']}.jpg")
        if len(i["x"]) > 140:
            print("long text", len(i["x"]), i["n"])
    for g in GROUPS:
        print(g[0], sum(i["g"] == g[0] for i in final))
    print(len(final), "items,", size // 1024, "KB photos")

    # contact sheets to look at
    for s in range(0, len(final), 40):
        sheet = Image.new("RGB", (8 * 190, 5 * 205), "white")
        dr = ImageDraw.Draw(sheet)
        for k, i in enumerate(final[s:s + 40]):
            im = Image.open(f"{out}/nat/{i['id']}.jpg")
            im.thumbnail((186, 186))
            sheet.paste(im, (k % 8 * 190, k // 8 * 205 + 14))
            dr.text((k % 8 * 190, k // 8 * 205), (i["id"] + " " + i["sci"])[:30], fill="red")
        sheet.save(f"{work}/sheet{s // 40}.jpg", quality=80)


if __name__ == "__main__":
    main(sys.argv[1].rstrip("/"), sys.argv[2].rstrip("/"))
