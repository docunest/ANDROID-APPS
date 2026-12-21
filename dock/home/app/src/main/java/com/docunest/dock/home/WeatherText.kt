package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * The weather page's text card (owner, 2026-12-22) for one place: the next 12 hours, 3 days in six-hour
 * parts, 7 and 14 days. One Open-Meteo request holds all of it. [build] is pure, tested without a device.
 */
object WeatherText {
    private val cache = object : LinkedHashMap<String, String>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 8
    }

    fun load(lat: Double, lon: Double, ua: String): String {
        val now = System.currentTimeMillis()
        val key = "%.2f,%.2f,%d".format(Locale.US, lat, lon, now / (20 * 60_000L))
        synchronized(cache) { cache[key] }?.let { return it }
        val zone = TimeZone.getDefault()
        val raw = Weather.get("https://api.open-meteo.com/v1/forecast?latitude=${"%.2f".format(Locale.US, lat)}&longitude=${"%.2f".format(Locale.US, lon)}" +
            "&hourly=temperature_2m,precipitation,precipitation_probability,weather_code,wind_speed_10m,wind_gusts_10m,wind_direction_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,wind_speed_10m_max,wind_gusts_10m_max,wind_direction_10m_dominant" +
            "&forecast_days=14&timeformat=unixtime&timezone=${java.net.URLEncoder.encode(zone.id, "UTF-8")}", ua)
        return build(JSONObject(raw), now, zone).toString().also { synchronized(cache) { cache[key] = it } }
    }

    /** {elev, h12, d3, d7, d14}: columns of {label, sub, code, hi, lo?, mm, pct, wind, gust, dir, at}. */
    fun build(o: JSONObject, now: Long, zone: TimeZone): JSONObject {
        val h = Table(o.getJSONObject("hourly"))
        val cal = Calendar.getInstance(zone, Locale.US)
        fun hourOf(i: Int): Int { cal.timeInMillis = h.time(i); return cal.get(Calendar.HOUR_OF_DAY) }
        fun day(t: Long): String { cal.timeInMillis = t; return DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1] }
        val from = (0 until h.n).lastOrNull { h.time(it) <= now } ?: 0

        val h12 = JSONArray()
        for (i in from until minOf(from + 12, h.n)) h12.put(
            cell(if (i == from) "Now" else "%02d".format(hourOf(i)), if (hourOf(i) == 0 && i != from) day(h.time(i)) else "", h.int("weather_code", i), h.num("temperature_2m", i), null,
                h.num("precipitation", i), h.int("precipitation_probability", i), h.num("wind_speed_10m", i), h.num("wind_gusts_10m", i), h.int("wind_direction_10m", i), h.time(i)),
        )

        // Six-hour parts from the current one on; what's already past of it doesn't count.
        val d3 = JSONArray()
        var i = from
        while (i < h.n && d3.length() < 12) {
            val part = hourOf(i) / 6
            var end = i + 1
            while (end < h.n && hourOf(end) / 6 == part && end - i < 6) end++
            val r = i until end
            val windiest = r.maxByOrNull { h.num("wind_speed_10m", it) }!!
            d3.put(cell(PARTS[part], if (d3.length() == 0 || part == 0) day(h.time(i)) else "", code(r.map { h.int("weather_code", it) }), r.maxOf { h.num("temperature_2m", it) }, r.minOf { h.num("temperature_2m", it) },
                r.sumOf { h.num("precipitation", it) }, r.maxOf { h.int("precipitation_probability", it) }, h.num("wind_speed_10m", windiest), r.maxOf { h.num("wind_gusts_10m", it) }, h.int("wind_direction_10m", windiest), h.time(i)))
            i = end
        }

        val d = Table(o.getJSONObject("daily"))
        fun days(n: Int) = JSONArray().also { a ->
            for (k in 0 until minOf(n, d.n)) {
                val t = d.time(k)
                cal.timeInMillis = t
                val date = cal.get(Calendar.DAY_OF_MONTH).toString()
                a.put(cell(if (k == 0) "Today" else day(t), date, d.int("weather_code", k), d.num("temperature_2m_max", k), d.num("temperature_2m_min", k), d.num("precipitation_sum", k),
                    d.int("precipitation_probability_max", k), d.num("wind_speed_10m_max", k), d.num("wind_gusts_10m_max", k), d.int("wind_direction_10m_dominant", k), t))
            }
        }
        return JSONObject().put("elev", o.optDouble("elevation", 0.0).let { if (it.isNaN()) 0 else it.roundToInt() })
            .put("h12", h12).put("d3", d3).put("d7", days(7)).put("d14", days(14))
    }

    private val DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val PARTS = listOf("Night", "Morn", "Day", "Eve")

    /** One sign for several hours: anything that falls from the sky wins (the worst of it), else the most common. */
    fun code(l: List<Int>): Int = l.filter { it >= 51 }.maxOrNull() ?: l.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 0

    private fun cell(label: String, sub: String, code: Int, hi: Double, lo: Double?, mm: Double, pct: Int, wind: Double, gust: Double, dir: Int, at: Long): JSONObject =
        JSONObject().put("label", label).put("sub", sub).put("code", code).put("hi", hi.roundToInt()).put("lo", lo?.roundToInt() ?: JSONObject.NULL)
            .put("mm", (mm * 10).roundToInt() / 10.0).put("pct", pct).put("wind", wind.roundToInt()).put("gust", gust.roundToInt()).put("dir", dir).put("at", at)

    /** Columns by name; what the model doesn't know that far ahead (null) reads as 0. */
    private class Table(val o: JSONObject) {
        private val t = o.getJSONArray("time")
        val n = t.length()
        fun time(i: Int) = t.getLong(i) * 1000
        fun num(k: String, i: Int) = o.optJSONArray(k)?.optDouble(i, 0.0)?.takeIf { !it.isNaN() } ?: 0.0
        fun int(k: String, i: Int) = num(k, i).roundToInt()
    }
}
