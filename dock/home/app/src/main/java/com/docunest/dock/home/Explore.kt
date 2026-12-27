package com.docunest.dock.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone

/**
 * Explore's data: Dock's offline places (OSM) plus what assistants checked (MapPal /api/dock/explore: kept on disk, so it
 * works without signal). The rules are in [ExploreRule]. Going the other way, MapPal learns where the car is, its way
 * and which places nearby have no opening hours: that's what an assistant is asked to look up (explore_brief).
 */
class Explore(private val context: Context) {
    class Trip2(val lat: Double, val lng: Double, val heading: Double?, val speed: Double, val avg15: Double, val route: List<Pair<Double, Double>>, val dest: Triple<Double, Double, String>?, val eta: Long?)

    private val file = File(context.filesDir, "explore.json")
    @Volatile private var checked: List<ExploreRule.Place> = runCatching { read(JSONObject(file.readText())) }.getOrDefault(emptyList())
    @Volatile var syncedAt = file.lastModified(); private set
    @Volatile private var tried = 0L
    /** Claude on the unit has just saved places: fetch them now (at most every 30 s), not at the next half hour. */
    @Volatile var wanted = false
    private var syncedNear: Pair<Double, Double>? = null
    private var syncedDest = ""

    private fun JSONObject.str(k: String) = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }
    private fun tabOf(layer: String) = ExploreRule.LAYERS.entries.firstOrNull { layer in it.value }?.key ?: "pit"

    private fun read(o: JSONObject): List<ExploreRule.Place> = o.getJSONArray("places").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.map { p ->
        val osm = p.str("osm") ?: p.getString("id")
        val special = HashMap<String, String>().also { m -> p.optJSONArray("exceptions")?.let { x -> for (i in 0 until x.length()) x.getJSONObject(i).let { m[it.getString("date")] = it.getString("hours") } } }
        ExploreRule.Place(osm, p.getString("category"), p.getString("kind"), p.getDouble("lat"), p.getDouble("lng"), p.getString("name"), null, null, p.getString("kind"), p.str("hours"), special, null, p.optString("cc", "es"),
            listOfNotNull(p.str("address"), p.str("city")?.takeIf { c -> p.str("address")?.contains(c) != true }).joinToString(", ").ifEmpty { null }, p.str("website"), p.str("phone"), true, p.optBoolean("gone"),
            if (p.isNull("score")) null else p.optInt("score"), if (p.has("rating")) p.optDouble("rating") else null, if (p.has("rating_count")) p.optInt("rating_count") else null, p.str("rating_source"),
            p.str("summary"), p.str("access_note"), p.str("price_note"), p.str("google_maps_url"), if (p.isNull("hoursAt")) null else p.optLong("hoursAt"), p.str("hours_source"), if (p.has("visit_minutes")) p.optInt("visit_minutes") else null)
    }

    /** Dock's ids are "n12", MapPal's "node/12". */
    private fun osmId(s: String) = when (s.firstOrNull()) { 'n' -> "node/"; 'w' -> "way/"; 'r' -> "relation/"; else -> "" } + s.drop(1)

    /** Dock's places of a tab in [boxes]. Null = Dock doesn't answer. */
    private var packs = true
    private var old = ""
    private fun map(tab: String, boxes: List<ExploreRule.Box>, per: Int): List<ExploreRule.Place>? {
        val out = LinkedHashMap<String, ExploreRule.Place>(); var answered = false
        for (b in boxes) {
            val r = DockLink.call(context, "explore", "${b.s} ${b.n} ${b.w} ${b.e} $per ${ExploreRule.LAYERS.getValue(tab).joinToString(",")}") ?: continue
            packs = r.getBoolean("packs", true); old = r.getString("old").orEmpty(); val a = JSONArray(r.getString("json") ?: continue); answered = true
            for (i in 0 until a.length()) a.getJSONObject(i).let { p ->
                val id = osmId(p.getString("osm")); val layer = p.getString("layer")
                out[id] = ExploreRule.Place(id, tabOf(layer), layer, p.getDouble("lat"), p.getDouble("lng"), p.str("name") ?: p.str("brand") ?: p.getString("label"), p.str("brand"), p.str("info"), p.str("sub"), p.str("hours"),
                    road = if (p.has("road")) p.getInt("road") else null, cc = p.optString("cc", "es"), addr = p.str("addr"), web = p.str("web"), named = p.str("name") != null || p.str("brand") != null)
            }
        }
        return if (answered) out.values.toList() else null
    }

    /** The country the car is in, by the nearest fuel station on Dock's map: the one whose newer data is worth fetching first. */
    private fun country(t: Trip2): String = ExploreRule.boxes(t.lat, t.lng, null, 40.0, 4.0).first().let { b ->
        runCatching { JSONArray(DockLink.call(context, "explore", "${b.s} ${b.n} ${b.w} ${b.e} 1 fuel")?.getString("json")).getJSONObject(0).optString("cc") }.getOrDefault("")
    }

    private fun around(t: Trip2) = ExploreRule.Around(t.lat, t.lng, t.heading, ExploreRule.Way.ahead(t.route, t.lat, t.lng), ExploreRule.pace(t.speed, t.avg15), Calendar.getInstance(), Holidays::clock)

    private fun near(tab: String, kind: String?, t: Trip2, a: ExploreRule.Around): ExploreRule.Result = ExploreRule.pick(tab, kind, a) { reach ->
        val side = ExploreRule.side(tab, a.pace)
        val boxes = ExploreRule.boxes(t.lat, t.lng, a.way, reach, side) + (if (a.way != null && a.pace == ExploreRule.Pace.CITY) ExploreRule.boxes(t.lat, t.lng, null, 1.5, side) else emptyList())
        ExploreRule.merge(map(tab, boxes, if (a.way == null || a.way.lengthM / 1000 < reach / 2) 150 else 40).orEmpty(), checked.filter { it.tab == tab })
    }

    /** What the page shows for a tab. [kind]: one of its chips, "" = all. [area]: "lat lng km" = the part of the map on screen, "" = around the car or its way. */
    fun json(tab: String, kind: String, t: Trip2, area: String = ""): String {
        val a = around(t); val k = kind.ifEmpty { null }
        val o = JSONObject().put("tab", tab).put("kind", kind).put("pace", a.pace.word).put("syncedAt", syncedAt).put("route", a.way != null).put("area", area)
        val ar = area.split(' ').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 3 }
        val hits: List<ExploreRule.Hit>
        if (ar != null) {
            val km = ar[2].coerceIn(1.5, 80.0)
            val l = ExploreRule.merge(map(tab, ExploreRule.boxes(ar[0], ar[1], null, km, 4.0), 150).orEmpty(), checked.filter { it.tab == tab })
            hits = if (tab == "explore") ExploreRule.cool(l, k, ar[0], ar[1], a.clock).filter { it.offM <= km * 1000 } else ExploreRule.area(tab, k, ar[0], ar[1], km, a, l).let { if (tab == "pit" && k == null) ExploreRule.mixed(it) else it }
            o.put("center", JSONArray().put(ar[0]).put(ar[1])).put("centerName", "").put("reachKm", km).put("doubled", 0)
        } else if (tab == "explore") {
            val c = t.dest ?: Triple(t.lat, t.lng, "")
            val l = ExploreRule.merge(map(tab, ExploreRule.boxes(c.first, c.second, null, ExploreRule.COOL_KM, 4.0), 40).orEmpty(), checked.filter { it.tab == tab })
            hits = ExploreRule.cool(l, k, c.first, c.second, a.clock)
            o.put("center", JSONArray().put(c.first).put(c.second)).put("centerName", c.third).put("reachKm", ExploreRule.COOL_KM).put("doubled", 0)
        } else {
            val r = near(tab, k, t, a); hits = if (tab == "pit" && k == null) ExploreRule.mixed(r.hits) else r.hits
            o.put("center", JSONArray().put(t.lat).put(t.lng)).put("centerName", "").put("reachKm", r.reachKm).put("doubled", r.doubled)
        }
        // The part of the way that's looked at, for the map.
        a.way?.let { w -> val line = JSONArray(); val max = o.getDouble("reachKm") * 1000; for (i in 0 until w.size) { if (w.cum[i] > max && i > 1) break; line.put(JSONArray().put(w.lat[i]).put(w.lng[i])) }; o.put("line", line) }
        // Enough of each group, so closed ones don't push the open ones out.
        val shown = hits.groupBy { it.group }.flatMap { (g, l) -> l.take(if (g == 0) 60 else 25) }
        o.put("closed", hits.count { it.group == 3 }).put("packs", packs).put("old", old).put("here", if (old.isEmpty()) "" else country(t)).put("list", JSONArray().also { arr -> shown.forEach { arr.put(hit(it, a.clock(it.p.cc))) } })
        return o.toString()
    }

    private fun hit(h: ExploreRule.Hit, now: Calendar): JSONObject = h.p.let { p ->
        JSONObject().put("id", p.id).put("kind", p.kind).put("lat", p.lat).put("lng", p.lng).put("title", p.title).put("brand", p.brand).put("info", p.info).put("sub", p.sub)
            .put("km", h.km).put("min", h.min).put("side", h.side).put("group", h.group).put("state", h.open.state.name.lowercase()).put("open", h.open.label)
            .put("hours", p.hours).put("addr", p.addr).put("web", p.web).put("phone", p.phone).put("checked", p.checked).put("score", p.score).put("rating", p.rating).put("ratings", p.ratings).put("ratedBy", p.ratedBy)
            .put("summary", p.summary).put("note", p.note).put("price", p.price).put("gmaps", p.gmaps).put("hoursAt", p.hoursAt).put("source", p.source).put("visitMin", p.visitMin)
            .also { o -> if (p.hours != null || p.special.isNotEmpty()) o.put("week", JSONArray().also { w -> Hours.week(Hours.parse(p.hours), p.special, now, p.cc).forEach { d -> w.put(JSONArray().put(d.first).put(d.second)) } }) }
    }

    /**
     * Every second from the page's update, cheap unless due: when the destination changes, 15 km on, or every half hour on
     * the move ([open]: the page is on screen → every 3 min, so a running index shows up).
     */
    fun due(t: Trip2, open: Boolean): Boolean {
        val now = System.currentTimeMillis()
        if (wanted && now - tried > 30_000L) return true
        if (now - tried < 60_000L) return false
        val moved = syncedNear?.let { Trip.distanceM(it.first, it.second, t.lat, t.lng) } ?: Double.MAX_VALUE
        return moved > 15_000 || syncedDest != destKey(t) || now - syncedAt > (if (open) 3 else if (t.speed > 5) 30 else 180) * 60_000L
    }
    private fun destKey(t: Trip2) = t.dest?.let { "%.3f,%.3f".format(java.util.Locale.US, it.first, it.second) }.orEmpty()

    /** Tells MapPal where the car is and takes home what's checked around. Blocking. */
    fun sync(url: String, token: String, device: String, t: Trip2) {
        tried = System.currentTimeMillis()
        val had = wanted; wanted = false; var done = false
        val a = around(t); val missing = JSONArray(); var cc: String? = null
        for (tab in listOf("shopping", "snack", "pit")) near(tab, null, t, a).hits.forEach { h ->
            if (cc == null && !h.p.checked) cc = h.p.cc
            if (h.group == 1 && h.p.named && h.p.id.contains('/') && !h.p.id.startsWith("x/") && missing.length() < (if (tab == "shopping") 50 else if (tab == "snack") 85 else 110))
                missing.put(JSONObject().put("osm", h.p.id).put("name", h.p.title.take(120)).put("kind", h.p.kind).put("category", tab).put("lat", h.p.lat).put("lng", h.p.lng))
        }
        val way = a.way; val line = JSONArray()
        if (way != null) { val step = way.size / 250 + 1; for (i in 0 until way.size) if (i % step == 0 || i == way.size - 1) line.put(JSONArray().put(way.lat[i]).put(way.lng[i])) }
        val body = JSONObject().put("device", device).put("pos", JSONArray().put(t.lat).put(t.lng)).put("heading", t.heading ?: JSONObject.NULL).put("speed", t.speed).put("tz", TimeZone.getDefault().id)
            .put("country", cc ?: JSONObject.NULL).put("dest", t.dest?.let { JSONObject().put("lat", it.first).put("lng", it.second).put("title", it.third.take(200)) } ?: JSONObject.NULL)
            .put("eta", t.eta ?: JSONObject.NULL).put("route", line).put("missing", missing)
        val c = URL("$url/api/dock/explore").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10_000; c.readTimeout = 30_000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-dock-token", token)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode} ${c.errorStream?.bufferedReader()?.readText()?.take(200)}")
            val text = c.inputStream.bufferedReader().readText(); val l = read(JSONObject(text))
            val tmp = File(file.path + ".tmp"); tmp.writeText(text); tmp.renameTo(file)
            done = true; checked = l; syncedAt = System.currentTimeMillis(); syncedNear = t.lat to t.lng; syncedDest = destKey(t)
            HomeLog.add("EXPLORE", "${l.size} checked places, ${missing.length()} nearby without hours")
        } finally { c.disconnect(); if (!done && had) wanted = true }
    }

    companion object {
        private var words: Pair<Long, HashMap<String, JSONObject>> = 0L to HashMap()
        /** Claude's found places with "Open · closes 21:30" in words, as Explore's own list says it. Worked out once a minute per place. */
        @Synchronized fun openWords(state: String, now: Long = System.currentTimeMillis(), clock: (String) -> Calendar = Holidays::clock): String {
            val o = JSONObject(state); val l = o.optJSONArray("found") ?: return state
            if (words.first != now / 60_000) words = now / 60_000 to HashMap()
            for (i in 0 until l.length()) {
                val p = l.getJSONObject(i); val hours = if (p.isNull("hours")) null else p.optString("hours"); val x = p.optJSONArray("exceptions")
                val w = words.second.getOrPut(p.optString("id") + hours + x) {
                    val special = HashMap<String, String>(); if (x != null) for (k in 0 until x.length()) x.getJSONObject(k).let { special[it.optString("date")] = it.optString("hours") }
                    val cc = p.optString("cc", "es"); val n = Hours.at(Hours.parse(hours), special, clock(cc), cc)
                    JSONObject().put("open", n.label).put("state", n.state.name.lowercase())
                }
                p.put("open", w.getString("open")).put("state", w.getString("state")); p.remove("exceptions")
            }
            return o.toString()
        }
    }
}
