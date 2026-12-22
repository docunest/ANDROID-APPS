"""Names that give a place away when OSM only says "café" or "shop" (owner 2026-12-22: "keywords in all European
languages, subject to the current country"). A country's own languages plus the words used everywhere; other
languages stay out, or a word that means something else there would match. Lower case, no accents (see plain())."""
import re
import unicodedata

SWEETS = {
    "*": "patisserie patisseries pastry pastries cake cakes cupcake dessert desserts donut doughnut donuts gelato gelateria gelati ice-cream icecream creperie crepes crepe waffle waffles churros churreria churro brownie cookie cookies muffin cheesecake macaron tiramisu frozen-yogurt froyo milkshake bubble-tea croissant cinnamon-roll chocolate sweets candy bakery bake-shop dunkin krispy-kreme llaollao smooy haagen-dazs ben-jerry-s amorino venchi grom starbucks tim-hortons cinnabon",
    "es": "pasteleria pasteleriacafeteria confiteria reposteria reposteria churreria heladeria chocolateria dulceria dulces dulce bolleria bolleria-artesana tarta tartas tarteria helado helados horchateria horchata obrador panaderia turroneria turron bomboneria bombones golosinas chuches gominolas crepes creperia gofres gofreria berlinas palmeras milhojas roscos bizcocho magdalenas merengue torrijas rosquillas granier santagloria manolo-bakes viena-capellanes la-mallorquina rodilla la-ibense jijonenca los-italianos",
    "ca": "pastisseria xurreria gelateria xocolateria pastissos", "gl": "pasteleria confeitaria xeadaria churraria", "eu": "gozotegia izozkitegia",
    "pt": "pastelaria confeitaria gelataria doceria doces doce pasteis pastel-de-nata pasteis-de-nata nata natas gelados gelado bolos bolo padaria chocolataria bombonaria waffles crepes santini olá padaria-portuguesa manteigaria",
    "fr": "boulangerie viennoiserie confiserie macarons beignets eclair tartes salon-de-the patisserie glacier chocolatier chocolaterie gaufre gaufres salon-de-the biscuiterie", "it": "pasticceria gelateria cioccolateria cremeria pasticcerie cornetteria",
    "de": "konditorei eiscafe eisdiele torten kuchen eissalon", "nl": "banketbakkerij ijssalon wafels patisserie taart", "pl": "cukiernia lodziarnia lody paczki paczkarnia",
    "cs": "cukrarna zmrzlina zmrzlinarna", "sk": "cukraren zmrzlina", "hu": "cukraszda fagyizo fagylaltozo retes", "sl": "slascicarna sladoled", "hr": "slasticarna sladoled",
    "sr": "poslasticarnica sladoled посластичарница", "ro": "cofetarie patiserie gelaterie", "bg": "сладкарница сладолед sladkarnitsa", "mk": "слаткарница сладолед",
    "el": "ζαχαροπλαστειο παγωτο zacharoplasteio", "sq": "pasticeri embelsira akullore", "tr": "pastane tatlici dondurma baklava", "lt": "konditerija cukraine ledaine spurgos desertai",
    "lv": "konditoreja saldejums", "et": "kondiitri jaatis kohvik-pagar", "fi": "konditoria jaatelo", "sv": "konditori glassbar", "da": "konditori isbutik ismejeri", "no": "konditori iskrem",
    "is": "isbud konditori", "mt": "pastizzeria", "uk": "кондитерська морозиво", "be": "кандытарская",
}
# Chinese-run shops for everything (owner 2026-12-22: "create a dictionary of 500 keywords how it could be called, do it").
# BAZAAR: words that mean one in any shop's name. ORIENT: the same in every country. GENERAL: words that only count for a
# shop that sells a bit of everything. Written as is, "-" for a space.
BAZAAR = {
    "*": "bazaar bazar basar bazzar super-bazar hiper-bazar mega-bazar euro-bazar",
    "es": "chino chinos china chinas chinees todo-a-cien todo-a-100 todo-a-1 todo-a-un-euro todo-a-euro todo-un-euro todo-1-euro todo-euro todoeuro todo-100 todo100 veinte-duros 20-duros multiprecio multiprecios multi-precio multi-precios multitienda multi-tienda multihogar multi-hogar multibazar "
          "multiproductos multieuro multi-euro merkaeuro merka-euro mercaeuro merca-euro merkachina mercachina mercachino merkachino merkaasia mercaasia merkahogar mercahogar merkabazar mercabazar eurochina euro-china eurochino euroasia euro-asia "
          "hipereuro hiper-euro hiperasia hiper-asia hiperchina hiper-china hiperchino hiperchollo hiper-chollo hiperhogar hiper-hogar hiperoriente hiper-oriente hiperoriental supereuro super-euro superasia super-asia superchina super-china superchino "
          "megaeuro mega-euro megaasia mega-asia megachina mega-china megahogar mega-hogar maxi-hogar maxihogar maxi-china maxichina maxi-euro oriental orientales oriente gran-oriente casa-oriente casa-china casa-asia casa-oriental tienda-china tienda-de-chinos tienda-asiatica "
          "bazar-chino bazar-oriental bazar-asia bazar-hogar bazar-euro superoferta super-oferta superofertas",
    "ca": "basar xines xinesos xina multipreu multipreus tot-a-cent tot-a-100 tot-a-1 tot-a-un-euro orient oriental", "gl": "chines chinesa chineses todo-a-cen multiprezo multiprezos oriental", "eu": "txinatar txinatarra txina",
    "pt": "chinesa chinesas chines chineses china loja-china loja-chinesa loja-do-chines loja-dos-chineses loja-dos-300 trezentos tudo-a-1-euro tudo-a-1 euro-china hiper-china hiper-asia mega-china super-china oriental oriente casa-china casa-oriental grande-muralha multi-china multi-oriente",
    "fr": "chinois chinoise tout-a-1 tout-a-un-euro tout-a-2-euros destock bazar-chinois asiatique", "it": "casa-cina cinese cinesi cina tutto-a-1 tutto-a-un-euro tutto-1-euro euro-cina mercatone-cinese orientale",
    "de": "euroshop 1-euro ein-euro sonderposten chinesisch", "nl": "euroland euroshop chinees chinese-winkel", "pl": "wszystko-po wszystko-za chinski chinskie chinczyk centrum-chinskie", "cs": "vietnamske levne-zbozi cinske", "sk": "cinsky cinske cinsky-obchod", "hu": "kinai 100-forintos",
    "sl": "kitajska kitajski", "hr": "kineska kineski kineska-trgovina kineski-ducan", "sr": "kineska kineski kineska-prodavnica", "ro": "chinezesc chinezi magazin-chinezesc", "bg": "китайски", "mk": "кинески", "el": "κινεζικα κινεζικο", "sq": "kinez", "tr": "bir-milyoncu cin-pazari", "lt": "viskas-po kinu", "lv": "viss-par",
    "et": "hiina", "fi": "kiinalainen", "sv": "kinesisk kinashop", "da": "kinesisk", "no": "kinesisk", "is": "kinversk", "mt": "cinizi", "uk": "китайський", "be": "кітайскі",
}
ORIENT = ("china-home china-house china-town chinatown china-store china-shop china-market china-moda china-center china-city china-mall china-bazar china-express chinees-store chinese-store chinese-shop chinese-market chinese-bazaar "
          "asia-home asia-house asia-store asia-shop asia-market asia-center asia-city asia-bazar asian-store asian-shop asian-market home-asia hogar-asia mundo-asia mundo-china mundo-oriental "
          "beijing bejing beijin pekin peking shanghai sanghai shangai xangai changhai hong-kong hongkong guangzhou canton cantón shenzhen wenzhou qingtian zhejiang hangzhou nanjing nankin tianjin wuhan chengdu chongqing suzhou ningbo fujian fuzhou xiamen qingdao dalian harbin yunnan sichuan hunan hainan taiwan taipei macao macau yiwu lishui jiangsu jiangnan shandong guangdong "
          "gran-muralla la-muralla muralla-china gran-dragon dragon-de-oro dragon-dorado dragon-rojo dragon-oriental dragon-chino oro-dragon golden-dragon red-dragon casa-dragon panda-store oso-panda yin-yang yinyang feng-shui fengshui loto-de-oro flor-de-loto bambu-store gran-china nueva-china new-china nuevo-oriente nuevo-siglo gran-mundo-oriental "
          "jin-yang jing-yang jin-long jinlong long-feng da-tong datong fu-xing hao-hao hao-yun mei-mei ni-hao nihao xie-xie da-jia dajia da-zhong wan-jia wanjia wan-da wanli hua-xia huaxia zhong-hua zhonghua zhong-guo mei-hua meihua mei-jia meijia jia-jia jiajia hong-da hongda hong-fa hongfa fa-da hua-long hualong tian-tian tiantian ping-an "
          "wang chen zhang huang zhou zhao zhu xiao xie xu xia xin xing xiang xiong guo jiang jiao liang liao ouyang qian qiu qing quan shao shen shi-shi song tang tian wei weng wu yang ye yuan zeng zheng zhong zou lin-lin")
GENERAL = ("euro euros eurohome euro-home eurostore euro-store eurohogar euro-hogar eurotienda euro-tienda euromarket euro-market euromania euromundo euro-mundo euroland euro-land eurotodo eurocity euro-city euroshop euro-shop mundo-euro mundo-hogar mundohogar mundo-mix merka merca-hogar todo todotodo todo-hogar todohogar "
           "de-todo un-poco-de-todo tiene-de-todo tienes-de-todo hay-de-todo casa-de-todo hogar menaje menajes regalos-y-hogar hiper hiperhogar superhogar super-hogar mega megastore mega-store maxi maxistore maxi-store multi multistore outlet-hogar chollo chollos chollazo ofertas gangas ganga ahorro ahorra-mas low-cost lowcost barato baratos baratisimo buen-precio "
           "precio-unico precios-bajos super-precio superprecios feliz casa-feliz mundo-feliz familia-feliz buena-suerte la-suerte fortuna gran-fortuna prosperidad siglo-xxi siglo-21 nuevo-mundo mundo-nuevo asia dragon panda bambu loto jade kung-fu home-market hogar-y-moda moda-y-hogar variedades miscelanea novedades 1-euro 2-euros 100-pesetas cien 99-centimos 0-99 "
           "tudo loja-tudo preco-unico casa-e-lar utilidades utilidades-domesticas quinquilharias bom-preco casalinghi tutto risparmio convenienza solderie foirfouille gifi action tedi kik flying-tiger normal hema woolworth pepco")
# Fast-food chains by name, for the many without a brand on the map.
CHAINS = ("mcdonald-s mcdonalds mc-donalds burger-king kfc kentucky-fried-chicken popeyes taco-bell five-guys carl-s-jr tgb the-good-burger subway telepizza domino-s dominos domino-s-pizza pizza-hut papa-john-s papa-johns little-caesars pizza-movil pizzamovil 100-montaditos cien-montaditos pans-company pans-y-company bocatta rodilla "
          "llaollao foster-s-hollywood goiko vicio burger-ranch h3 h3-hamburguer telepizza-express o-tacos otacos speed-burger brioche-doree nordsee hans-im-gluck burgerme vapiano l-osteria backwerk ditsch autogrill spizzico old-wild-west roadhouse alice-pizza febo hesburger max-burgers max-hamburgare sibylla joe-the-juice jafflz spudulike "
          "greggs wimpy wendy-s dunkin starbucks costa-coffee tim-hortons dairy-queen north-fish salad-story da-grasso telepizza-pt pizza-dominium sbarro wok-to-walk")
LANGS = {
    "es": "es ca gl eu", "pt": "pt", "fr": "fr ca eu", "it": "it de", "de": "de", "ad": "ca es fr", "at": "de", "ch": "de fr it", "li": "de", "lu": "fr de", "be": "nl fr de", "nl": "nl", "gb": "", "ie": "",
    "pl": "pl", "cz": "cs", "sk": "sk hu", "hu": "hu", "si": "sl it", "hr": "hr", "ba": "hr sr", "rs": "sr", "me": "sr", "ro": "ro hu", "md": "ro", "bg": "bg", "mk": "mk sq", "gr": "el", "cy": "el tr", "al": "sq", "xk": "sq sr",
    "tr": "tr", "lt": "lt", "lv": "lv", "ee": "et", "fi": "fi sv", "se": "sv", "dk": "da", "no": "no", "is": "is", "mt": "mt it", "ua": "uk", "by": "be",
}


def plain(s):
    s = unicodedata.normalize("NFD", (s or "").lower())
    return re.sub(r"[^\w]+", " ", "".join(c for c in s if not unicodedata.combining(c)).replace("ł", "l")).strip()


def words_for(table, cc):
    out = set()
    for lang in ["*"] + LANGS.get(cc, "").split():
        out.update(split(table.get(lang, "")))
    return out


def split(words):
    return {plain(w.replace("-", " ")) for w in words.split()} - {""}


def rx(words):
    return re.compile(r"\b(?:" + "|".join(sorted((re.escape(w) for w in words), key=len, reverse=True)) + r")s?\b")


def matcher(table, cc):
    """name → does one of the words stand in it (as a whole word, plural s allowed)?"""
    r = rx(words_for(table, cc))
    return lambda name: bool(name and r.search(plain(name)))


HAN = re.compile("[\u3400-\u9fff]")
# Chinese written in our letters: whole syllables only, with a sound the languages here don't write that way.
_FINALS = "iang|iong|uang|ang|eng|ing|ong|iao|ian|uai|uan|ai|ei|ao|ou|an|en|in|un|ia|ie|iu|ua|ue|ui|uo|a|e|i|o|u"
_WORD = re.compile(rf"(?:(?:zh|ch|sh|[bpmfdtnlgkhjqxrzcsyw])(?:{_FINALS}))+")
_SIGN = re.compile(r"(?:^|[aeioung])(?:x[iu]|zh|qi(?:a|n|u|$)|jian)|^x[iu]|[bdghlmnt]iang|[hgk]uang")
_NOT = set("taxi maxi dixi luxe lexus texas mexico xiqui quixote quiosque quinqui xiringuito quique quiche quijote quina quino xixona xiana xube xicara".split())


def pinyin(name):
    return any(len(w) > 2 and w not in _NOT and _WORD.fullmatch(w) and _SIGN.search(w) for w in plain(name).split())


def bazaar(cc):
    """(names, sells everything?) → is it a Chinese-run shop, however it's called?"""
    sure, orient, general = rx(words_for(BAZAAR, cc)), rx(split(ORIENT)), rx(split(GENERAL))

    def test(names, everything):
        for n in names:
            if not n: continue
            p = plain(n)
            if HAN.search(n) or sure.search(p) or (everything and (orient.search(p) or general.search(p) or pinyin(n))): return True
        return False
    return test


is_chain = (lambda r: lambda name: bool(name and r.search(plain(name))))(rx(split(CHAINS)))
