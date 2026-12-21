package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bookmarks (owner, 2026-12-22): readable from the driver's seat, and only what still matters.
 *  - the campsite used last, always first; a second one only if it was sent in the last 24 h;
 *  - other places: within 200 km, or sent in the last 7 days — new ones first, then the nearest;
 *  - everything else behind "More". Sent videos and web pages are never places.
 * Pure rules, tested without a device.
 */
object BookmarkList {
    const val NEAR_M = 200_000.0
    const val RECENT_MS = 7 * 86_400_000L
    const val CAMP_NEW_MS = 86_400_000L
    /** Parked this close to a campsite: it's the one being used, also when nobody navigated to it. */
    const val AT_CAMP_M = 400.0

    class Place(
        val id: String, val title: String, val lat: Double?, val lng: Double?, val camp: Boolean,
        val created: Long, val opened: Long, val url: String,
    )

    private val MAP_LINK = Regex("""^https?://([\w.-]*\.)?(maps\.app\.goo\.gl|goo\.gl/maps|maps\.google\.[a-z.]+|google\.[a-z.]+/maps|maps\.apple\.com|maps\.apple|waze\.com|openstreetmap\.org)""", RegexOption.IGNORE_CASE)

    /** On the map; or a map link whose spot isn't known yet but which has a name (Waze can search it). */
    fun isPlace(p: Place): Boolean =
        !p.title.startsWith("http", true) && ((p.lat != null && p.lng != null) || MAP_LINK.containsMatchIn(p.url))

    /** The same place sent again: only the latest, with the latest time it was driven to. */
    fun merged(all: List<Place>): List<Place> {
        val out = ArrayList<Place>()
        for (p in all.sortedByDescending { it.created }) {
            val i = out.indexOfFirst { o ->
                o.title.equals(p.title, true) && (o.lat == null || p.lat == null || Trip.distanceM(o.lat, o.lng!!, p.lat, p.lng!!) < 1000)
            }
            if (i < 0) { out += p; continue }
            val o = out[i]
            val spot = if (o.lat != null) o else p
            out[i] = Place(o.id, o.title, spot.lat, spot.lng, o.camp || p.camp, o.created, maxOf(o.opened, p.opened), o.url)
        }
        return out
    }

    /** Ids for the short list, in order. [atCamp] = id and time of the campsite the car was last parked in. */
    fun short(all: List<Place>, lat: Double?, lng: Double?, now: Long, atCamp: Pair<String, Long>? = null): List<String> {
        val places = merged(all.filter(::isPlace))
        fun dist(p: Place) = if (lat == null || lng == null || p.lat == null || p.lng == null) null else Trip.distanceM(lat, lng, p.lat, p.lng)
        fun used(p: Place) = maxOf(p.opened, if (atCamp?.first == p.id) atCamp.second else 0L)
        val camps = places.filter { it.camp }
        val last = camps.filter { used(it) > 0 }.maxByOrNull { used(it) } ?: camps.maxByOrNull { it.created }
        val next = camps.filter { it !== last && now - it.created < CAMP_NEW_MS }.maxByOrNull { it.created }
        val others = places.filter { p -> !p.camp && (now - p.created < RECENT_MS || (dist(p) ?: Double.MAX_VALUE) <= NEAR_M) }
        val fresh = others.filter { it.opened == 0L && now - it.created < CAMP_NEW_MS }.sortedByDescending { it.created }
        val rest = (others - fresh.toSet()).sortedBy { dist(it) ?: Double.MAX_VALUE }
        return (listOfNotNull(last, next) + fresh + rest).map { it.id }
    }

    /** The campsite the car stands in now, if any. */
    fun campHere(all: List<Place>, lat: Double, lng: Double): String? =
        merged(all.filter(::isPlace)).filter { it.camp && it.lat != null && Trip.distanceM(lat, lng, it.lat, it.lng!!) < AT_CAMP_M }
            .minByOrNull { Trip.distanceM(lat, lng, it.lat!!, it.lng!!) }?.id

    // ---- "29793 Torrox Costa, Málaga, España" → Torrox Costa, Málaga ----

    private val COUNTRY = setOf("spain", "españa", "espanya", "portugal", "france", "francia", "italia", "italy", "deutschland", "germany", "lietuva", "lithuania", "polska", "poland", "andorra", "gibraltar", "por")
    private val PROVINCE = ("a coruña,la coruña,álava,araba,albacete,alicante,alacant,almería,asturias,ávila,badajoz,barcelona,bizkaia,vizcaya,burgos,cáceres,cádiz,cantabria," +
        "castellón,castelló,ciudad real,córdoba,cuenca,gipuzkoa,guipúzcoa,girona,gerona,granada,guadalajara,huelva,huesca,illes balears,islas baleares,jaén,la rioja,las palmas,león,lleida," +
        "lérida,lugo,madrid,málaga,murcia,navarra,ourense,orense,palencia,pontevedra,salamanca,santa cruz de tenerife,segovia,sevilla,soria,tarragona,teruel,toledo,valencia,valència," +
        "valladolid,zamora,zaragoza,andalucía,galicia,catalunya,cataluña,aragón,extremadura,euskadi,país vasco," +
        "aveiro,beja,braga,bragança,castelo branco,coimbra,évora,faro,guarda,leiria,lisboa,lisbon,portalegre,porto,oporto,santarém,setúbal,viana do castelo,vila real,viseu,algarve,alentejo").split(',').toSet()
    private val POSTCODE = Regex("""^\d{4,5}(-\d{3})?(\s+|$)""")
    private val STREET = Regex("""^(c|c/|calle|av|avda|avenida|r|rua|rúa|pl|plaza|praça|largo|p\.?º|paseo|ctra|carr|carretera|estr|estrada|n|en|a|ap|as|urb|edif|edificio|quinta|tr|travessa|rda|ronda|camino|caminho|poligono|polígono|centro|km)\b\.?(\s|$|-|\d)""", RegexOption.IGNORE_CASE)

    /** City and region out of an address as Google, or OpenStreetMap, writes it; empty when it doesn't say. */
    fun town(address: String?): Pair<String, String> {
        var parts = address.orEmpty().split(',').map { it.trim().removePrefix("Province of ").removePrefix("Provincia de ").trim() }.filter { it.isNotEmpty() }
        val country = parts.lastOrNull()?.takeIf { it.lowercase() in COUNTRY }?.let { if (it.length < 4) null else it }
        if (parts.isNotEmpty() && parts.last().lowercase() in COUNTRY) parts = parts.dropLast(1)
        val at = parts.indexOfFirst { POSTCODE.containsMatchIn(it) && it.replace(POSTCODE, "").isNotBlank() }
        var city: String
        var region: String
        if (at >= 0) {
            city = parts[at].replace(POSTCODE, "").trim()
            region = parts.drop(at + 1).firstOrNull { p -> p.none(Char::isDigit) }.orEmpty()
        } else {
            // No postcode with a name: the last named parts, the province after the town.
            val named = parts.filter { p -> p.none(Char::isDigit) && !STREET.containsMatchIn(p) }
            val prov = named.lastOrNull()?.takeIf { it.lowercase() in PROVINCE && named.size > 1 }
            city = (if (prov != null) named[named.size - 2] else named.lastOrNull()).orEmpty()
            region = prov.orEmpty()
        }
        if (region.equals(city, true)) region = ""
        if (region.isEmpty()) region = country.orEmpty()
        if (city.isEmpty()) { city = region; region = "" }
        return city to region
    }

    // ---- For the page ----

    /** Dock's places JSON → {places (with city, region), short (ids)}. */
    fun json(raw: String, lat: Double?, lng: Double?, now: Long, atCamp: Pair<String, Long>?): String {
        val a = JSONArray(raw)
        val all = (0 until a.length()).map { place(a.getJSONObject(it)) }
        val shown = merged(all.filter(::isPlace)).associateBy { it.id }
        val out = JSONArray()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val p = shown[o.getString("id")] ?: continue
            val (city, region) = town(o.optString("address"))
            out.put(o.put("city", city).put("region", region).put("camp", p.camp).put("opened", p.opened).put("lat", p.lat ?: JSONObject.NULL).put("lng", p.lng ?: JSONObject.NULL))
        }
        return JSONObject().put("places", out).put("short", JSONArray(short(all, lat, lng, now, atCamp))).toString()
    }

    fun place(o: JSONObject) = Place(
        o.getString("id"), o.optString("title"), o.optDouble("lat").takeIf { !it.isNaN() }, o.optDouble("lng").takeIf { !it.isNaN() },
        o.optString("category") == "camp", o.optLong("created"), o.optLong("opened"), o.optString("resolved").ifEmpty { o.optString("url") },
    )
}
