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

    private fun get(url: String, ua: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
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
     * The weather page's data around [lat],[lon]: a [cols]×[rows] grid spanning [spanLat]×[spanLon]
     * degrees, hourly rain (mm), cloud cover (%) and temperature for 7 days, plus daily summaries
     * for the centre. One request per part (Open-Meteo takes many points at once). Cached 30 min.
     */
    @Volatile private var gridCache: Pair<String, String>? = null

    fun grid(lat: Double, lon: Double, spanLat: Double, spanLon: Double, ua: String, cols: Int = 9, rows: Int = 6): String {
        val key = "${r2(lat)},${r2(lon)},${r2(spanLat)},${r2(spanLon)},${System.currentTimeMillis() / (30 * 60_000L)}"
        gridCache?.takeIf { it.first == key }?.let { return it.second }
        val lats = ArrayList<Double>(); val lons = ArrayList<Double>()
        for (r in 0 until rows) for (c in 0 until cols) {
            lats += lat + spanLat / 2 - spanLat * (r + 0.5) / rows
            lons += lon - spanLon / 2 + spanLon * (c + 0.5) / cols
        }
        val g = JSONArray(get("https://api.open-meteo.com/v1/forecast?latitude=${lats.joinToString(",") { r2(it) }}&longitude=${lons.joinToString(",") { r2(it) }}" +
            "&hourly=precipitation,cloud_cover,temperature_2m&forecast_days=7&timeformat=unixtime", ua))
        val cells = JSONArray()
        var times: JSONArray? = null
        for (i in 0 until g.length()) {
            val h = g.getJSONObject(i).getJSONObject("hourly")
            if (times == null) times = h.getJSONArray("time")
            cells.put(JSONObject().put("lat", lats[i]).put("lon", lons[i]).put("rain", h.getJSONArray("precipitation"))
                .put("cloud", h.getJSONArray("cloud_cover")).put("temp", h.getJSONArray("temperature_2m")))
        }
        val d = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=${r2(lat)}&longitude=${r2(lon)}" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,sunshine_duration&forecast_days=7&timeformat=unixtime&timezone=auto", ua)).getJSONObject("daily")
        val out = JSONObject().put("lat", lat).put("lon", lon).put("spanLat", spanLat).put("spanLon", spanLon).put("cols", cols).put("rows", rows)
            .put("times", times ?: JSONArray()).put("cells", cells).put("daily", d)
        return out.toString().also { gridCache = key to it }
    }
}
