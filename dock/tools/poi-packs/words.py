"""Names that give a place away when OSM only says "café" or "shop" (owner 2026-12-22: "keywords in all European
languages, subject to the current country"). A country's own languages plus the words used everywhere; other
languages stay out, or a word that means something else there would match. Lower case, no accents (see plain())."""
import re
import unicodedata

SWEETS = {
    "*": "patisserie cake cupcake dessert donut doughnut gelato gelateria ice-cream icecream creperie crepes waffle churros churreria brownie cheesecake macaron",
    "es": "pasteleria confiteria reposteria churreria heladeria heladeria chocolateria dulceria dulces bolleria tartas helados",
    "ca": "pastisseria xurreria gelateria xocolateria pastissos", "gl": "pasteleria confeitaria xeadaria churraria", "eu": "gozotegia izozkitegia",
    "pt": "pastelaria confeitaria gelataria doceria doces pasteis gelados bolos",
    "fr": "patisserie glacier chocolatier chocolaterie gaufre gaufres salon-de-the biscuiterie", "it": "pasticceria gelateria cioccolateria cremeria pasticcerie cornetteria",
    "de": "konditorei eiscafe eisdiele torten kuchen eissalon", "nl": "banketbakkerij ijssalon wafels patisserie taart", "pl": "cukiernia lodziarnia lody paczki paczkarnia",
    "cs": "cukrarna zmrzlina zmrzlinarna", "sk": "cukraren zmrzlina", "hu": "cukraszda fagyizo fagylaltozo retes", "sl": "slascicarna sladoled", "hr": "slasticarna sladoled",
    "sr": "poslasticarnica sladoled посластичарница", "ro": "cofetarie patiserie gelaterie", "bg": "сладкарница сладолед sladkarnitsa", "mk": "слаткарница сладолед",
    "el": "ζαχαροπλαστειο παγωτο zacharoplasteio", "sq": "pasticeri embelsira akullore", "tr": "pastane tatlici dondurma baklava", "lt": "konditerija cukraine ledaine spurgos desertai",
    "lv": "konditoreja saldejums", "et": "kondiitri jaatis kohvik-pagar", "fi": "konditoria jaatelo", "sv": "konditori glassbar", "da": "konditori isbutik ismejeri", "no": "konditori iskrem",
    "is": "isbud konditori", "mt": "pastizzeria", "uk": "кондитерська морозиво", "be": "кандытарская",
}
BAZAAR = {
    "*": "bazaar bazar",
    "es": "chino multiprecio todo-a-cien todo-a-1 oriental", "ca": "basar multipreu xines", "gl": "bazar chines", "pt": "chinesa chines chineses loja-china", "fr": "bazar tout-a-1 destock",
    "it": "bazar casa-cina tutto-a-1 cinese", "de": "euroshop 1-euro sonderposten", "nl": "euroland euroshop", "pl": "wszystko-po chinski", "cs": "vietnamske levne-zbozi", "sk": "cinsky", "hu": "kinai 100-forintos",
    "sl": "kitajska", "hr": "kineska kineski", "sr": "kineska kineski", "ro": "chinezesc", "bg": "китайски", "el": "κινεζικα", "tr": "bir-milyoncu", "lt": "viskas-po", "lv": "viss-par",
}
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
        out.update(plain(w.replace("-", " ")) for w in table.get(lang, "").split())
    return out


def matcher(table, cc):
    """name → does one of the words stand in it (as a whole word, plural s allowed)?"""
    rx = re.compile(r"\b(?:" + "|".join(sorted((re.escape(w) for w in words_for(table, cc)), key=len, reverse=True)) + r")s?\b")
    return lambda name: bool(name and rx.search(plain(name)))
