package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Weather from Open-Meteo (free, no key). Two uses:
 *  - the status bar pill: at the destination from arrival to arrival + 3 h (SPEC §2), else here for
 *    the next 3 h — an hourly forecast per point, cached 20 min;
 *  - the weather page: a grid of points around a place for 7 days, hour by hour (rain and sun
 *    map), plus 7 daily summaries for the place itself.
 * Only rounded positions (~1 km) leave the car.
 */
object Weather {
    class Point(val lat: Double, val lon: Double, val at: Long, val times: LongArray, val temp: DoubleArray, val rain: IntArray, val code: IntArray)

    @Volatile private var point: Point? = null
    @Volatile private var busy = false

    /** The pill for [lat],[lon] between [fromMs] and [toMs]; fetches in the background when stale. */
    fun pill(lat: Double, lon: Double, fromMs: Long, toMs: Long, ua: String): WeatherRule.Pill? {
        val p = point
        val fresh = p != null && Trip.distanceM(p.lat, p.lon, lat, lon) < 3000 && System.currentTimeMillis() - p.at < 20 * 60_000L
        if (!fresh && !busy) {
            busy = true
            Thread {
                try { point = fetchPoint(lat, lon, ua) } catch (e: Exception) { HomeLog.add("WX", "forecast failed: ${e.javaClass.simpleName}") } finally { busy = false }
            }.start()
        }
        val q = point ?: return null
        if (Trip.distanceM(q.lat, q.lon, lat, lon) > 30_000) return null // forecast for another place
        val fmt = java.text.SimpleDateFormat("HH:mm", Locale.US)
        val hours = q.times.indices.filter { q.times[it] * 1000 + 3_600_000 > fromMs && q.times[it] * 1000 <= toMs }
            .map { WeatherRule.Hour(fmt.format(java.util.Date(q.times[it] * 1000)), q.temp[it], q.rain[it], q.code[it]) }
        return WeatherRule.pill(hours)
    }

    /** Open-Meteo's free limit (600 points a minute): not "no signal", just wait a little. */
    class Busy : java.io.IOException("too many requests")

    internal fun get(url: String, ua: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        if (c.responseCode == 429) { c.disconnect(); throw Busy() }
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun r2(v: Double) = "%.2f".format(Locale.US, v)

    private fun fetchPoint(lat: Double, lon: Double, ua: String): Point {
        val h = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=${r2(lat)}&longitude=${r2(lon)}" +
            "&hourly=temperature_2m,precipitation_probability,weather_code&forecast_hours=48&timeformat=unixtime", ua)).getJSONObject("hourly")
        val t = h.getJSONArray("time"); val n = t.length()
        val temp = h.getJSONArray("temperature_2m"); val rain = h.optJSONArray("precipitation_probability"); val code = h.optJSONArray("weather_code")
        return Point(lat, lon, System.currentTimeMillis(), LongArray(n) { t.getLong(it) }, DoubleArray(n) { temp.optDouble(it, 0.0) },
            IntArray(n) { rain?.optInt(it, 0) ?: 0 }, IntArray(n) { code?.optInt(it, 0) ?: 0 })
    }

    /**
     * The weather page's map data: a [cols]×[rows] grid over the visible map ([spanLat]×[spanLon]
     * degrees around [lat],[lon]) for two days from the car's local midnight ([day] = 0 today … 13), so 24 h
     * can play from any hour: hourly rain (mm), cloud cover (%), wind (km/h, direction), temperature, and
     * each point's height (m) — one request for all points. Plus 7 daily summaries for the centre (cached
     * separately). Cached 30 min.
     */
    private val gridCache = object : LinkedHashMap<String, String>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 6
    }
    @Volatile private var dailyCache: Pair<String, JSONObject>? = null

    fun grid(lat: Double, lon: Double, spanLat: Double, spanLon: Double, ua: String, cols: Int = 16, rows: Int = 10, day: Int = 0): String {
        val slot = System.currentTimeMillis() / (30 * 60_000L)
        val key = "${r2(lat)},${r2(lon)},${r2(spanLat)},${r2(spanLon)},$cols,$rows,$day,$slot"
        synchronized(gridCache) { gridCache[key] }?.let { return it }
        fun date(d: Int) = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_MONTH, d) }.time)
        // The car's own time zone for every point: across the Spain–Portugal border "auto" shifts half the map by an hour.
        val zone = java.net.URLEncoder.encode(java.util.TimeZone.getDefault().id, "UTF-8")
        val lats = ArrayList<Double>(); val lons = ArrayList<Double>()
        for (r in 0 until rows) for (c in 0 until cols) {
            lats += lat + spanLat / 2 - spanLat * (r + 0.5) / rows
            lons += lon - spanLon / 2 + spanLon * (c + 0.5) / cols
        }
        val r3 = { v: Double -> "%.3f".format(Locale.US, v) }
        val g = JSONArray(get("https://api.open-meteo.com/v1/forecast?latitude=${lats.joinToString(",") { r3(it) }}&longitude=${lons.joinToString(",") { r3(it) }}" +
            "&hourly=precipitation,cloud_cover,wind_speed_10m,wind_direction_10m,temperature_2m&start_date=${date(day)}&end_date=${date(day + 1)}&timeformat=unixtime&timezone=$zone", ua))
        val cells = JSONArray()
        var times: JSONArray? = null
        for (i in 0 until g.length()) {
            val o = g.getJSONObject(i)
            val h = o.getJSONObject("hourly")
            if (times == null) times = h.getJSONArray("time")
            cells.put(JSONObject().put("rain", h.getJSONArray("precipitation")).put("cloud", h.getJSONArray("cloud_cover"))
                .put("wind", h.getJSONArray("wind_speed_10m")).put("dir", h.getJSONArray("wind_direction_10m")).put("temp", h.getJSONArray("temperature_2m"))
                .put("elev", o.optDouble("elevation", 0.0).let { if (it.isNaN()) 0 else it.toInt() }))
        }
        val dkey = "${r2(lat)},${r2(lon)},$slot"
        val daily = dailyCache?.takeIf { it.first == dkey }?.second ?: JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=${r2(lat)}&longitude=${r2(lon)}" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,wind_speed_10m_max&forecast_days=7&timeformat=unixtime&timezone=$zone", ua))
            .getJSONObject("daily").also { dailyCache = dkey to it }
        val out = JSONObject().put("lat", lat).put("lon", lon).put("spanLat", spanLat).put("spanLon", spanLon).put("cols", cols).put("rows", rows).put("day", day)
            .put("times", times ?: JSONArray()).put("cells", cells).put("daily", daily)
        return out.toString().also { synchronized(gridCache) { gridCache[key] = it } }
    }
}
