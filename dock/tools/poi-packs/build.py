#!/usr/bin/env python3
"""Offline POI pack for the Dock (one country): OSM extract → small SQLite file.

The same layers as MapPal's Road ahead (MapPal lib/dock/road.ts ROAD_LAYERS / layerOf / infoOf),
so the car finds the nearest fuel, rest area, camper service … with no signal at all.

    osmium tags-filter <country>-latest.osm.pbf $(cat filter.txt) -o small.osm.pbf
    python3 build.py small.osm.pbf poi-<cc>.sqlite --country <cc> --source-date <YYYY-MM-DD>

Table poi(osm, layer, lat, lng, name, brand, info, sub, hours, road, addr, web), indexed by (layer, lat). The last
five (2026-12-22, for Car home's Explore): the OSM kind, opening_hours as mapped, the direction of the motorway or
dual carriageway it lies beside (degrees; only traffic going that way gets in), the address and the website. — the Dock asks
"layer X within this box" and sorts by distance itself. No R-tree: not every Android SQLite has it.
"""
import argparse
import math
import os
import re
import sqlite3
import sys
import time

import osmium

import words

VERSION = 1

# Layer order for the web chunks (rows carry the index). Append only — the web app reads it from the manifest.
LAYERS = ["fuel", "rest", "toilets", "water", "grocery", "dump", "aire", "limit", "playground", "picnic", "beach",
          "works", "power", "quarry", "dam", "bridge", "airport", "castle", "viewpoint", "lighthouse", "parking",
          "pastry", "fastfood", "bazaar", "mall"]
CAR_ONLY = {"parking", "pastry", "fastfood", "bazaar", "mall"}  # many rows, only the dock map shows them — not in the web chunks
CELL = 4  # web cells are 1/4° (~28 km north–south)
WEB_CHUNK_BYTES = 6_000_000  # JSON before gzip (~2 MB gzipped) — small enough for a Vercel function to pass on


def layer_of(t):
    g = t.get
    if g("amenity") == "fuel": return "fuel" if diesel_maybe(t) else None
    if g("highway") in ("rest_area", "services"): return "rest"
    if g("amenity") == "sanitary_dump_station": return "dump"
    if g("tourism") in ("caravan_site", "camp_site"): return "aire"
    if g("highway") and (g("maxheight") or g("maxweight")): return "limit"
    if g("amenity") == "toilets": return "toilets"
    if g("amenity") == "drinking_water": return "water"
    if g("shop") in ("supermarket", "convenience"): return "grocery"
    if g("leisure") == "playground": return "playground"
    if g("tourism") == "picnic_site": return "picnic"
    if g("natural") == "beach" and g("name"): return "beach"
    if g("man_made") == "works" and g("name"): return "works"
    if g("power") == "plant": return "power"
    if g("landuse") == "quarry" and g("name"): return "quarry"
    if g("waterway") == "dam" and g("name"): return "dam"
    if g("bridge") and g("bridge") != "no" and g("name"): return "bridge"
    if g("aeroway") == "aerodrome" and g("name") and g("iata"): return "airport"
    if g("historic") == "castle" and g("name"): return "castle"
    if g("tourism") == "viewpoint" and g("name"): return "viewpoint"
    if g("man_made") == "lighthouse": return "lighthouse"
    if g("amenity") == "parking" and parking_useful(t): return "parking"
    return snack_or_shop(t)


# Explore's Snack and Shopping tabs (owner 2026-12-22: "patisseries / desserts, fast food chains. We don't go to
# restaurants"; "groceries, Chinese bazaars, major malls").
SWEET_CUISINE = {"cake", "dessert", "donut", "ice_cream", "crepe", "waffle", "churro", "pastry", "frozen_yogurt", "chocolate"}
is_sweet = lambda name: False  # set for the country in main
is_bazaar = lambda names, everything: False
# A shop that sells a bit of everything: vague words ("Euro Hogar", "Merka") count there. In the others only the sure ones ("Bazar", "Chino").
EVERYTHING = {"variety_store", "general", "houseware", "household", "gift", "department_store", "yes", "party", "wholesale"}
OTHER_SHOP = {"kitchen", "interior_decoration", "hardware", "doityourself", "toys", "stationery", "fashion_accessories", "bag", "electronics", "furniture", "clothes", "shoes", "kiosk"}


def names_of(t):
    return [t.get(k) for k in ("name", "brand", "operator", "alt_name", "old_name", "official_name", "name:en", "name:zh", "name:es")]


def chinese(t):
    """A Chinese-run shop by any of its names, wherever the mapper filed it."""
    s = t.get("shop")
    return (s in EVERYTHING or s in OTHER_SHOP) and is_bazaar(names_of(t), s in EVERYTHING)


def snack_or_shop(t):
    g = t.get
    if g("disused") == "yes" or g("access") in ("private", "no"): return None
    if g("shop") in ("pastry", "confectionery", "bakery", "ice_cream", "chocolate") or g("amenity") == "ice_cream": return "pastry"
    if g("amenity") == "cafe" and (SWEET_CUISINE & set(re.split(r"[;, ]+", g("cuisine", ""))) or is_sweet(g("name"))): return "pastry"
    if g("amenity") == "fast_food":
        if SWEET_CUISINE & set(re.split(r"[;, ]+", g("cuisine", ""))): return "pastry"
        if is_sweet(g("name")): return "pastry"
        return "fastfood" if g("brand") or g("brand:wikidata") or words.is_chain(g("name")) else None  # chains only
    if g("shop") == "variety_store" or chinese(t): return "bazaar"
    if g("shop") == "mall" and g("name"): return "mall"
    # A department store of a chain is a major shop; without one it's mostly a local shop for everything.
    if g("shop") == "department_store" and g("name"): return "mall" if g("brand:wikidata") or g("wikidata") or g("wikipedia") else "bazaar"
    return None


def sub_of(t):
    return t.get("shop") or t.get("amenity") or t.get("tourism") or t.get("highway")


def addr_of(t):
    street = " ".join(x for x in (t.get("addr:street"), t.get("addr:housenumber")) if x)
    return ", ".join(x for x in (street, t.get("addr:city")) if x) or None


# Which way the motorway beside it runs. A stop there can only be entered from its own side.
ROAD_LAYERS = {"fuel", "rest", "toilets", "parking", "fastfood", "water", "picnic"}
SEG = 0.005  # grid of road pieces, degrees


class Roads:
    def __init__(self):
        self.grid = {}

    def add(self, pts):
        for (a, b), (c, d) in zip(pts, pts[1:]):
            k = max(1, int(max(abs(a - c), abs(b - d)) / SEG) + 1)
            cells = {(math.floor((a + (c - a) * i / k) / SEG), math.floor((b + (d - b) * i / k) / SEG)) for i in range(k + 1)}
            for cell in cells:
                self.grid.setdefault(cell, []).append((a, b, c, d))

    def beside(self, lat, lng, within):
        """Bearing of the nearest carriageway within [within] metres with the place on its right, else None."""
        best, out = within, None
        ky, kx = 111320.0, 111320.0 * math.cos(math.radians(lat))
        n = math.ceil(within / (SEG * kx))
        cy, cx = math.floor(lat / SEG), math.floor(lng / SEG)
        for y in range(cy - 1, cy + 2):
            for x in range(cx - n, cx + n + 1):
                for a, b, c, d in self.grid.get((y, x), ()):
                    ax, ay, dx, dy = (b - lng) * kx, (a - lat) * ky, (d - b) * kx, (c - a) * ky
                    ln = dx * dx + dy * dy
                    if not ln: continue
                    u = max(0.0, min(1.0, -(ax * dx + ay * dy) / ln))
                    dist = math.hypot(ax + u * dx, ay + u * dy)
                    if dist < best:
                        # Place at the origin: right of the direction of travel when the cross product is negative.
                        best, out = dist, (round(math.degrees(math.atan2(dx, dy))) % 360 if dx * -ay - dy * -ax < 0 else None)
        return out


# Owner 2026-11-16: "add parking spots as optional item in the map … sometimes the parkings are
# pretty important for me to see"; 2026-11-17: "add all parkings that are usable, even paid private".
# Kept: every public / customers / unknown-access parking (street-side too, any size), and private
# ones that charge a fee (Empark/Saba-style garages). Dropped: private without a fee (company and
# residents' lots), no / permit / residents / delivery, garage boxes / carports / sheds, bus-only.
PARKING_SKIP_ACCESS = {"no", "permit", "residents", "delivery"}
PARKING_SKIP_KIND = {"garage_boxes", "carports", "sheds", "garage"}


def parking_useful(t):
    if t.get("access") in PARKING_SKIP_ACCESS or t.get("parking") in PARKING_SKIP_KIND:
        return False
    if t.get("access") == "private" and t.get("fee") != "yes":
        return False
    if t.get("bus") == "designated" or t.get("parking") == "bus":
        return False
    return True


GAS_ONLY = {"cng", "lng", "biogas", "h2", "hydrogen", "electricity"}


def diesel_maybe(t):
    """Owner: "I only care about diesel" — EV chargers are never here (amenity=charging_station isn't
    a fuel layer). Drop stations tagged fuel:diesel=no, and ones whose listed fuels are only CNG/LNG/
    hydrogen/electricity (Dourogás-style gas stations). NOT ones listing only LPG or AdBlue: in Portugal
    334 normal Repsol/Galp/BP stations carry just fuel:lpg=yes — mappers note the extra, not diesel."""
    if t.get("fuel:diesel") == "yes" or t.get("fuel:HGV_diesel") == "yes":
        return True
    if t.get("fuel:diesel") == "no":
        return False
    listed = {k[5:] for k, v in t.items() if k.startswith("fuel:") and v == "yes"}
    return not listed or not listed <= GAS_ONLY


def num(v):
    """"3.5", "3,5 m", "3.5 t" → 3.5; "default", "none", feet → None."""
    m = re.match(r"\s*(\d+(?:[.,]\d+)?)\s*(m|t)?\s*$", v or "")
    return float(m.group(1).replace(",", ".")) if m else None


def limit_matters(t):
    """Only limits a camper van cares about: under 4 m high or 12 t and lighter."""
    h, w = num(t.get("maxheight", "")), num(t.get("maxweight", ""))
    return (h is not None and h < 4.0) or (w is not None and w <= 12)


def info_of(layer, t):
    bits = []
    if layer == "fuel" and (t.get("fuel:diesel") == "yes" or t.get("fuel:HGV_diesel") == "yes"):
        bits.append("diesel ✓")  # confirmed in OSM; otherwise unknown (but almost always there)
    if layer == "limit":
        h, w = t.get("maxheight", ""), t.get("maxweight", "")
        if num(h) is not None and num(h) < 4.0: bits.append(f"height {h}" + (" m" if re.fullmatch(r"[\d.]+", h) else ""))
        if num(w) is not None and num(w) <= 12: bits.append(f"weight {w}" + (" t" if re.fullmatch(r"[\d.]+", w) else ""))
    if layer == "bazaar" and chinese(t): bits.append("Chinese bazaar")
    if layer == "power" and t.get("plant:source"): bits.append(t["plant:source"])
    if layer == "rest" and t.get("highway") == "services": bits.append("services")
    if layer == "aire" and t.get("tourism") == "caravan_site": bits.append("aire")
    if layer == "parking":
        # Context icons (owner 2026-11-17): the dock also draws the most useful one as a badge.
        kind = t.get("parking")
        if kind == "underground": bits.append("⬇️ underground")
        elif kind in ("multi-storey", "rooftop"): bits.append("🏢 " + kind.replace("-", " "))
        elif kind in ("street_side", "lane", "on_kerb", "half_on_kerb", "layby", "shoulder"): bits.append("🛣️ street side")
        if t.get("motorhome") in ("yes", "designated"): bits.append("🚐 campers OK")
        elif t.get("motorhome") == "no": bits.append("🚫 no campers")
        if num(t.get("maxheight", "")) is not None: bits.append(f"↕️ max {num(t['maxheight']):g} m")
        if t.get("fee") == "no": bits.append("🆓 free")
        elif t.get("fee") == "yes": bits.append("💶 paid")
        if t.get("access") == "customers": bits.append("🛒 customers")
        elif t.get("access") == "private": bits.append("🔒 private, paid")
        if t.get("supervised") == "yes": bits.append("👮 guarded")
        if t.get("covered") == "yes" and kind not in ("underground", "multi-storey"): bits.append("☂️ covered")
        cap = num(t.get("capacity", ""))
        if cap: bits.append(f"🚗 {cap:g}")
    if t.get("opening_hours") == "24/7": bits.append("24/7")
    return " · ".join(bits) or None


def name_of(t):
    return t.get("name") or t.get("name:en") or t.get("brand")


class Collect(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.rows = []
        self.limit_seen = set()
        self.roads = Roads()

    def add(self, osm, t, lat, lng):
        layer = layer_of(t)
        if not layer or lat is None:
            return
        if layer == "limit":
            if not limit_matters(t):
                return
            # A road is many ways with the same sign: keep one per ~300 m and value.
            key = (round(lat * 300), round(lng * 300), t.get("maxheight"), t.get("maxweight"))
            if key in self.limit_seen:
                return
            self.limit_seen.add(key)
        self.rows.append((osm, layer, round(lat, 6), round(lng, 6), name_of(t), t.get("brand") or t.get("operator"), info_of(layer, t),
                          sub_of(t), (t.get("opening_hours") or "")[:300] or None, None, addr_of(t), t.get("website") or t.get("contact:website")))

    def node(self, n):
        if n.tags and n.location.valid():
            self.add(f"n{n.id}", dict(n.tags), n.location.lat, n.location.lon)

    def way(self, w):
        if not w.tags:
            return
        t = dict(w.tags)
        if t.get("highway") == "motorway" or (t.get("highway") == "trunk" and t.get("oneway") == "yes"):
            self.roads.add([(n.lat, n.lon) for n in w.nodes if n.location.valid()])
        if not layer_of(t):
            return
        pts = [(n.lat, n.lon) for n in w.nodes if n.location.valid()]
        if not pts:
            return
        closed = len(pts) > 3 and w.nodes[0].ref == w.nodes[-1].ref
        if closed:
            ring = pts[:-1]
            lat, lng = sum(p[0] for p in ring) / len(ring), sum(p[1] for p in ring) / len(ring)
        else:
            # A line (road with a limit, bridge): a point that is really on it.
            lat, lng = pts[len(pts) // 2]
        self.add(f"w{w.id}", t, lat, lng)

    def area(self, a):
        if a.from_way():  # closed ways were done in way()
            return
        t = dict(a.tags)
        if not layer_of(t):
            return
        pts = [(n.lat, n.lon) for ring in a.outer_rings() for n in ring if n.location.valid()]
        if pts:
            self.add(f"r{a.orig_id()}", t, sum(p[0] for p in pts) / len(pts), sum(p[1] for p in pts) / len(pts))


def zones_of(src):
    """Average speed sections (owner 2026-11-25: "Waze does not always show average speed zones"):
    OSM relations type=enforcement + enforcement=average_speed with `from` / `to` nodes (else the first
    and last `device`), the limit from the relation or its `section` ways. Directional: from → to."""
    rels = []
    for o in osmium.FileProcessor(src).with_filter(osmium.filter.TagFilter(("enforcement", "average_speed"))):
        if not o.is_relation():
            continue
        m = [(x.type, x.ref, x.role) for x in o.members]
        a = next((r for t, r, ro in m if t == "n" and ro == "from"), None)
        b = next((r for t, r, ro in m if t == "n" and ro == "to"), None)
        dev = [r for t, r, ro in m if t == "n" and ro == "device"]
        if (a is None or b is None) and len(dev) >= 2:
            a, b = dev[0], dev[-1]
        if a is None or b is None or a == b:
            continue
        rels.append({"id": o.id, "a": a, "b": b, "ways": {r for t, r, ro in m if t == "w"},
                     "max": num(o.tags.get("maxspeed", "")), "name": o.tags.get("name") or o.tags.get("ref")})
    if not rels:
        return []
    need_n = {r["a"] for r in rels} | {r["b"] for r in rels}
    need_w = set().union(*(r["ways"] for r in rels))
    loc, wmax, wref = {}, {}, {}
    for o in osmium.FileProcessor(src):
        if o.is_node() and o.id in need_n and o.location.valid():
            loc[o.id] = (o.location.lat, o.location.lon)
        elif o.is_way() and o.id in need_w:
            wmax[o.id] = num(o.tags.get("maxspeed", ""))
            wref[o.id] = o.tags.get("ref") or o.tags.get("name")
    out = []
    for r in rels:
        if r["a"] not in loc or r["b"] not in loc:
            continue
        mx = r["max"] or next((wmax[w] for w in r["ways"] if wmax.get(w)), None)
        name = r["name"] or next((wref[w] for w in r["ways"] if wref.get(w)), None)
        (la1, ln1), (la2, ln2) = loc[r["a"]], loc[r["b"]]
        out.append((f"r{r['id']}", round(la1, 6), round(ln1, 6), round(la2, 6), round(ln2, 6),
                    int(mx) if mx else None, name))
    return out


def build(src, out, country, source_date):
    global is_sweet, is_bazaar
    is_sweet, is_bazaar = words.matcher(words.SWEETS, country), words.bazaar(country)
    h = Collect()
    h.apply_file(src, locations=True)
    # Service areas are large; anything else must lie right beside the road.
    h.rows = [r[:9] + (h.roads.beside(r[2], r[3], 300 if r[1] == "rest" else 160) if r[1] in ROAD_LAYERS else None,) + r[10:] for r in h.rows]
    if os.path.exists(out):
        os.remove(out)
    db = sqlite3.connect(out)
    db.executescript("""
        PRAGMA page_size = 4096;
        CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT);
        CREATE TABLE poi(id INTEGER PRIMARY KEY, osm TEXT, layer TEXT NOT NULL, lat REAL NOT NULL,
                         lng REAL NOT NULL, name TEXT, brand TEXT, info TEXT,
                         sub TEXT, hours TEXT, road INTEGER, addr TEXT, web TEXT);
    """)
    # Sorted by layer then latitude: the (layer, lat) range reads neighbouring pages.
    h.rows.sort(key=lambda r: (r[1], r[2]))
    db.executemany("INSERT INTO poi(osm, layer, lat, lng, name, brand, info, sub, hours, road, addr, web) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", h.rows)
    db.execute("CREATE INDEX poi_layer_lat ON poi(layer, lat)")
    # Average speed sections (car only; older Dock builds ignore the table).
    zs = zones_of(src)
    db.execute("CREATE TABLE zone(id INTEGER PRIMARY KEY, osm TEXT, lat1 REAL, lng1 REAL, lat2 REAL, lng2 REAL, maxspeed INTEGER, name TEXT)")
    db.executemany("INSERT INTO zone(osm, lat1, lng1, lat2, lng2, maxspeed, name) VALUES (?,?,?,?,?,?,?)", zs)
    counts = {}
    for r in h.rows:
        counts[r[1]] = counts.get(r[1], 0) + 1
    meta = {"version": VERSION, "country": country, "source": "OpenStreetMap via Geofabrik (ODbL)",
            "sourceDate": source_date, "built": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "count": len(h.rows), "zones": len(zs), "layers": ",".join(f"{k}:{v}" for k, v in sorted(counts.items()))}
    db.executemany("INSERT INTO meta VALUES (?, ?)", [(k, str(v)) for k, v in meta.items()])
    db.commit()
    db.execute("VACUUM")
    db.close()
    return meta


def web_chunks(rows, cc, out_dir):
    """MapPal web app (iPhone, offline): the same rows as gzipped JSON chunks of 1/4° cells, stored per
    cell in IndexedDB and read back by the cells around the phone. Row: [layer index, lat×1e5, lng×1e5,
    name, brand, info, osm id]."""
    import gzip, hashlib, json
    cells = {}
    for osm, layer, lat, lng, name, brand, info in rows:
        if layer in CAR_ONLY:
            continue
        key = f"{math.floor(lat * CELL)}_{math.floor(lng * CELL)}"
        cells.setdefault(key, []).append([LAYERS.index(layer), round(lat * 1e5), round(lng * 1e5), name, brand, info, osm])
    os.makedirs(out_dir, exist_ok=True)
    chunks, cur, size = [], {}, 0

    def flush():
        nonlocal cur, size
        if not cur:
            return
        name = f"poi-{cc}-w{len(chunks) + 1}.json.gz"
        body = json.dumps({"v": 1, "cc": cc, "cells": cur}, ensure_ascii=False, separators=(",", ":")).encode()
        gz = gzip.compress(body, 9, mtime=0)
        with open(os.path.join(out_dir, name), "wb") as f:
            f.write(gz)
        chunks.append({"file": name, "bytes": len(gz), "sha256": hashlib.sha256(gz).hexdigest(),
                       "cells": len(cur), "count": sum(len(v) for v in cur.values()),
                       # Which cells are in it — MapPal's Road ahead fetches only the chunks along a route.
                       "cellList": ",".join(cur)})
        cur, size = {}, 0

    for key in sorted(cells):
        n = len(json.dumps(cells[key], ensure_ascii=False, separators=(",", ":")))
        if size and size + n > WEB_CHUNK_BYTES:
            flush()
        cur[key] = cells[key]
        size += n
    flush()
    return chunks


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("src")
    p.add_argument("out")
    p.add_argument("--country", required=True)
    p.add_argument("--source-date", default="")
    p.add_argument("--web-dir", help="also write the web app's JSON chunks here (+ web.json listing them)")
    a = p.parse_args()
    m = build(a.src, a.out, a.country, a.source_date)
    print(m, file=sys.stderr)
    if a.web_dir:
        import json
        rows = sqlite3.connect(a.out).execute("SELECT osm, layer, lat, lng, name, brand, info FROM poi ORDER BY id").fetchall()
        chunks = web_chunks(rows, a.country, a.web_dir)
        with open(os.path.join(a.web_dir, f"{a.country}.web.json"), "w") as f:
            json.dump({"layers": LAYERS, "cell": CELL, "chunks": chunks}, f)
        print(f"web: {len(chunks)} chunks, {sum(c['bytes'] for c in chunks) // 1000} kB", file=sys.stderr)
