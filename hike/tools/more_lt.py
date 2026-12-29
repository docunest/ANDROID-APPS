# "Skaityti daugiau": the long texts of the cards (Lithuanian, for the kid; read aloud by a grown-up or read alone). Writes data/more.json in MapPal.
# Only what is known: general nature and engineering, OpenStreetMap, Wikipedia, and for the plant its listed 1.9 (MW) and the tram company's own
# hydro plant (University of Granada course M2.2). No year or height of the fall was found, so none is given.
import json, sys
P = {
"start": """Monačilis – kalnų kaimas prie to paties pavadinimo upės. Upė gimsta aukštai Siera Nevados kalnuose, kur žiemą guli sniegas, ir teka žemyn Granados link. Žmonės čia įsikūrė prie vandens: jis girdė gyvulius, laistė daržus, suko malūnus, o vėliau ir elektrinių turbinas.

Mūsų žygis yra ratas: išeiname iš kaimo, pereiname kanjoną, užkopiame į kalną ir grįžtame iš kitos pusės. Pradžia yra 810 metrų aukštyje, o aukščiausias taškas – 1142 metrai. Tai tarsi užlipti į maždaug šimto aukštų namą! Tik laiptų nebus.""",
"infolenta": """Prieš žygį tikri keliautojai visada perskaito lentą. Joje būna žemėlapis, tako ilgis, sunkumas ir taisyklės.

Išmok tris ženklus. Dvi lygiagrečios spalvotos juostelės ant akmens ar stulpo reiškia: eini teisingai. Kryžius iš dviejų juostelių – ne tas kelias, grįžk. Užlenktos juostelės – netrukus posūkis. Ispanijoje trumpi vietiniai takai dažnai žymimi balta ir žalia spalvomis, o jų numeris prasideda raidėmis SL. Pabandyk pakeliui surasti bent penkis ženklus!""",
"bokstai": """Elektra keliauja laidais labai greitai, bet pakeliui dalis jos virsta šiluma ir dingsta. Kad dingtų mažiau, ją siunčia labai aukšta įtampa. Todėl laidus reikia laikyti aukštai, toli nuo žmonių, medžių ir žemės.

Pažiūrėk, kur laidai prikabinti prie bokšto. Ten kabo stikliniai arba keraminiai „dubenėliai“ – izoliatoriai. Elektra per juos nepereina, todėl bokštas lieka saugus. O kodėl paukščiai tupi ant laido ir jiems nieko nenutinka? Nes jie liečia tik vieną laidą ir neliečia žemės. Žmogui prie laidų artintis ar lipti į bokštą negalima niekada!""",
"encantado": """„Encantado“ ispaniškai reiškia „užburtas“. Ispanijoje daug griovių, urvų ir šaltinių taip vadinasi – senovėje žmonės pasakodavo, kad ten gyvena užburtos būtybės. Kokią istoriją apie šį griovį sugalvotum?

„Barranco“ – tai griovys, kurį išgraužia lietaus vanduo. Didžiąją metų dalį jis gali būti sausas arba vos lašėti. Bet po stiprios liūties vanduo nuo viso kalno subėga į vieną vietą, ir griovys per kelias minutes virsta upe. Todėl lyjant grioviuose nestovima ir nestatomos palapinės.""",
"elektrine": """Štai tikra vandens elektrinė! Ji veikia kaip milžiniškas žaislinis malūnėlis.

1. Aukščiau upėje dalis vandens nukreipiama į kanalą. Jis teka kalno šlaitu beveik lygiai, o upė šalia leidžiasi vis žemyn.
2. Virš elektrinės kanalas jau būna daug aukščiau už upę. Tada vanduo krenta žemyn storu vamzdžiu. Kuo aukščiau, tuo stipriau jis spaudžia!
3. Apačioje vanduo trenkia į ratą su mentėmis – turbiną. Ji ima suktis.
4. Turbina suka generatorių. Jo viduje prie varinių vielų sukasi magnetai, ir vielomis ima tekėti elektra.
5. Vanduo grįžta į upę. Jis nesudegė ir nedingo – tik atidavė savo jėgą.

Kodėl „Tranvías“ – tramvajai? Prieš maždaug šimtą metų Granados tramvajų įmonei reikėjo daug elektros, todėl ji turėjo ir savo vandens elektrinę. Vienas tramvajus net važiavo į kalnus, Siera Nevados link! Pagalvok: kalnų sniegas ištirpsta, tampa upe, upė suka turbiną, ir tramvajus važiuoja. Jis tarsi važiavo sniegu!

Elektrinės sąrašuose nurodyta apie 1,9 megavato galia. Tiek užtektų maždaug tūkstančiui virdulių, įjungtų vienu metu.

Sustok ir paklausyk: ar girdi gaudimą? Ar randi storą vamzdį? Į vidų ir prie kanalo neik: vanduo ten greitas ir gilus.""",
"fontanas": """Eidamas žmogus netenka vandens su prakaitu ir kvėpavimu, net kai oras vėsus. Kalnuose tai lengva pamiršti. Jei labai ištroškai, pavargai ar skauda galvą, kūnas jau seniai prašo gerti. Geriau gerti po truputį ir dažnai, o ne visą gertuvę iš karto.

Ne kiekvienas kalnų vanduo tinka gerti, net jei atrodo skaidrus: aukščiau gali ganytis gyvuliai. Ispanijoje ieškok užrašo „agua potable“ – geriamas vanduo. „Agua no potable“ reiškia: negerk!""",
"mirador": """Priešais tave – Los Cahorros kanjonas. Kaip upė galėjo perpjauti kalną? Labai lėtai. Vanduo neša smėlį ir akmenukus, o jie trina uolą kaip švitrinis popierius. Per metus nutrina tiek mažai, kad nepamatytum. Bet upė turi labai daug laiko – daug tūkstančių metų!

Kur uola kieta, šlaitai lieka statūs, o tarpas siauras. Kur minkštesnė – slėnis išplatėja. Prieš leisdamasis žemyn pagalvok: visas šis tarpas kadaise buvo pilnas akmens. Kur jis dabar? Smėliu ir akmenukais nukeliavo žemyn upe.""",
"eras": """Ši apvali aikštelė – senovinis „kombainas“! Nupjautus javus čia paskleisdavo ant akmenų. Tada mulas ar arklys eidavo ratu ir tempdavo sunkią lentą, dažnai su aštriais akmenukais apačioje. Ji sutrindavo varpas, ir grūdai iškrisdavo.

Bet grūdai likdavo susimaišę su šiaudais ir pelais. Ką daryti? Šakėmis viską mesdavo į orą! Lengvus pelus nunešdavo vėjas, o sunkūs grūdai krisdavo žemyn. Todėl aikšteles statydavo vėjuotose vietose. Patikrink pats: išmesk į viršų sausos žolės ir pažiūrėk, į kurią pusę pučia vėjas.""",
"tiltas1": """Kabantis tiltas laikosi ne ant kojų, o kabo ant plieninių lynų. Lynai tvirtai įtvirtinti uolose abiejose upės pusėse. Kai užlipi, tavo svoris traukia lynus, o lynai traukia uolą. Lynas susuktas iš daugybės plonų vielų, todėl jis ir stiprus, ir lankstus.

Kodėl tiltas siūbuoja? Todėl, kad jis lengvas. Kai visi žingsniuoja vienodu ritmu, siūbavimas stiprėja. Todėl eik ramiai, savo žingsniu, laikykis ir palik tarpą iki kito žmogaus. Čia lenktynių nėra!""",
"tiltas2": """Palygink šį tiltą su pirmuoju. Ar jis ilgesnis? Ar lentos tokios pat? Ilgesnis kabantis tiltas dažniausiai siūbuoja lėčiau ir plačiau, o trumpas – greičiau ir smulkiau. Lygiai taip pat ilgos sūpynės supasi lėčiau nei trumpos.

Pažiūrėk į vidurį: tiltas šiek tiek įlinkęs. Taip ir turi būti! Jei lyną įtemptum visiškai tiesiai, jį trauktų daug stipriau, ir jis galėtų neišlaikyti. Įlinkis padeda tiltui būti stipriam.""",
"tiltas3": """Štai jis – garsusis Los Cahorros tiltas! Dažniausiai rašoma, kad jis apie 63 metrų ilgio. Pabandyk suskaičiuoti savo žingsnius nuo vieno galo iki kito – tik eik lėtai ir laikykis. Kiek žingsnių gavai?

Nesvarbu, kad jis kabo aukštai: lynai laiko daug daugiau, nei sveria keli žmonės. Bet jam reikia pagalbos. Jei ant tilto daug žmonių, palauk savo eilės ir žiūrėk, ar nėra lentelės, kiek žmonių gali eiti vienu metu. Viduryje gali jausti, kaip tiltas juda nuo kitų žingsnių. Tai normalu – tiltas tau „atsako“.

Jei baisu, žiūrėk ne žemyn, o į kitą krantą. Drąsus yra ne tas, kuris nebijo, o tas, kuris bijo ir vis tiek ramiai eina.""",
"uzdanga": """Toks slenkstis upėje – sena ir gudri išmonė. Jis truputį pakelia vandenį, ir dalis jo pati nuteka į kanalą šone. Siurblio nereikia, viską padaro žemės trauka.

Andalūzijoje tokie kanalai vadinasi „acequia“. Žodis atėjo iš arabų kalbos: prieš daugiau nei tūkstantį metų čia gyvenę musulmonai buvo tikri vandens meistrai. Kanalais jie nuvesdavo kalnų vandenį į laukus ir sodus. Kai kurie tokie kanalai Siera Nevadoje veikia iki šiol! Pažiūrėk, kuo skiriasi vanduo virš slenksčio ir po juo.""",
"laipiotojai": """Los Cahorros – viena žinomiausių laipiojimo vietų prie Granados. Kiekvienas kelias uoloje turi savo vardą ir sunkumo numerį. Vardą dažniausiai sugalvoja tas, kas kelią įrengė.

Uoloje įsuktos metalinės kilpos. Laipiotojas prie jų segasi virvę, o apačioje stovi draugas ir ją laiko – tai vadinama saugojimu. Jei laipiotojas paslysta, virvė jį sulaiko. Batai jų labai ankšti, guminiais padais, o rankas jie tepa baltais milteliais – magnezija, kad neslystų.

Nestovėk tiesiai po laipiotojais: gali iškristi akmenukas. Ir nešūkauk – jiems reikia girdėti vieniems kitus.""",
"urvas": """„Cueva de las Palomas“ – Balandžių urvas. Tai ne tikras gilus urvas, o praėjimas po didžiulėmis nukritusiomis uolomis. Kadaise nuo sienos atskilo milžiniški blokai ir užstrigo tarp kanjono šonų. Po jais liko tarpas, ir juo dabar eina takas!

Kodėl balandžių? Uoliniai balandžiai – miesto balandžių protėviai – peri uolų plyšiuose. Miesto namai jiems tiesiog primena uolas.

Pasilenk žemiau, nei atrodo reikia, ypač su kuprine: ji atsitrenkia pirma. Eik lėtai, viena ranka saugok galvą. Viduje sustok sekundei: ar vėsiau nei lauke? Ar kitaip skamba balsas?""",
"hundideros": """„Hundidero“ – tai įgriuva, vieta, kur žemė nusėda ar įsmunka. Kai kuriose uolose, pavyzdžiui, klintyje ir dolomite, vanduo ne tik trina, bet ir po truputį tirpdo akmenį. Atsiranda plyšiai, tuštumos, ir kartais jų stogas neišlaiko.

Pažiūrėk aplink: ar matai didelių akmenų krūvas po šlaitais? Jie nukrito iš viršaus. Žiemą vanduo sulenda į plyšį, sušąla ir išsiplečia, nes ledas užima daugiau vietos nei vanduo. Taip jis kaip pleištas skelia uolą! Todėl po stačiomis sienomis ilgai nesėdime.""",
"brasta": """Brasta – sekli vieta, kur upę galima pereiti be tilto. Seniau brastos buvo labai svarbios: prie jų vesdavo keliai, augdavo kaimai.

Kaip atpažinti seklią vietą? Ten upė plačiausia, vanduo raibuliuoja ir čiurlena. Kur upė siaura, tyli ir tamsi – ten dažniausiai gilu. Kalnų upės vanduo labai šaltas, nes atiteka nuo sniego. Net iki kelių tekanti srovė gali parversti žmogų, todėl į vandenį lipame tik su suaugusiu. O akmenys brastoje slidūs – juos dengia dumbliai.""",
"azuelas": """Čia upės slėnis platesnis ir ramesnis – kanjonas liko už nugaros. Pereini tiltą, ir žygis pasikeičia: dabar kilsime į kalną.

Prieš įkalnę pailsėk. Gudri kalnų taisyklė: eik taip lėtai, kad galėtum kalbėtis. Jei nebegali pasakyti viso sakinio, eini per greitai! Trumpi žingsniai geriau už ilgus. Užkąsk ko nors saldaus ir sūraus, atsigerk. Raumenims reikia kuro, kaip automobiliui.

Paklausyk upės paskutinį kartą – aukščiau jos jau nebegirdėsi.""",
"ozka": """Pirėnų kalnų ožys gyvena tik Pirėnų pusiasalyje – Ispanijoje ir Portugalijoje. Siera Nevadoje jų tūkstančiai! Patino ragai dideli, išlinkę, o ant ragų matomi žiedai rodo amžių. Patelės ragai trumpi.

Kaip jie laikosi ant stačios uolos? Kanopa turi du pirštus, kurie prasiskečia, kietą kraštą, kuris užkliūva už menkiausio kauburėlio, ir minkštą, neslystantį vidurį. Tai geriausi laipiojimo batai pasaulyje.

Ieškok ne ožio, o judesio: jų kailis uolų spalvos. Jei išgirsi švilpimą, tai gali būti ožio pavojaus signalas – jis tave jau pastebėjo! Nesiartink ir nemaitink.""",
"revueltillas": """Vardas primena žodį „revuelta“ – posūkis, vingis. Kodėl takas nekyla tiesiai? Todėl, kad tiesiai būtų trumpiau, bet daug stačiau. Vingiuodamas eini ilgiau, tačiau kiekvienas žingsnis lengvesnis. Taip daro ir keliai kalnuose, ir gyvuliai, ir net varžtas: jo sriegis yra įkalnė, apvyniota ratu!

Neik tiesiai per vingių kampus. Ten žemė išmindoma, lietus ją išplauna, ir takas ima griūti. Be to, akmenukai rieda ant tų, kurie eina žemiau.""",
"vaizdas": """Apačioje – Granada ir plati lyguma, vadinama Vega. Joje jau labai seniai auginamos daržovės ir javai, nes vanduo atiteka iš kalnų.

Pabandyk surasti Alhambrą – rausvą tvirtovę ant kalvos. Jos vardas kilęs iš arabų kalbos ir reiškia „raudonoji“. Joje gyveno sultonai, o vanduo fontanams buvo atvestas kanalu iš upės. Iš čia ji labai maža arba visai pasislėpusi, tad nenusimink, jei nerasi.

Pažiūrėk į kitą pusę: aukščiausi kalnai – Siera Nevada, „snieguotieji kalnai“. Ten yra Mulasenas, 3479 metrų aukščio – aukščiausias žemyninės Ispanijos kalnas!""",
"virsus": """Tu čia užlipai pats! Esi maždaug 1142 metrų aukštyje virš jūros, 330 metrų aukščiau nei startas. Aukščiausias Lietuvos kalnas – Aukštojo kalva – turi tik 294 metrus. Taigi stovi beveik keturis kartus aukščiau!

Kuo aukščiau, tuo vėsiau: pakilus 100 metrų, oras dažniausiai atšąla maždaug puse laipsnio ar daugiau. Todėl kaime gali būti šilta, o Siera Nevados viršūnėse guli sniegas.

Dabar leisimės. Žemyn eiti kojoms sunkiau, nei atrodo: keliai stabdo visą tavo svorį. Žingsniuok trumpai, truputį sulenktais keliais ir nebėk. Nepamiršk nuotraukos!""",
"medis": """Šį medį kažkas pažymėjo žemėlapyje „OpenStreetMap“. Jį kuria paprasti žmonės visame pasaulyje – žygeiviai, dviratininkai, net vaikai su tėvais. Kiekvienas gali pridėti takelį, šaltinį ar medį. Šis tavo žemėlapis padarytas iš jo!

Kaip atpažinti medį? Žiūrėk į tris dalykus: lapus (platūs, smulkūs ar spygliai), žievę (lygi ar suskeldėjusi) ir vaisius ant žemės (gilės, kankorėžiai, migdolai). Čia vasarą labai sausa, todėl daug medžių turi mažus, kietus lapus – taip jie praranda mažiau vandens.""",
"solana": """Kalnas turi dvi puses, ir jos lyg du skirtingi pasauliai. „Solana“ žiūri į pietus: saulė ją šildo visą dieną, ten sausa, auga žemi krūmeliai ir kvapios žolės. „Umbría“ žiūri į šiaurę: ten vėsu, drėgna, daugiau medžių ir samanų, o sniegas ištirpsta vėliausiai.

Patikrink kaip mokslininkas: uždėk ranką ant akmens saulėje ir ant akmens šešėlyje. Patrink čiobrelio ar rozmarino lapelį ir pauostyk pirštus. Stiprus kvapas – augalo ginklas: jis padeda saugotis kaitros ir alkanų gyvūnų. Augalo neskink.""",
"vartai": """Kalnuose ganosi avys, ožkos ir karvės. Tvorelės ir vartai padeda piemeniui: gyvuliai lieka ten, kur yra žolės, ir neišeina ant kelio. Jei vieni žmonės paliktų vartus atvirus, piemuo gali ieškoti savo bandos visą dieną!

Taisyklė visame pasaulyje ta pati: palik vartus tokius, kokius radai. Jei buvo uždaryti – uždaryk ir patikrink, ar užsikabino. Jei atidaryti – taip ir palik, gal gyvuliams reikia praeiti prie vandens.

Jei sutiksi bandą su dideliu šunimi, sustok, nebėk ir apeik ją iš tolo. Šuo tiesiog dirba savo darbą – saugo avis.""",
"portachuelo": """„Portachuelo“ – tai mažas perėjimas per kalno keterą, lengviausia vieta pereiti iš vieno slėnio į kitą. Ispaniškai kalnų perėja yra „puerto“ – taip pat, kaip ir uostas! Juk abu yra vartai: vienas į jūrą, kitas į kitą kalno pusę.

Aikštelė čia įrengta dėl vėjo: per keterą jis pučia beveik visada, o vėjas padėdavo atskirti grūdus nuo pelų. Pagalvok, kaip pasikeitė gyvenimas: seniau čia sukosi mulai, o dabar sukasi automobilių ratai.""",
"cirkulis": """Tokia girdykla ispaniškai vadinasi „pilar“ arba „abrevadero“. Seniau ji buvo svarbi kaip dabar degalinė! Arkliai ir mulai nešė krovinius, vežė žmones, arė laukus, ir visiems reikėjo gerti. Arklys per dieną gali išgerti 30–40 litrų vandens – tai trys ar keturi pilni kibirai.

Piemenys čia sustodavo, susitikdavo ir pasikeisdavo naujienomis. Pažiūrėk į akmens kraštą: ar jis nugludintas? Taip per daug metų nutrina gyvulių snukiai ir virvės. Šio vandens negerk – jis stovi, jame gyvena dumbliai ir vabalėliai.""",
"finisas": """Tu beveik apėjai ratą – daugiau nei 8 kilometrus su maždaug 370 metrų įkalnės! Tavo kojos padarė gal penkiolika tūkstančių žingsnių. Širdis tuo metu plakė greičiau ir nešė raumenims deguonį.

Atsidaryk „Aukštis“ ir pažiūrėk į savo kelią: violetinė – žemai, raudona – aukščiausiai. Ar atsimeni, kur buvo sunkiausia? O kur gražiausia?

Pabandyk vakare papasakoti žygį iš galvos: tiltas, urvas, upė, viršūnė, vartai. Kas prisimena daugiausiai radinių? Ir nepamiršk padėkoti kojoms – pailsink jas!""",
"trola": """La Trola – dar viena sena elektrinė prie tos pačios upės. Kodėl jų čia tiek daug? Upė greitai leidžiasi iš kalnų, o krentantis vanduo turi jėgos. Tą patį vandenį galima panaudoti kelis kartus: viena elektrinė jį grąžina į upę, o žemiau kita vėl paima!

Prieš šimtą metų tokios mažos elektrinės pirmą kartą uždegė lemputes daugelyje kaimų. Vėliau atsirado didelės, ir mažosios liko tuščios. Stogas įgriuvo, sienose auga krūmai – gamta pasiima namą atgal. Žiūrėk tik iš tolo.""",
"encina": """Maždaug prieš keturis tūkstančius metų ant šios kalvos gyveno El Argaro kultūros žmonės. Tai buvo bronzos amžius: žmonės jau mokėjo lydyti metalą ir gaminti kirvius, durklus bei papuošalus.

Kalvos viršuje jie pastatė storą akmeninę tvirtovę. Iš čia gerai matyti visas slėnis – niekas neateis nepastebėtas! Namai stovėjo ant laiptuotų šlaitų. Mirusiuosius jie laidodavo po savo namų grindimis, kartu su puodais ir papuošalais, todėl archeologai šiandien daug apie juos žino. Žmonės čia gyveno apie tūkstantį metų, o iškasta tik maža dalis. Kas dar slepiasi po žeme?""",
"kryzius": """Kryžius ant kalvos – senovinis orientyras. Kai nebuvo telefonų ir žemėlapių, žmonės žiūrėdavo į bažnyčios bokštą, kryžių ar keistos formos uolą ir žinodavo, kur namai.

Pasimokyk ir tu: pasirink tris dalykus, kurie matosi iš toli, ir vis patikrink, kurioje pusėje jie yra. Taip tikri žygeiviai „skaito“ vietovę. O jei kada pasimestum – sustok, neik toliau, apsirenk šiltai ir garsiai šauk ar švilpk. Stovintį žmogų rasti daug lengviau nei klaidžiojantį.""",
"sanatorija": """Tuberkuliozė – plaučių liga. Prieš šimtą metų vaistų nuo jos dar nebuvo, todėl ligonius siųsdavo į kalnus: ramybė, saulė, geras maistas ir švarus oras. Jie valandų valandas gulėdavo didelėse terasose, net žiemą, susisukę į antklodes.

Penktajame XX amžiaus dešimtmetyje atsirado antibiotikų, kurie šią ligą išgydo. Kalnų ligoninių nebereikėjo, ir daugelis jų liko tuščios. Apleistas pastatas atrodo paslaptingas, bet viduje pavojinga: supuvusios grindys, stiklai, krentančios plytos.""",
"chorreras": """„Chorrera“ ispaniškai – vieta, kur vanduo krenta ar trykšta srove. Aukščiau slėnyje upė dar jauna: siaura, greita ir triukšminga. Žemyn tekėdama ji surenka vandenį iš griovių, darosi platesnė ir ramesnė.

Upę galima palyginti su žmogaus gyvenimu: kalnuose ji laksto kaip vaikas, o lygumoje eina lėtai kaip senelis. Mes šiandien čia neisime, bet pažiūrėk žemėlapyje, iš kur ji atiteka. Mėlyna linija veda tiesiai į didžiuosius kalnus.""",
"parasparniai": """Parasparnis neturi variklio! Kaip jis kyla? Saulė įšildo žemę, šiltas oras kyla aukštyn kaip nematomas liftas. Pilotas suka ratus tame lifte, visai kaip grifai ir ereliai. Kartais jis net seka paukščius, nes šie geriausiai žino, kur oras kyla.

Sparnas susiūtas iš plono audinio, su daugybe kišenių. Lekiant pro angas priekyje įeina oras, sparnas išsipučia ir tampa tvirtas. Pilotas valdo jį dviem virvutėmis: patrauki dešinę – suki į dešinę. Prieš skrydį visada tikrinamas vėjas.""",
}
C = {
"bridge": "Tiltas per upę gali laikytis trimis būdais: gulėti ant krantų kaip lenta, remtis į arką arba kaboti ant lynų. Akmeninė arka tvirta todėl, kad akmenys spaudžia vienas kitą ir niekur negali iškristi. Kabantis tiltas – atvirkščiai: jo lynai įtempti. Pažiūrėk, kuris čia būdas! Ar randi vietą, kur tiltas įtvirtintas krante? Seniau tiltas pakeisdavo viso kaimo gyvenimą: nebereikėdavo bristi ar eiti ratu.",
"cave": "Urvai dažniausiai atsiranda ten, kur vanduo tūkstančius metų tirpdo ir plauna uolą. Viduje visus metus beveik vienoda temperatūra: vasarą ten vėsu, o žiemą šilčiau nei lauke. Todėl urvuose slėpėsi žmonės, piemenys su avimis, o šikšnosparniai juose miega ir dabar. Jei pamatysi šikšnosparnį – nežadink, žiemą jam labai svarbu taupyti jėgas. Vienam ir be šviesos į urvą eiti negalima.",
"cliff": "Stati uola – tarsi atversta Žemės knyga. Pažiūrėk į sluoksnius: kiekvienas atsirado kitu laiku, o apatiniai dažniausiai seniausi. Kartais kalnai kildami sluoksnius sulanksto kaip popierių. Uolų plyšiuose peri paukščiai, nes ten jų nepasiekia lapės. Prie krašto nesiartink: jis gali būti nutrupėjęs iš apačios, o iš viršaus to nesimato. Ir nemėtyk akmenų – apačioje gali būti žmonių.",
"climb": "Laipiojimo kelias uoloje – tai lyg galvosūkis: reikia sugalvoti, kur dėti kiekvieną ranką ir koją. Geri laipiotojai stumiasi kojomis, o rankomis tik laikosi, nes kojos daug stipresnės. Kiekvienas kelias turi vardą ir sunkumo skaičių. Ieškok uoloje blizgančių metalinių kilpų – prie jų segama virvė. Žemai prie žemės gali rasti baltų dėmių: tai magnezijos milteliai nuo rankų. Po laipiotojais nestovėk.",
"rock": "Uola atrodo amžina, bet ji nuolat keičiasi. Dieną saulė ją įkaitina, naktį ji atvėsta. Žiemą vanduo plyšiuose užšąla, išsiplečia ir skelia akmenį. Atskilę gabalai krenta, upė juos nešasi, daužo ir gludina, kol lieka apvalūs akmenukai, paskui smėlis. Paimk du akmenis: vieną aštrų, kitą apvalų. Kuris ilgiau keliavo upe? Oranžinės ir pilkos dėmės ant uolos – kerpės, labai lėtai augantys gyvi organizmai.",
"view": "Geras žvalgas apžiūri vaizdą iš kairės į dešinę, o paskui nuo toli iki arti. Pabandyk rasti: upę, kelią, kaimą, aukščiausią kalną ir ką nors, kas juda. Tolimi kalnai atrodo melsvi – tai oras tarp tavęs ir jų išsklaido mėlyną šviesą. Kuo mėlynesnis kalnas, tuo jis toliau! Ištiesk ranką ir nykščiu uždenk namą. Štai koks mažas pasaulis iš viršaus.",
"water": "Ispanijoje kaimuose ir prie takų dažnai rasi akmeninį fontanėlį ar girdyklą. Čia žmonės pildydavo ąsočius, skalbdavo, girdydavo gyvulius ir pasikeisdavo naujienomis. Vanduo dažniausiai atbėga pats iš aukščiau esančio šaltinio, be jokio siurblio. Ieškok užrašo: „agua potable“ – geriamas, „no potable“ – negeriamas. Jei užrašo nėra, paklausk suaugusio ir geriau gerk iš savo gertuvės.",
"spring": "Iš kur šaltinyje vanduo? Lietus ir tirpstantis sniegas susigeria į žemę ir lėtai keliauja pro plyšius bei smėlį. Kai pasiekia sluoksnį, pro kurį nebegali prasiskverbti, vanduo teka juo į šoną ir kalno šlaite išlenda į paviršių. Kelionė gali trukti dienas, o kartais daug metų! Todėl šaltinis teka ir tada, kai seniai nelijo, o jo vanduo vasarą atrodo šaltas. Aplink ieškok samanų ir drėgmę mėgstančių augalų.",
"fall": "Krioklys atsiranda ten, kur upė nuteka nuo kietos uolos ant minkštesnės. Minkštą ji išgraužia greičiau, ir susidaro laiptas. Apačioje krentantis vanduo išmuša duobę. Baltos putos – tai daugybė oro burbuliukų. Po lietaus krioklys riaumoja, o vasaros pabaigoje gali visai išdžiūti. Jei šviečia saulė, atsistok nugara į ją ir ieškok vaivorykštės vandens dulkėse. Akmenys aplink šlapi ir labai slidūs!",
"stream": "Mažas upelis – didelės upės pradžia. Kalnuose lietaus vanduo suteka į griovius, grioviai į upelius, upeliai į upę, o upė keliauja iki jūros. Andalūzijoje daug griovių vasarą būna visai sausi. Bet pažiūrėk į dugną: apvalūs akmenys rodo, kad čia kartais teka stipri srovė. Lyjant grioviuose nestovėk, nes vanduo gali atbėgti staiga. Ar matai pėdsakų purve? Gyvūnai čia ateina gerti.",
"weir": "Slenkstis sulaiko upę kaip žemas akmeninis laiptas. Virš jo vanduo ramus ir gilesnis, o už jo putoja. Pakeltas vanduo gali pats nutekėti į kanalą, o kanalas jį nuneša į laukus, malūną ar elektrinę. Andalūzijoje tokie kanalai vadinami „acequia“, ir kai kurie jų labai seni. Prie slenksčio nežaidžiama: po juo vanduo sukasi ir gali įtraukti net gerą plaukiką.",
"ford": "Brasta – sekli vieta upei pereiti. Seniau prie brastų susitikdavo keliai. Sekli vieta dažniausiai plati, vanduo joje raibuliuoja ir čiurlena, o gili – siaura, tyli ir tamsi. Kalnų vanduo šaltas ir stipresnis, nei atrodo. Akmenys slidūs, nes juos dengia dumbliai. Eik tik su suaugusiu, o jei po lietaus vanduo rudas ir greitas – neik visai.",
"hydro": "Vandens elektrinė paverčia krentantį vandenį elektra. Aukščiau upėje dalis vandens nukreipiama į kanalą, kuris teka šlaitu beveik lygiai. Paskui vanduo krenta žemyn storu vamzdžiu ir trenkia į ratą su mentėmis – turbiną. Turbina suka generatorių, kuriame prie varinių vielų sukasi magnetai, ir atsiranda elektra. Vanduo grįžta į upę: jis nedingsta, tik atiduoda savo jėgą. Kuo aukščiau krenta ir kuo daugiau jo, tuo daugiau elektros. Tokiai elektrinei nereikia nei anglies, nei dujų – jos kuras yra lietus ir sniegas. Ar randi storą vamzdį ant šlaito? Ar girdi gaudimą? Prie kanalo ir į vidų neik.",
"power": "Bokštas laiko laidus aukštai, nes jais teka labai aukštos įtampos elektra. Taip ją siųsti geriau: pakeliui mažiau pavirsta šiluma ir dingsta. Stikliniai ar keraminiai „dubenėliai“ prie laidų vadinasi izoliatoriai – jie nepraleidžia elektros į bokštą. Kaimo pakraštyje transformatorius įtampą sumažina, ir tada ji tinka tavo lempai. Kartais laidai dūzgia, ypač kai drėgna. Bokšto neliesk ir į jį nelipk niekada, o per audrą po juo nestovėk.",
"ruin": "Kas čia gyveno? Pabūk detektyvu. Ieškok, kur buvo durys, langai, krosnis. Storos sienos saugojo nuo karščio, o maži langai – nuo saulės. Pirmiausia sugenda stogas. Kai jis įgriūva, lietus plauna sienas, plyšiuose įsikuria augalai, o jų šaknys akmenis stumia vis toliau. Griuvėsiuose gyvena driežai, pelėdos ir vorai. Į vidų neik ir ant sienų nelipk: akmenys laikosi silpnai.",
"era": "Kūlimo aikštelė – akmenimis grįstas ratas grūdams iškulti. Ant jo paskleisdavo javus, o mulas ar arklys eidavo ratu ir tempdavo sunkią lentą. Varpos sutrupėdavo, grūdai iškrisdavo. Tada viską mesdavo į orą šakėmis: vėjas nunešdavo lengvus pelus, o sunkūs grūdai nukrisdavo atgal. Todėl aikšteles rengdavo vėjuotose vietose. Vėliau atsirado kombainai, ir ratai liko tušti. Pabandyk apeiti ratą kaip mulas – kiek žingsnių?",
"peak": "Viršūnė – vieta, nuo kurios visos pusės veda žemyn. Kuo aukščiau, tuo vėsiau ir vėjuočiau, o oras retesnis. Kalnai čia tebekyla: Afrika labai lėtai stumiasi link Europos, ir žemė tarp jų raukšlėjasi kaip stumiamas kilimas. Tuo pat metu lietus ir ledas kalnus dildo. Pažiūrėk aplink: kuri viršūnė aukščiausia? Artėjant audrai nuo viršūnės reikia iš karto leistis, nes žaibas mėgsta aukščiausias vietas.",
"saddle": "Balnakalnis tikrai panašus į balną: iš dviejų pusių kyla kalnai, iš kitų dviejų leidžiasi slėniai. Tai žemiausia vieta keteroje, todėl čia lengviausia pereiti į kitą pusę. Taip keliavo piemenys, prekeiviai ir net paukščių pulkai. Vėjas čia dažnai stiprus, nes visas oras veržiasi pro tą patį tarpą – kaip pro praviras duris. Ar skruostu jauti, iš kurios pusės pučia?",
"farm": "„Cortijo“ – Andalūzijos kaimo sodyba. Sienos dažnai baltos, nes balta spalva atspindi saulę, ir viduje lieka vėsiau. Storos sienos, maži langai, kiemas viduryje – viskas sugalvota karščiui. Aplink auga alyvmedžiai, migdolai, daržovės. Alyvmedis gali gyventi šimtus metų ir vis dar vesti vaisius! Daug sodybų privačios, todėl į kiemą neik. O šuo prie vartų tikriausiai lojimu tik praneša: aš čia dirbu.",
"bee": "Viename avilyje gali gyventi dešimtys tūkstančių bičių! Viena motinėlė deda kiaušinėlius, o darbininkės valo, maitina, saugo ir skraido nektaro. Radusi gerų žiedų, bitė grįžta ir šokiu parodo kitoms, kur skristi. Per visą gyvenimą viena bitė pagamina tik mažą šaukštelio dalį medaus. Siera Nevadoje bitės renka nektarą nuo čiobrelių ir rozmarinų. Praeik ramiai, nemojuok rankomis ir nestovėk prieš avilio angą.",
"tree": "Medis – gyvas siurblys: šaknys geria vandenį, kamienas neša jį aukštyn, o lapai jį išgarina. Lapai iš saulės šviesos, oro ir vandens pasigamina maisto ir išleidžia deguonį, kuriuo kvėpuojame. Kamiene kasmet atsiranda naujas žiedas, todėl pagal nupjauto medžio žiedus galima suskaičiuoti amžių. Čia vasarą sausa, tad daugelio medžių lapai maži ir kieti. Paliesk žievę: ar ji lygi, ar suskeldėjusi? Kas joje gyvena?",
"gate": "Vartai kalnuose saugo ne namus, o gyvulius: avis, ožkas, karves. Piemuo nori, kad jos ganytųsi ten, kur yra žolės, ir neišeitų ant kelio. Taisyklė paprasta: palik vartus tokius, kokius radai. Buvo uždaryti – uždaryk ir patikrink, ar užsikabino. Jei už vartų ganosi banda, eik ramiai, nebėk ir neik tarp motinos ir jauniklio. Skambučiai ant kaklo padeda piemeniui išgirsti, kur jo gyvuliai.",
"village": "Kalnų kaimų gatvelės siauros ir vingiuotos ne be reikalo: jose beveik visada yra šešėlio. Namai balti, kad atspindėtų saulę. Dieną, kai karščiausia, daug kas uždaryta – žmonės ilsisi, tai vadinama „siesta“. Vakare gatvės vėl atgyja. Pabandyk ispaniškai pasisveikinti: „hola“ – labas, „buenos días“ – labas rytas, „gracias“ – ačiū. Kalnuose sutikti žmonės beveik visada sveikinasi, tad atsakyk ir tu!",
"place": "Seni vietų vardai – trumpos istorijos. Piemenys ir ūkininkai pavadindavo kiekvieną uolą, griovį ir pievą, kad galėtų susikalbėti be žemėlapio. Vardas dažnai pasako, kas ten buvo: šaltinis, malūnas, balandžiai, saulėtas šlaitas ar koks nors žmogus. Daug vardų Granados krašte atėjo iš arabų kalbos, nes čia šimtus metų gyveno musulmonai. Pažiūrėk aplink: kaip šią vietą pavadintum tu?",
"animal": "Laukinius gyvūnus lengviau pamatyti tam, kas stovi tyliai. Sustok vienai minutei, nejudėk ir klausykis. Ieškok ne gyvūno, o judesio. Žiūrėk ir į žemę: pėdsakai, išmatos, nugraužtos žolės pasako, kas čia buvo. Daug gyvūnų aktyviausi anksti ryte ir vakare, o vidurdienį ilsisi. Nesiartink, nemaitink ir nevyk: jiems reikia jėgų, o žmonių maistas jiems kenkia. Geriausia nuotrauka – iš tolo.",
"info": "Rodyklės ir lentos – tako kalba. Ispanijoje raidės SL reiškia trumpą vietinį taką (balta ir žalia), PR – vienos dienos taką (balta ir geltona), o GR – labai ilgą taką (balta ir raudona), kartais per visą šalį. Dvi lygiagrečios juostelės: eini teisingai. Kryžius: ne ten. Užlenktos: bus posūkis. Prieš eidamas toliau, rask lentoje, kur esi dabar, ir parodyk pirštu, kur eisime.",
}
if __name__ == "__main__":
    out = sys.argv[1]
    json.dump({"poi": P, "cat": C}, open(out, "w"), ensure_ascii=False, separators=(",", ":"))
    n = {k: len(v.split()) for k, v in {**P, **C}.items()}; print(len(P), len(C), "words", min(n.values()), max(n.values()), sorted(n.items(), key=lambda x: x[1])[:6])
