package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * "10 km further it's 500 m higher and other weather" (owner, 2026-12-22: 30 m → 560 m in 10 km). Looks at the
 * route ahead (150 km); without a route it says nothing (mountains beside the way read like the car's own
 * height, owner 2026-12-22): height and forecast at each point, for when
 * the car would be there. [HeightRule] decides whether that's worth a warning. Open-Meteo gives both, and
 * corrects temperatures for the height. Asked again after an hour or 8 km.
 */
object HeightWatch {
    /** A place ahead: [km] from here (by road on a route), and its weather around arrival. */
    class Spot(val lat: Double, val lng: Double, val km: Double, val elev: Double, val temp: Double, val rain: Double, val snow: Double, val gust: Double, val code: Int)

    class Alert(val level: Int, val spot: Spot, val here: Spot, val worse: List<String>, val onRoute: Boolean) {
        val diff get() = (spot.elev - here.elev).roundToInt()
        fun json(): JSONObject = JSONObject().put("level", level).put("lat", spot.lat).put("lng", spot.lng).put("elev", spot.elev.roundToInt())
            .put("temp", spot.temp.roundToInt()).put("km", spot.km.roundToInt()).put("diff", diff).put("hereElev", here.elev.roundToInt()).put("hereTemp", here.temp.roundToInt())
            .put("short", "in ${spot.km.roundToInt()} km: ${spot.elev.roundToInt()} m  ${spot.temp.roundToInt()}°").put("note", HeightRule.note(this))
    }

    @Volatile var alert: Alert? = null
        private set
    @Volatile private var busy = false
    private var at = 0L
    private var lat0 = 0.0
    private var lng0 = 0.0
    private var routeKey = ""

    /** Every second from the page's update; cheap unless something is due. [route]: the trip's line, [alongM] driven on it. */
    fun tick(lat: Double, lng: Double, route: JSONArray?, alongM: Double?, ua: String) {
        val now = System.currentTimeMillis()
        val key = route?.let { "${it.length()}:${it.optJSONArray(it.length() - 1)}" }.orEmpty()
        if (busy || (now - at < 60 * 60_000L && key == routeKey && Trip.distanceM(lat, lng, lat0, lng0) < 8_000)) return
        if (now - at < 60_000L && key == routeKey) return // no signal: not every second
        if (key != routeKey) alert = null // that was another destination's
        if (key.isEmpty()) { routeKey = key; return }
        busy = true; at = now; lat0 = lat; lng0 = lng; routeKey = key
        val line = route?.let { r -> (0 until r.length()).map { r.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } } }
        Thread {
            try {
                val ahead = line?.let { HeightRule.ahead(it, lat, lng, alongM) }.orEmpty()
                if (ahead.isEmpty()) { alert = null; return@Thread }
                val spots = fetch(listOf(Triple(lat, lng, 0.0)) + ahead, true, now, ua)
                if (key == routeKey) alert = HeightRule.judge(spots.first(), spots.drop(1), true)
                HomeLog.add("WX", "heights: here ${spots[0].elev.roundToInt()} m, route ${spots.drop(1).minOf { it.elev }.roundToInt()}–${spots.drop(1).maxOf { it.elev }.roundToInt()} m → ${alert?.let { "level ${it.level}: ${HeightRule.note(it)}" } ?: "nothing special"}")
            } catch (e: Exception) { HomeLog.add("WX", "heights: ${e.javaClass.simpleName} ${e.message}") } finally { busy = false }
        }.start()
    }

    private fun fetch(pts: List<Triple<Double, Double, Double>>, driving: Boolean, now: Long, ua: String): List<Spot> {
        val f = { v: Double -> "%.3f".format(Locale.US, v) }
        val a = JSONArray(Weather.get("https://api.open-meteo.com/v1/forecast?latitude=${pts.joinToString(",") { f(it.first) }}&longitude=${pts.joinToString(",") { f(it.second) }}" +
            "&hourly=temperature_2m,precipitation,snowfall,wind_gusts_10m,weather_code&forecast_hours=6&timeformat=unixtime", ua))
        return pts.mapIndexed { i, p ->
            val o = a.getJSONObject(i); val h = o.getJSONObject("hourly"); val t = h.getJSONArray("time")
            // When the car would be there, at 70 km/h.
            val arrive = now / 1000 + if (driving) (p.third / 70 * 3600).toLong() else 0L
            val k = (0 until t.length()).lastOrNull { t.getLong(it) <= arrive } ?: 0
            Spot(p.first, p.second, p.third, o.getDouble("elevation"), h.getJSONArray("temperature_2m").getDouble(k), h.getJSONArray("precipitation").optDouble(k, 0.0),
                h.getJSONArray("snowfall").optDouble(k, 0.0), h.getJSONArray("wind_gusts_10m").optDouble(k, 0.0), h.getJSONArray("weather_code").optInt(k, 0))
        }
    }
}

/** Pure, tested without a device. */
object HeightRule {
    const val DIFF_M = 300.0

    /** Points along the route from the car on: every 4 km for 40 km, then every 15 km up to 150 km; km by road. */
    fun ahead(line: List<Pair<Double, Double>>, lat: Double, lng: Double, alongM: Double?): List<Triple<Double, Double, Double>> {
        if (line.size < 2) return emptyList()
        val cum = DoubleArray(line.size)
        for (i in 1 until line.size) cum[i] = cum[i - 1] + Trip.distanceM(line[i - 1].first, line[i - 1].second, line[i].first, line[i].second)
        val from = alongM ?: cum[line.indices.minByOrNull { Trip.distanceM(lat, lng, line[it].first, line[it].second) }!!]
        val steps = (1..10).map { it * 4.0 } + (1..7).map { 45.0 + (it - 1) * 17.5 }
        val out = ArrayList<Triple<Double, Double, Double>>()
        for (km in steps) {
            val d = from + km * 1000
            if (d > cum.last()) { if (cum.last() - from > 1500) out += Triple(line.last().first, line.last().second, (cum.last() - from) / 1000); break }
            val i = cum.indexOfFirst { it >= d }.coerceAtLeast(1)
            val f = if (cum[i] > cum[i - 1]) (d - cum[i - 1]) / (cum[i] - cum[i - 1]) else 0.0
            out += Triple(line[i - 1].first + (line[i].first - line[i - 1].first) * f, line[i - 1].second + (line[i].second - line[i - 1].second) * f, km)
        }
        return out
    }

    /** Eight directions, 7 and 15 km away. */
    fun around(lat: Double, lng: Double): List<Triple<Double, Double, Double>> = listOf(7.0, 15.0).flatMap { km ->
        (0 until 8).map { k ->
            val a = Math.toRadians(k * 45.0)
            Triple(lat + km / 111.2 * cos(a), lng + km / (111.2 * cos(Math.toRadians(lat))) * kotlin.math.sin(a), km)
        }
    }

    /** What gets worse there, in words. */
    fun worse(here: HeightWatch.Spot, s: HeightWatch.Spot): List<String> = listOfNotNull(
        when {
            s.snow >= 0.1 || s.code in 71..77 || s.code in 85..86 -> "snow".takeIf { here.snow < 0.1 }
            s.temp <= 2 && here.temp > 2 -> "near freezing"
            else -> null
        },
        "thunderstorm".takeIf { s.code >= 95 && here.code < 95 },
        "fog".takeIf { s.code in 45..48 && here.code !in 45..48 },
        "rain".takeIf { s.rain >= 0.3 && here.rain < 0.1 && s.snow < 0.1 && s.code < 95 },
        "gusts ${s.gust.roundToInt()} km/h".takeIf { s.gust >= 50 && s.gust >= here.gust + 15 },
        "${(here.temp - s.temp).roundToInt()}° colder".takeIf { here.temp - s.temp >= 4 },
    )

    /**
     * Level 2 (warning): 300 m or more of height difference AND worse weather there. Level 1 (just so you know):
     * the route goes 300 m up or down, same weather. Standing among hills without a route only level 2 counts,
     * else the coast would warn all day long; there "colder" alone isn't enough either.
     */
    fun judge(here: HeightWatch.Spot, spots: List<HeightWatch.Spot>, onRoute: Boolean): HeightWatch.Alert? {
        val high = spots.filter { abs(it.elev - here.elev) >= DIFF_M }
        val bad = high.map { it to worse(here, it) }.filter { (_, w) -> w.isNotEmpty() && (onRoute || w.any { "colder" !in it }) }
        // The most things wrong, then the biggest climb, then the nearest.
        bad.maxWithOrNull(compareBy({ it.second.size }, { abs(it.first.elev - here.elev) }, { -it.first.km }))?.let { (s, w) -> return HeightWatch.Alert(2, s, here, w, onRoute) }
        if (!onRoute) return null
        return high.maxByOrNull { abs(it.elev - here.elev) }?.let { HeightWatch.Alert(1, it, here, emptyList(), true) }
    }

    /** "In 10 km: 560 m, 530 m higher · 9° instead of 15° · rain" */
    fun note(a: HeightWatch.Alert): String {
        val s = a.spot
        val temps = if (abs(s.temp - a.here.temp) >= 2) "${s.temp.roundToInt()}° instead of ${a.here.temp.roundToInt()}°" else null
        return listOfNotNull(
            (if (a.onRoute) "In ${s.km.roundToInt()} km: " else "${s.km.roundToInt()} km ${direction(a.here, s)}: ") + "${s.elev.roundToInt()} m, ${abs(a.diff)} m ${if (a.diff > 0) "higher" else "lower"}",
            temps,
            a.worse.filter { "colder" !in it }.joinToString(", ").ifEmpty { null },
        ).joinToString(" · ")
    }

    private fun direction(a: HeightWatch.Spot, b: HeightWatch.Spot): String {
        val deg = Math.toDegrees(kotlin.math.atan2((b.lng - a.lng) * cos(Math.toRadians(a.lat)), b.lat - a.lat))
        return listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[Math.floorMod((deg / 45).roundToInt(), 8)]
    }
}
