package com.docunest.dock.home

import java.util.Calendar
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * Explore (owner, 2026-12-22): which places of Dock's offline map and of what assistants checked matter now. Pit stops,
 * snacks and shops: what lies ahead within about half an hour, open when the car gets there. Pure, tested.
 */
object ExploreRule {
    /** Half an hour ahead, in three steps (owner): city, country road, motorway. */
    enum class Pace(val word: String, val kmh: Double, val reachKm: Double) { CITY("city", 30.0, 12.0), ROAD("country road", 65.0, 32.0), HIGHWAY("motorway", 105.0, 52.0) }
    fun pace(speedKmh: Double, avg15Kmh: Double): Pace = max(speedKmh, avg15Kmh).let { if (it >= 85) Pace.HIGHWAY else if (it >= 45) Pace.ROAD else Pace.CITY }

    /** Kinds per tab: Dock's layers, and the assistants' kinds that mean the same. */
    val LAYERS = mapOf(
        "pit" to listOf("fuel", "toilets", "parking", "rest", "water", "dump"),
        "explore" to listOf("castle", "viewpoint", "beach", "lighthouse", "dam", "quarry", "works", "picnic"),
        "snack" to listOf("pastry", "fastfood"),
        "shopping" to listOf("grocery", "bazaar", "mall"),
    )
    /** What a chip on the page stands for beside its own kind. */
    private val CHIP = mapOf(
        "nature" to setOf("beach", "viewpoint", "picnic", "dam"), "historic" to setOf("castle", "lighthouse", "village", "museum"),
        "industrial" to setOf("works", "quarry", "dam"), "kids" to setOf("event", "picnic", "beach"),
        "pastry" to setOf("ice_cream", "chocolate", "churros"), "grocery" to setOf("small_shop"),
    )
    fun fits(chip: String?, p: Place) = chip == null || p.kind == chip || p.kind in CHIP[chip].orEmpty()
    private val SMALL = setOf("convenience", "small_shop")
    /** Nobody locks these: no hours known means nothing. */
    private val ALWAYS = setOf("toilets", "parking", "rest", "water", "dump", "castle", "viewpoint", "beach", "lighthouse", "dam", "quarry", "works", "picnic", "nature", "village", "historic", "industrial", "kids", "other")

    class Place(
        val id: String, val tab: String, val kind: String, val lat: Double, val lng: Double, val title: String, val brand: String?, val info: String?, val sub: String?,
        val hours: String?, val special: Map<String, String> = emptyMap(), val road: Int? = null, val cc: String = "es", val addr: String? = null, val web: String? = null, val phone: String? = null,
        val checked: Boolean = false, val gone: Boolean = false, val score: Int? = null, val rating: Double? = null, val ratings: Int? = null, val ratedBy: String? = null, val summary: String? = null,
        val note: String? = null, val price: String? = null, val gmaps: String? = null, val hoursAt: Long? = null, val source: String? = null, val visitMin: Int? = null, val named: Boolean = true,
    )

    /** What's left of the route from where the car is: points and metres from the car. */
    class Way(val lat: DoubleArray, val lng: DoubleArray) {
        val cum = DoubleArray(lat.size).also { for (i in 1 until lat.size) it[i] = it[i - 1] + Trip.distanceM(lat[i - 1], lng[i - 1], lat[i], lng[i]) }
        val size get() = lat.size

        class On(val alongM: Double, val offM: Double, val right: Boolean, val bearing: Double)
        fun project(la: Double, ln: Double, upToM: Double): On? {
            var out: On? = null
            for (i in 0 until size - 1) { if (cum[i] > upToM) break; val o = segment(i, la, ln) ?: continue; if (out == null || o.offM < out.offM) out = o }
            return out
        }
        /** The point of piece [i] nearest to a place. */
        fun segment(i: Int, la: Double, ln: Double): On? {
            val kx = 111_320.0 * cos(Math.toRadians(la)); val ky = 111_320.0
            val ax = (lng[i] - ln) * kx; val ay = (lat[i] - la) * ky; val dx = (lng[i + 1] - lng[i]) * kx; val dy = (lat[i + 1] - lat[i]) * ky
            val l2 = dx * dx + dy * dy; if (l2 == 0.0) return null
            val u = (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            return On(cum[i] + u * (cum[i + 1] - cum[i]), hypot(ax + u * dx, ay + u * dy), dx * -ay - dy * -ax < 0, (Math.toDegrees(atan2(dx, dy)) + 360) % 360)
        }
        val lengthM get() = cum.last()
        fun at(m: Double): Pair<Double, Double> {
            var i = cum.indexOfFirst { it >= m }; if (i < 0) i = size - 1; if (i == 0) return lat[0] to lng[0]
            val u = ((m - cum[i - 1]) / (cum[i] - cum[i - 1]).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
            return lat[i - 1] + u * (lat[i] - lat[i - 1]) to lng[i - 1] + u * (lng[i] - lng[i - 1])
        }

        companion object {
            /** From Dock's whole route: from the point nearest the car on. Null when the car isn't on it. */
            fun ahead(line: List<Pair<Double, Double>>, lat: Double, lng: Double): Way? {
                if (line.size < 2) return null
                val whole = Way(DoubleArray(line.size) { line[it].first }, DoubleArray(line.size) { line[it].second })
                val on = whole.project(lat, lng, Double.MAX_VALUE) ?: return null
                if (on.offM > 2_000) return null
                val rest = listOf(lat to lng) + line.filterIndexed { i, _ -> whole.cum[i] > on.alongM }
                return if (rest.size < 2) null else Way(DoubleArray(rest.size) { rest[it].first }, DoubleArray(rest.size) { rest[it].second })
            }
        }
    }

    class Box(val s: Double, val n: Double, val w: Double, val e: Double)
    private fun around(lat: Double, lng: Double, km: Double) = (km / 111.0).let { d -> val g = km / (111.0 * max(0.1, cos(Math.toRadians(lat)))); Box(lat - d, lat + d, lng - g, lng + g) }

    /** Where to look on Dock's map: a chain of boxes along the way, or one around the car. */
    fun boxes(lat: Double, lng: Double, way: Way?, reachKm: Double, sideKm: Double): List<Box> {
        if (way == null) return listOf(around(lat, lng, reachKm))
        val step = sideKm * 1.6; val out = ArrayList<Box>(); var at = 0.0
        for (i in 0 until way.size) if (way.cum[i] / 1000 >= at && way.cum[i] / 1000 <= reachKm) { out += around(way.lat[i], way.lng[i], sideKm); at = way.cum[i] / 1000 + step }
        // Long straight pieces have few points: fill in between.
        for (i in 0 until way.size - 1) {
            val a = way.cum[i] / 1000; val b = way.cum[i + 1] / 1000; if (a > reachKm || b - a <= step) continue
            var k = a + step; while (k < b && k <= reachKm) { val u = (k - a) / (b - a); out += around(way.lat[i] + u * (way.lat[i + 1] - way.lat[i]), way.lng[i] + u * (way.lng[i + 1] - way.lng[i]), sideKm); k += step }
        }
        val left = reachKm - way.lengthM / 1000
        if (left > sideKm) out += around(way.lat.last(), way.lng.last(), left)
        return out
    }

    /** "All" pit stops: a few of each kind, or a town's car parks bury everything else. */
    fun mixed(l: List<Hit>): List<Hit> { val n = HashMap<String, Int>(); return l.filter { h -> val k = h.p.kind + h.group; n[k] = (n[k] ?: 0) + 1; n[k]!! <= (if (h.p.kind == "parking") 3 else 5) } }

    /** The same place on Dock's map and among the checked ones becomes one, with what was checked. */
    fun merge(map: List<Place>, checked: List<Place>): List<Place> {
        val byId = checked.associateBy { it.id }; val used = HashSet<String>(); val out = ArrayList<Place>()
        for (p in map) {
            val c = byId[p.id] ?: checked.firstOrNull { it.tab == p.tab && abs(it.lat - p.lat) < 0.002 && Trip.distanceM(it.lat, it.lng, p.lat, p.lng) < 150 && alike(it, p) }
            if (c == null) { out += p; continue }
            if (!used.add(c.id) || c.gone) continue
            out += Place(p.id, p.tab, p.kind, p.lat, p.lng, c.title, p.brand, p.info, p.sub, c.hours ?: p.hours, c.special, p.road, p.cc, c.addr ?: p.addr, c.web ?: p.web, c.phone ?: p.phone,
                true, false, c.score, c.rating, c.ratings, c.ratedBy, c.summary, c.note, c.price, c.gmaps, c.hoursAt, c.source, c.visitMin, true)
        }
        return out + checked.filter { !it.gone && it.id !in used }
    }
    fun plain(s: String?) = java.text.Normalizer.normalize(s.orEmpty().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private fun alike(a: Place, b: Place): Boolean {
        val x = plain(a.title); val names = listOf(plain(b.title), plain(b.brand)).filter { it.length > 2 }
        return names.any { it == x || " $x ".contains(" $it ") || " $it ".contains(" $x ") }
    }

    /** One line of the list. [km] by road (roughly), [min] to get there, [group]: 0 = go, 1 = hours unknown, 2 = other side of the motorway, 3 = closed. */
    class Hit(val p: Place, val km: Double, val min: Int, val alongM: Double?, val offM: Double, val open: Hours.Now, val side: String, val group: Int)

    class Around(val lat: Double, val lng: Double, val heading: Double?, val way: Way?, val pace: Pace, val now: Calendar, val clock: (String) -> Calendar = { now })

    fun hit(p: Place, a: Around, reachKm: Double, sideKm: Double): Hit? {
        val straight = Trip.distanceM(a.lat, a.lng, p.lat, p.lng)
        val on = a.way?.project(p.lat, p.lng, reachKm * 1000)
        // The trip ends before the half hour does: the rest of it is spent around the destination.
        val left = a.way?.let { reachKm * 1000 - it.lengthM } ?: 0.0
        val near = (straight < 1_500 && a.pace == Pace.CITY) || (on != null && a.way!!.lengthM - on.alongM < 500 && on.offM < left)
        val moving = a.heading != null && a.pace != Pace.CITY
        val km = if (on != null) { if (on.offM > sideKm * 1000 && !near) return null; if (on.offM > sideKm * 1000 && straight < 1_500) straight * 1.3 / 1000 else (on.alongM + on.offM * 1.3) / 1000 } else {
            if (straight > reachKm * 1000) return null
            // Driving without a route: nothing behind the car.
            if (moving && straight > 700 && turn(bearing(a.lat, a.lng, p.lat, p.lng), a.heading!!) > (if (a.pace == Pace.HIGHWAY) 45 else 70)) return null
            straight * 1.3 / 1000
        }
        if (km > reachKm * 1.35) return null
        val min = (km / a.pace.kmh * 60).toInt()
        val going = on?.bearing ?: a.heading
        val side = when {
            p.road != null && going != null && (a.pace == Pace.HIGHWAY || (on != null && on.offM < 400)) -> if (turn(p.road.toDouble(), going) > 100) "other" else "yours"
            a.pace == Pace.HIGHWAY && p.road == null -> "exit"
            on != null && on.offM in 12.0..250.0 && a.pace != Pace.CITY -> if (on.right) "right" else "left"
            else -> ""
        }
        val then = (a.clock(p.cc).clone() as Calendar).apply { add(Calendar.MINUTE, min) }
        val h = Hours.parse(p.hours)
        var o = Hours.at(h, p.special, then, p.cc)
        if (o.state == Hours.State.UNKNOWN && p.kind in ALWAYS && p.hours == null) o = Hours.Now(Hours.State.OPEN, "")
        if (o.state == Hours.State.OPEN && o.untilMin != null && o.untilMin < 15) o = Hours.Now(Hours.State.CLOSED, "Closes ${Hours.hm((then.get(Calendar.HOUR_OF_DAY) * 60 + then.get(Calendar.MINUTE) + o.untilMin))}, too late")
        val group = if (o.state == Hours.State.CLOSED) 3 else if (side == "other") 2 else if (o.state == Hours.State.UNKNOWN) 1 else 0
        return Hit(p, km, min, on?.alongM, on?.offM ?: straight, o, side, group)
    }

    class Result(val hits: List<Hit>, val reachKm: Double, val doubled: Int)

    /** Nearest first within what can be used; looks twice as far (twice at most) while there's nothing to go to. */
    fun pick(tab: String, kind: String?, a: Around, look: (Double) -> List<Place>): Result {
        var reach = a.pace.reachKm; var r = Result(emptyList(), reach, 0)
        for (n in 0..2) {
            r = Result(sort(tab, look(reach).filter { fits(kind, it) }.mapNotNull { hit(it, a, reach, side(tab, a.pace)) }), reach, n)
            // Shops here rarely have their hours on the map: a few of those near by are better than one 40 km away.
            if (r.hits.any { it.group == 0 } || (tab != "pit" && r.hits.count { it.group == 1 } >= 3)) break
            reach *= 2
        }
        return r
    }
    /** The part of the map being looked at (owner 2026-12-22: "if I scroll to Málaga, list Málaga's supermarkets"): nearest to its middle first, distances from the car. */
    fun area(tab: String, kind: String?, lat: Double, lng: Double, km: Double, a: Around, l: List<Place>): List<Hit> {
        val mid = HashMap<String, Double>()
        val hits = l.filter { fits(kind, it) }.mapNotNull { p ->
            val d = Trip.distanceM(lat, lng, p.lat, p.lng); if (d > km * 1000) return@mapNotNull null
            mid[p.id] = d
            val far = Trip.distanceM(a.lat, a.lng, p.lat, p.lng) > 12_000
            hit(p, Around(a.lat, a.lng, null, null, if (far) Pace.ROAD else Pace.CITY, a.now, a.clock), 20_000.0, 4.0)
        }
        return sort(tab, hits).sortedWith(compareBy({ it.group }, { mid.getValue(it.p.id) }))
    }
    /** How far off the way still counts, km: a motorway stop is on it, a bakery may be in the next village. */
    fun side(tab: String, pace: Pace) = if (tab == "pit") (if (pace == Pace.HIGHWAY) 1.2 else 2.0) else 4.0

    private fun sort(tab: String, l: List<Hit>): List<Hit> {
        // Small local shops only when there's nothing bigger to go to.
        val big = tab == "shopping" && l.any { it.group == 0 && it.p.sub !in SMALL && it.p.kind != "small_shop" }
        return l.filter { !big || (it.p.sub !in SMALL && it.p.kind != "small_shop") }.sortedWith(compareBy({ it.group }, { rank(it) }))
    }
    /** Kilometres, a little shorter for what somebody checked and found good. */
    private fun rank(h: Hit) = (if (h.p.tab == "shopping" && h.p.brand == null && !h.p.checked) 1.0 else 0.0) + // a known chain before a corner shop
        (if (h.p.info?.contains("Chinese") == true) -1.5 else 0.0) + // the lantern means a Chinese bazaar first
        (if (h.side == "exit") 8.0 else 0.0) + // leaving the motorway costs time
         h.km * (1 - ((h.p.score ?: 50) - 50).coerceIn(-50, 50) / 150.0) + (if (h.side == "left") 0.5 else 0.0) + (if (h.p.sub == "bakery" && !h.p.checked) 1.0 else 0.0)

    /** The Explore tab: about an hour around the destination (or here); checked places by score, then the map's own. */
    const val COOL_KM = 50.0
    fun cool(l: List<Place>, kind: String?, lat: Double, lng: Double, clock: (String) -> Calendar): List<Hit> = l.filter { fits(kind, it) }.mapNotNull { p ->
        val d = Trip.distanceM(lat, lng, p.lat, p.lng); if (d > COOL_KM * 1000) return@mapNotNull null
        var o = Hours.at(Hours.parse(p.hours), p.special, clock(p.cc), p.cc)
        if (o.state == Hours.State.UNKNOWN && p.hours == null && p.kind in ALWAYS) o = Hours.Now(Hours.State.OPEN, "")
        Hit(p, d * 1.3 / 1000, (d * 1.3 / 1000 / 55 * 60).toInt(), null, d, o, "", if (p.checked) 0 else 1)
    }.sortedWith(compareBy({ it.group }, { if (it.p.checked) -(it.p.score ?: 50) + it.km / 10 else it.km }))

    fun bearing(la1: Double, lo1: Double, la2: Double, lo2: Double) = (Math.toDegrees(atan2((lo2 - lo1) * cos(Math.toRadians((la1 + la2) / 2)), la2 - la1)) + 360) % 360
    fun turn(a: Double, b: Double) = abs((a - b + 540) % 360 - 180)
}
