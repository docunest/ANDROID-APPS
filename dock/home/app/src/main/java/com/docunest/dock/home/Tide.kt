package com.docunest.dock.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * High and low tide at the sea beach nearest to the destination (without one: to the car), for the clock page under the sun
 * (owner, 2026-12-23). None within 50 km = no chart. Beaches: `assets/beaches.tsv`, from OpenStreetMap (Spain's mainland and
 * Balearics, Portugal's mainland, a strip of France), only those within 3 km of the sea's coastline. Sea level: Open-Meteo's
 * marine model, hourly.
 */
object Tide {
    class Beach(val lat: Double, val lon: Double, val name: String)
    class Turn(val t: Long, val m: Double, val high: Boolean)
    /** Sea level by the hour from [start] on. */
    class Series(val start: Long, val h: DoubleArray)

    const val MAX_KM = 50.0
    /** Open-Meteo's times ran 30 min early against Spain's official tide tables (52 ports, 3 days, 2026-12); with this, 3-4 min off in the middle. */
    const val SHIFT_MS = 30 * 60_000L
    private const val HOUR = 3_600_000L

    // ---------------- Pure ----------------
    fun parse(tsv: String): List<Beach> = tsv.lineSequence().mapNotNull { l ->
        val p = l.split('\t'); if (p.size < 3) null else Beach(p[0].toDoubleOrNull() ?: return@mapNotNull null, p[1].toDoubleOrNull() ?: return@mapNotNull null, p[2])
    }.toList()

    fun nearest(all: List<Beach>, lat: Double, lon: Double): Pair<Beach, Double>? =
        all.map { it to Trip.distanceM(lat, lon, it.lat, it.lon) / 1000 }.minByOrNull { it.second }?.takeIf { it.second <= MAX_KM }

    /** null: the model has no sea there. */
    fun series(json: String): Series? {
        val o = JSONObject(json).getJSONObject("hourly"); val t = o.getJSONArray("time"); val a = o.getJSONArray("sea_level_height_msl")
        var n = 0; while (n < a.length() && !a.isNull(n)) n++
        return if (n < 24) null else Series(t.getLong(0) * 1000 + SHIFT_MS, DoubleArray(n) { a.getDouble(it) })
    }

    /** The level at any moment, on a smooth line through the hours. */
    fun at(s: Series, t: Long): Double? {
        val x = (t - s.start).toDouble() / HOUR; if (x < 0 || x > s.h.size - 1) return null
        val i = x.toInt().coerceAtMost(s.h.size - 2); val f = x - i
        fun p(k: Int) = s.h[k.coerceIn(0, s.h.size - 1)]
        val a = p(i - 1); val b = p(i); val c = p(i + 1); val d = p(i + 2)
        return b + 0.5 * f * (c - a + f * (2 * a - 5 * b + 4 * c - d + f * (3 * (b - c) + d - a)))
    }

    /** High and low waters. Wiggles under 5 cm (the Mediterranean, wind) aren't tides. */
    fun turns(s: Series): List<Turn> {
        val r = ArrayList<Turn>()
        for (i in 1 until s.h.size - 1) {
            val a = s.h[i - 1]; val b = s.h[i]; val c = s.h[i + 1]
            val high = b > a && b >= c; if (!high && !(b < a && b <= c)) continue
            val d = (a - c) / (2 * (a - 2 * b + c))
            r += Turn(s.start + ((i + d) * HOUR).toLong(), b - (a - c) * d / 4, high)
        }
        while (r.size > 1) {
            val i = (0 until r.size - 1).minByOrNull { Math.abs(r[it + 1].m - r[it].m) }!!
            if (Math.abs(r[i + 1].m - r[i].m) >= 0.05) break
            r.removeAt(i + 1); r.removeAt(i)
        }
        return r
    }

    // ---------------- On the unit ----------------
    private class Found(val beach: Beach, val series: Series, val at: Long)
    private var beaches: List<Beach>? = null
    private var from: Pair<Double, Double>? = null
    private var pick: Pair<Beach, Double>? = null
    @Volatile private var found: Found? = null
    @Volatile private var nextTry = 0L
    private var made: Pair<String, JSONObject>? = null

    /** Every second. Cheap: looks for the beach again only after 3 km, asks for the tide every 6 h. */
    fun state(c: Context, lat: Double, lon: Double, toDest: Boolean, dayStart: Long, now: Long, ua: String): JSONObject? {
        if (from?.let { Trip.distanceM(it.first, it.second, lat, lon) > (if (toDest) 100 else 3000) } != false) {
            val all = beaches ?: runCatching { parse(c.assets.open("beaches.tsv").bufferedReader().use { it.readText() }) }.getOrDefault(emptyList()).also { beaches = it }
            val was = pick?.first
            pick = nearest(all, lat, lon); from = lat to lon
            if (pick?.first !== was) nextTry = 0
        }
        val (b, km) = pick ?: return null
        val f = found?.takeIf { it.beach === b }
        if (now >= nextTry && (f == null || now - f.at > 6 * HOUR)) {
            nextTry = now + 60_000L // also when it fails
            Thread {
                try {
                    val s = series(Weather.kept("https://marine-api.open-meteo.com/v1/marine?latitude=${"%.3f".format(Locale.US, b.lat)}&longitude=${"%.3f".format(Locale.US, b.lon)}" +
                        "&hourly=sea_level_height_msl&timeformat=unixtime&timezone=UTC&past_days=1&forecast_days=4&cell_selection=sea", ua, 6 * HOUR))
                    if (s != null) found = Found(b, s, System.currentTimeMillis())
                    else { nextTry = System.currentTimeMillis() + HOUR; HomeLog.add("TIDE", "no sea level at ${b.name}") }
                } catch (e: Exception) { HomeLog.add("TIDE", "failed: ${e.javaClass.simpleName}") }
            }.start()
        }
        if (f == null) return null
        val key = "$dayStart ${f.at} ${b.lat} ${b.lon} $km $toDest"
        made?.takeIf { it.first == key }?.let { return it.second }
        val lvl = JSONArray()
        for (i in 0..96) lvl.put(at(f.series, dayStart + i * 15 * 60_000L)?.let { Math.round(it * 100) / 100.0 } ?: return null)
        val ext = JSONArray()
        turns(f.series).filter { it.t >= dayStart }.forEach { ext.put(JSONArray().put(it.t).put(Math.round(it.m * 100) / 100.0).put(if (it.high) 1 else 0)) }
        return JSONObject().put("beach", b.name).put("km", Math.round(km * 10) / 10.0).put("where", if (toDest) "destination" else "here").put("dayStart", dayStart).put("lvl", lvl).put("ext", ext)
            .also { made = key to it }
    }
}
