package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Weather from Open-Meteo (free, no key). Two uses:
 *  - the status bar pill: at the destination from arrival to arrival + 3 h (SPEC §2), else here for
 *    the next 3 h — an hourly forecast per point, kept an hour;
 *  - the weather page's map: a grid of points around a place, hour by hour, up to 14 days. (Its chart: WeatherText.)
 * Only rounded positions (~1 km) leave the car.
 */
object Weather {
    class Point(val lat: Double, val lon: Double, val at: Long, val times: LongArray, val temp: DoubleArray, val rain: IntArray, val code: IntArray)

    /** The last forecasts by place (the destination and here), and when each may be asked for again. */
    private class Slot(val lat: Double, val lon: Double) { @Volatile var point: Point? = null; @Volatile var next = 0L; @Volatile var used = 0L }
    private val slots = ArrayList<Slot>()

    /** The pill for [lat],[lon] between [fromMs] and [toMs]; fetches in the background when stale. */
    fun pill(lat: Double, lon: Double, fromMs: Long, toMs: Long, ua: String): WeatherRule.Pill? {
        val now = System.currentTimeMillis()
        val slot = synchronized(slots) {
            slots.firstOrNull { Trip.distanceM(it.lat, it.lon, lat, lon) < 3000 } ?: Slot(lat, lon).also { it.used = now; slots += it; if (slots.size > 6) slots.remove(slots.minByOrNull { s -> s.used }) }
        }
        slot.used = now
        if (now >= slot.next) {
            slot.next = now + 60_000L // also when it fails: this runs every second, and each try counts against the limit
            Thread {
                try { slot.point = fetchPoint(slot.lat, slot.lon, ua); slot.next = System.currentTimeMillis() + HOUR_MS } catch (e: Exception) { HomeLog.add("WX", "forecast failed: ${e.javaClass.simpleName}") }
            }.start()
        }
        // While this place's loads: the nearest one there is, up to 30 km away.
        val q = slot.point ?: synchronized(slots) { slots.mapNotNull { it.point }.filter { now - it.at < 3 * 3_600_000L }.minByOrNull { Trip.distanceM(it.lat, it.lon, lat, lon) } }
            ?.takeIf { Trip.distanceM(it.lat, it.lon, lat, lon) < 30_000 } ?: return null
        val fmt = java.text.SimpleDateFormat("HH:mm", Locale.US)
        val hours = q.times.indices.filter { q.times[it] * 1000 + 3_600_000 > fromMs && q.times[it] * 1000 <= toMs }
            .map { WeatherRule.Hour(fmt.format(java.util.Date(q.times[it] * 1000)), q.temp[it], q.rain[it], q.code[it]) }
        return WeatherRule.pill(hours)
    }

    /**
     * Open-Meteo's free limit: 600 points a minute, 5000 an hour, 10000 a day, counted per address — which the
     * iPhone's or Starlink's network shares with others. Not "no signal": try again in [waitS].
     */
    class Busy(val waitS: Int) : java.io.IOException("too many requests, again in $waitS s")

    /** Until then Open-Meteo isn't asked at all, by anything here: refused requests would only keep the limit going. */
    @Volatile private var quietTo = 0L

    internal fun get(url: String, ua: String): String {
        val limited = "open-meteo" in url
        val left = quietTo - System.currentTimeMillis()
        if (limited && left > 0) throw Busy((left / 1000).toInt() + 1)
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        if (c.responseCode == 429) {
            val why = runCatching { c.errorStream.bufferedReader().readText() }.getOrDefault("")
            c.disconnect()
            val wait = if ("inute" in why) 60 else if ("our" in why) 15 * 60 else 60 * 60
            if (limited) quietTo = System.currentTimeMillis() + wait * 1000L
            throw Busy(wait)
        }
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    /** Where answers are kept: they also outlive a restart of the app, so the same forecast isn't paid for twice. */
    @Volatile var dir: java.io.File? = null

    /** [get], or the same answer from up to [maxAgeMs] ago. */
    internal fun kept(url: String, ua: String, maxAgeMs: Long): String {
        val d = dir ?: return get(url, ua)
        val name = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val f = java.io.File(d, name); val now = System.currentTimeMillis()
        if (f.exists() && now - f.lastModified() in 0..maxAgeMs) runCatching { return f.readText() }
        val text = get(url, ua)
        runCatching {
            d.mkdirs()
            d.listFiles()?.forEach { if (now - it.lastModified() > 6 * HOUR_MS) it.delete() }
            // Whole or not at all, also when the power goes.
            java.io.File(d, "$name.tmp").let { it.writeText(text); it.renameTo(f) }
        }
        return text
    }
    internal const val HOUR_MS = 3_600_000L

    private fun r2(v: Double) = "%.2f".format(Locale.US, v)

    private fun fetchPoint(lat: Double, lon: Double, ua: String): Point = try { openMeteoPoint(lat, lon, ua) } catch (e: Busy) {
        val s = WeatherText.metNorway(JSONObject(kept("https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=${r2(lat)}&lon=${r2(lon)}", ua, HOUR_MS)))
        Point(lat, lon, System.currentTimeMillis(), LongArray(s.n) { s.time(it) / 1000 }, s.temp, IntArray(s.n) { maxOf(0, s.pct[it]) }, s.code)
    }

    private fun openMeteoPoint(lat: Double, lon: Double, ua: String): Point {
        val h = JSONObject(kept("https://api.open-meteo.com/v1/forecast?latitude=${r2(lat)}&longitude=${r2(lon)}" +
            "&hourly=temperature_2m,precipitation_probability,weather_code&forecast_hours=72&timeformat=unixtime", ua, HOUR_MS)).getJSONObject("hourly")
        val t = h.getJSONArray("time"); val n = t.length()
        val temp = h.getJSONArray("temperature_2m"); val rain = h.optJSONArray("precipitation_probability"); val code = h.optJSONArray("weather_code")
        return Point(lat, lon, System.currentTimeMillis(), LongArray(n) { t.getLong(it) }, DoubleArray(n) { temp.optDouble(it, 0.0) },
            IntArray(n) { rain?.optInt(it, 0) ?: 0 }, IntArray(n) { code?.optInt(it, 0) ?: 0 })
    }

    /**
     * The weather page's map data: a [cols]×[rows] grid over [spanLat]×[spanLon] degrees around [lat],[lon],
     * [days] days from today's local midnight, hour by hour: rain (mm), cloud cover (%), wind (km/h, direction),
     * temperature, and each point's height (m). One request; its cost counts points, not days. Cached an hour.
     */
    private val gridCache = object : LinkedHashMap<String, Pair<Long, String>>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Long, String>>?) = size > 6
    }

    fun grid(lat: Double, lon: Double, spanLat: Double, spanLon: Double, ua: String, cols: Int, rows: Int, days: Int): String {
        val now = System.currentTimeMillis()
        val key = "${r2(lat)},${r2(lon)},${r2(spanLat)},${r2(spanLon)},$cols,$rows,$days,${java.text.SimpleDateFormat("dd", Locale.US).format(java.util.Date(now))}"
        synchronized(gridCache) { gridCache[key] }?.takeIf { now - it.first in 0..3_600_000L }?.let { return it.second }
        fun date(d: Int) = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_MONTH, d) }.time)
        // The car's own time zone for every point: across the Spain–Portugal border "auto" shifts half the map by an hour.
        val zone = java.net.URLEncoder.encode(java.util.TimeZone.getDefault().id, "UTF-8")
        val lats = ArrayList<Double>(); val lons = ArrayList<Double>()
        for (r in 0 until rows) for (c in 0 until cols) {
            lats += lat + spanLat / 2 - spanLat * (r + 0.5) / rows
            lons += lon - spanLon / 2 + spanLon * (c + 0.5) / cols
        }
        val r3 = { v: Double -> "%.3f".format(Locale.US, v) }
        val g = JSONArray(kept("https://api.open-meteo.com/v1/forecast?latitude=${lats.joinToString(",") { r3(it) }}&longitude=${lons.joinToString(",") { r3(it) }}" +
            "&hourly=precipitation,cloud_cover,wind_speed_10m,wind_direction_10m,temperature_2m&start_date=${date(0)}&end_date=${date(days - 1)}&timeformat=unixtime&timezone=$zone", ua, HOUR_MS))
        val cells = JSONArray()
        for (i in 0 until g.length()) {
            val o = g.getJSONObject(i); val h = o.getJSONObject("hourly")
            cells.put(JSONObject().put("rain", h.getJSONArray("precipitation")).put("cloud", h.getJSONArray("cloud_cover"))
                .put("wind", h.getJSONArray("wind_speed_10m")).put("dir", h.getJSONArray("wind_direction_10m")).put("temp", h.getJSONArray("temperature_2m"))
                .put("elev", o.optDouble("elevation", 0.0).let { if (it.isNaN()) 0 else it.toInt() }))
        }
        val out = JSONObject().put("lat", lat).put("lon", lon).put("spanLat", spanLat).put("spanLon", spanLon).put("cols", cols).put("rows", rows)
            .put("hours", g.getJSONObject(0).getJSONObject("hourly").getJSONArray("time").length()).put("cells", cells).toString()
        synchronized(gridCache) { gridCache[key] = now to out }
        return out
    }
}
