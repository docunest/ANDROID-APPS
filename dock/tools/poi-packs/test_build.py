"""python3 test_build.py — the rules that need no map file."""
import build
import words

build.is_sweet, build.is_bazaar = words.matcher(words.SWEETS, "es"), words.bazaar("es")
L = build.layer_of

# Sweets, chains, bazaars and malls in; restaurants, bars, plain cafés and kebab corners out.
assert L({"amenity": "cafe", "name": "Pastelería San José"}) == "pastry"
assert L({"amenity": "cafe", "name": "Churrerías Paco"}) == "pastry"
assert L({"amenity": "cafe", "name": "Café Central"}) is None
assert L({"amenity": "cafe", "cuisine": "coffee_shop;cake"}) == "pastry"
assert L({"amenity": "restaurant", "name": "Pastelería y Restaurante"}) is None
assert L({"amenity": "fast_food", "brand": "Burger King"}) == "fastfood"
assert L({"amenity": "fast_food", "name": "Kebab Ali"}) is None
assert L({"amenity": "fast_food", "cuisine": "ice_cream"}) == "pastry"
assert L({"shop": "gift", "name": "Bazar Chino"}) == "bazaar"
assert L({"shop": "gift", "name": "Recuerdos"}) is None
assert L({"shop": "mall", "name": "Nevada"}) == "mall"
# Real names around Torrox (owner's drive 2026-12-22: "at least 10 in this city alone").
for n in ("Wuxu Superestrella", "EM Home Market Chinees", "Merka Euro", "China Home", "Jing Yang Bazar", "Bazar Beijing", "Todo a 100", "Hiper Asia", "Casa Feliz", "Zhen Hua", "百元店"):
    assert L({"shop": "department_store", "name": n}) == "bazaar" and "Chinese" in build.info_of("bazaar", {"shop": "department_store", "name": n}), n
assert L({"shop": "clothes", "name": "Moda China"}) == "bazaar" and L({"shop": "toys", "name": "Multiprecio Ana"}) == "bazaar"
for n in ("Zara", "Mango", "Luna", "Todo Moda", "Quique"): assert L({"shop": "clothes", "name": n}) is None, n
assert L({"shop": "department_store", "name": "El Corte Inglés", "brand:wikidata": "Q1"}) == "mall"
assert L({"shop": "supermarket", "name": "Supermercado Oriental"}) == "grocery"
assert L({"amenity": "fast_food", "name": "McDonald's Nerja"}) == "fastfood" and L({"amenity": "fast_food", "name": "Kebab León"}) is None
assert not words.pinyin("Taxi Quiosco Maxi Lexus Mexico") and words.pinyin("Xin Xin")
assert len(words.words_for(words.BAZAAR, "es") | words.split(words.ORIENT) | words.split(words.GENERAL)) >= 400

# Words belong to their country; accents and other alphabets work.
pt, es, bg, lt = (words.matcher(words.SWEETS, c) for c in ("pt", "es", "bg", "lt"))
assert pt("Pastelaria Aloma") and pt("Confeitaria Nacional") and not pt("Cukiernia")
assert bg("Сладкарница Неделя") and lt("Vero Cafe ledainė") and not es("Ledainė")
assert set(words.SWEETS) - {"*"} >= {l for v in words.LANGS.values() for l in v.split()}, "a language without words"

# A motorway going north (x = 0) and its other half going south beside it (30 m west).
r = build.Roads()
r.add([(40.0, -3.0), (40.02, -3.0)])
r.add([(40.02, -3.00035), (40.0, -3.00035)])
assert r.beside(40.01, -2.9995, 160) == 0      # east of it: only going north
assert r.beside(40.01, -3.0009, 160) == 180    # west: only going south
assert r.beside(40.01, -2.99, 160) is None     # 850 m away
print("ok")
