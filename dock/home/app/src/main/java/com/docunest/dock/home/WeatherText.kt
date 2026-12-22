package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * The weather page's chart for one place (owner, 2026-12-22): 12 hours, 3 days in six-hour parts, 7 and 14
 * days, all from one hourly series. Open-Meteo's own pick of models; MET Norway when Open-Meteo says "too
 * many requests" (its free limit goes by address, and phones and Starlink share those with strangers).
 * [compare] holds five weather services against each other and names what they really disagree on.
 * Everything but the fetching is pure, tested without a device.
 */
object WeatherText {
    /** Hour by hour from [t0] (ms). NaN / -1 = not known. */
    class Series(val t0: Long, val temp: DoubleArray, val rain: DoubleArray, val pct: IntArray, val code: IntArray, val wind: DoubleArray, val gust: DoubleArray, val dir: IntArray) {
        val n get() = temp.size
        fun time(i: Int) = t0 + i * HOUR
    }

    private const val HOUR = 3_600_000L
    private fun f2(v: Double) = "%.2f".format(Locale.US, v)
    private fun zoneParam() = java.net.URLEncoder.encode(TimeZone.getDefault().id, "UTF-8")

    /** Built anew each time ("Now" moves on), from an answer kept for an hour. */
    fun load(lat: Double, lon: Double, ua: String): String {
        val now = System.currentTimeMillis()
        return try {
            val o = JSONObject(Weather.kept("https://api.open-meteo.com/v1/forecast?latitude=${f2(lat)}&longitude=${f2(lon)}" +
                "&hourly=temperature_2m,precipitation,precipitation_probability,weather_code,wind_speed_10m,wind_gusts_10m,wind_direction_10m&forecast_days=14&timeformat=unixtime&timezone=${zoneParam()}", ua, Weather.HOUR_MS))
            build(openMeteo(o.getJSONObject("hourly"), ""), now, TimeZone.getDefault()).put("elev", height(o)).put("src", "Open-Meteo")
        } catch (e: Weather.Busy) {
            HomeLog.add("WX", "text: Open-Meteo limit, asking MET Norway")
            val o = JSONObject(Weather.kept("https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=${f2(lat)}&lon=${f2(lon)}", ua, Weather.HOUR_MS))
            build(metNorway(o), now, TimeZone.getDefault()).put("elev", o.getJSONObject("geometry").getJSONArray("coordinates").optDouble(2, 0.0).roundToInt()).put("src", "MET Norway")
        }.toString()
    }

    private fun height(o: JSONObject) = o.optDouble("elevation", 0.0).let { if (it.isNaN()) 0 else it.roundToInt() }

    // ---- The two providers as one series ----

    fun openMeteo(h: JSONObject, suffix: String): Series {
        val t = h.getJSONArray("time")
        fun col(k: String) = h.optJSONArray(k + suffix)
        val temp = col("temperature_2m")
        // Models end at different days: up to the last hour with a temperature.
        val n = (t.length() downTo 1).firstOrNull { temp != null && !temp.isNull(it - 1) } ?: 0
        fun num(k: String, none: Double = 0.0): DoubleArray { val a = col(k); return DoubleArray(n) { a?.optDouble(it, none)?.takeIf { v -> !v.isNaN() } ?: none } }
        return Series(if (t.length() > 0) t.getLong(0) * 1000 else 0L, num("temperature_2m", Double.NaN), num("precipitation"), num("precipitation_probability", -1.0).toInts(), num("weather_code").toInts(),
            num("wind_speed_10m"), num("wind_gusts_10m"), num("wind_direction_10m").toInts())
    }
    private fun DoubleArray.toInts() = IntArray(size) { this[it].roundToInt() }

    /** Hourly for two or three days, then every six hours: spread over the hours between. */
    fun metNorway(o: JSONObject): Series {
        val a = o.getJSONObject("properties").getJSONArray("timeseries")
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val at = LongArray(a.length()) { fmt.parse(a.getJSONObject(it).getString("time"))!!.time }
        val t0 = at.first(); val n = ((at.last() - t0) / HOUR).toInt() + 1
        val temp = DoubleArray(n); val rain = DoubleArray(n); val pct = IntArray(n) { -1 }; val code = IntArray(n); val wind = DoubleArray(n); val gust = DoubleArray(n); val dir = IntArray(n)
        for (i in at.indices) {
            val d = a.getJSONObject(i).getJSONObject("data"); val x = d.getJSONObject("instant").getJSONObject("details")
            val from = ((at[i] - t0) / HOUR).toInt(); val to = if (i + 1 < at.size) ((at[i + 1] - t0) / HOUR).toInt() else from + 1
            val next = if (i + 1 < at.size) a.getJSONObject(i + 1).getJSONObject("data").getJSONObject("instant").getJSONObject("details") else x
            val part = d.optJSONObject("next_1_hours") ?: d.optJSONObject("next_6_hours")
            val hours = if (d.has("next_1_hours")) 1 else 6
            for (k in from until to) {
                val f = (k - from) / (to - from).toDouble()
                temp[k] = x.getDouble("air_temperature") * (1 - f) + next.getDouble("air_temperature") * f
                wind[k] = 3.6 * x.optDouble("wind_speed", 0.0); gust[k] = 3.6 * x.optDouble("wind_speed_of_gust", 0.0); dir[k] = x.optDouble("wind_from_direction", 0.0).roundToInt()
                rain[k] = (part?.optJSONObject("details")?.optDouble("precipitation_amount", 0.0) ?: 0.0) / hours
                part?.optJSONObject("details")?.optDouble("probability_of_precipitation", -1.0)?.let { pct[k] = it.roundToInt() }
                code[k] = symbol(part?.optJSONObject("summary")?.optString("symbol_code").orEmpty())
            }
        }
        return Series(t0, temp, rain, pct, code, wind, gust, dir)
    }

    /** MET Norway's symbol names as WMO codes. */
    fun symbol(s: String): Int = when {
        "thunder" in s -> 95
        "snow" in s -> if ("heavy" in s) 75 else 73
        "sleet" in s -> 66
        "rain" in s -> if ("heavy" in s) 65 else if ("light" in s) 61 else 63
        "fog" in s -> 45
        s.startsWith("clearsky") -> 0
        s.startsWith("fair") -> 1
        s.startsWith("partly") -> 2
        else -> 3
    }

    // ---- Columns ----

    /** {t0, temp[], rain[], h12, d3, d7, d14}: the hours for the curve, and per column {label, sub, code, hi, lo, mm, pct, wind, gust, dir, at, to}. */
    fun build(s: Series, now: Long, zone: TimeZone): JSONObject {
        val out = JSONObject().put("t0", s.t0).put("temp", JSONArray().also { a -> s.temp.forEach { a.put((it * 10).roundToInt() / 10.0) } })
            .put("rain", JSONArray().also { a -> s.rain.forEach { a.put((it * 100).roundToInt() / 100.0) } })
        for ((k, l) in spans(s, now, zone)) out.put(k, JSONArray().also { a -> l.forEach { a.put(cell(s, it)) } })
        return out
    }

    class Span(val label: String, val sub: String, val hours: IntRange, val at: Long, val to: Long)

    fun spans(s: Series, now: Long, zone: TimeZone): Map<String, List<Span>> {
        val cal = Calendar.getInstance(zone, Locale.US)
        fun hourOf(i: Int): Int { cal.timeInMillis = s.time(i); return cal.get(Calendar.HOUR_OF_DAY) }
        fun day(i: Int): String { cal.timeInMillis = s.time(i); return DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1] }
        if (s.n == 0) return mapOf("h12" to emptyList(), "d3" to emptyList(), "d7" to emptyList(), "d14" to emptyList())
        val from = ((now - s.t0) / HOUR).toInt().coerceIn(0, s.n - 1)
        val h12 = (from until minOf(from + 12, s.n)).map { i ->
            Span(if (i == from) "Now" else "%02d".format(hourOf(i)), if (hourOf(i) == 0 && i != from) day(i) else "", i..i, s.time(i), s.time(i + 1))
        }
        // Six-hour parts from the current one on; what's already past of it doesn't count.
        val d3 = ArrayList<Span>()
        var i = from
        while (i < s.n && d3.size < 12) {
            val part = hourOf(i) / 6
            var end = i + 1
            while (end < s.n && hourOf(end) / 6 == part && end - i < 6) end++
            d3 += Span(PARTS[part], if (d3.isEmpty() || part == 0) day(i) else "", i until end, s.time(i), s.time(end))
            i = end
        }
        // Whole days by the calendar (23 or 25 hours when the clock changes).
        val days = ArrayList<Span>()
        i = from; while (i > 0 && hourOf(i) != 0) i--
        while (i < s.n && days.size < 14) {
            var end = i + 1
            while (end < s.n && hourOf(end) != 0) end++
            cal.timeInMillis = s.time(i)
            if (end - i >= 12 || days.isEmpty()) days += Span(if (days.isEmpty()) "Today" else day(i), cal.get(Calendar.DAY_OF_MONTH).toString(), i until end, s.time(i), s.time(end))
            i = end
        }
        return mapOf("h12" to h12, "d3" to d3, "d7" to days.take(7), "d14" to days)
    }

    private val DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val PARTS = listOf("Night", "Morn", "Day", "Eve")

    /** One sign for several hours: anything that falls from the sky wins (the worst of it), else the most common. */
    fun code(l: List<Int>): Int = l.filter { it >= 51 }.maxOrNull() ?: l.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 0

    private fun cell(s: Series, c: Span): JSONObject {
        val r = c.hours; val windiest = r.maxByOrNull { s.wind[it] }!!
        // A day's sign is the daytime's: a dry sunny day with a shower at 3 a.m. isn't a rainy one.
        val shown = if (r.count() > 12) r.filter { it - r.first in 7..21 }.ifEmpty { r.toList() } else r.toList()
        return JSONObject().put("label", c.label).put("sub", c.sub).put("code", code(shown.map { s.code[it] }))
            .put("hi", r.maxOf { s.temp[it] }.roundToInt()).put("lo", r.minOf { s.temp[it] }.roundToInt())
            .put("mm", (r.sumOf { s.rain[it] } * 10).roundToInt() / 10.0).put("pct", r.maxOf { s.pct[it] })
            .put("wind", s.wind[windiest].roundToInt()).put("gust", r.maxOf { s.gust[it] }.roundToInt()).put("dir", s.dir[windiest]).put("at", c.at).put("to", c.to)
    }

    // ---- Several weather services against each other ----

    val MODELS = listOf("ecmwf_ifs025" to "ECMWF (Europe)", "icon_seamless" to "ICON (Germany)", "meteofrance_seamless" to "Météo-France", "gfs_seamless" to "GFS (USA)", "ukmo_seamless" to "UK Met Office")

    /** The services themselves reckon anew only every 3-6 hours: kept for three. */
    fun loadSources(lat: Double, lon: Double, ua: String): String {
        val o = JSONObject(Weather.kept("https://api.open-meteo.com/v1/forecast?latitude=${f2(lat)}&longitude=${f2(lon)}&hourly=temperature_2m,precipitation,wind_speed_10m" +
            "&models=${MODELS.joinToString(",") { it.first }}&forecast_days=14&timeformat=unixtime&timezone=${zoneParam()}", ua, 3 * Weather.HOUR_MS))
        return compare(MODELS.map { (id, name) -> name to openMeteo(o.getJSONObject("hourly"), "_$id") }.filter { it.second.n > 0 }, System.currentTimeMillis(), TimeZone.getDefault()).toString()
    }

    /** {t0, models: [{name, temp[], rain[]}], diff: {d3: [text or ""], d7, d14}, first: "Wed Eve: rain 0–8 mm" or "", n}. */
    fun compare(l: List<Pair<String, Series>>, now: Long, zone: TimeZone): JSONObject {
        val longest = l.maxByOrNull { it.second.n }!!.second
        val diff = JSONObject(); var first = ""
        for ((k, spans) in spans(longest, now, zone)) {
            if (k == "h12") continue // which hour a shower comes always differs
            val a = JSONArray(); var day = ""
            for (c in spans) {
                if (c.sub.isNotEmpty() && k == "d3") day = c.sub
                val having = l.map { it.second }.filter { it.n > c.hours.last }
                val text = differ(having.map { s -> Triple(c.hours.maxOf { s.temp[it] }, c.hours.sumOf { s.rain[it] }, c.hours.maxOf { s.wind[it] }) })
                a.put(text)
                if (first.isEmpty() && text.isNotEmpty() && k != "d14") first = (if (k == "d3") "$day ${c.label}" else c.label) + ": " + text
            }
            diff.put(k, a)
        }
        return JSONObject().put("t0", longest.t0).put("n", l.size).put("first", first).put("diff", diff).put("models", JSONArray().also { a ->
            l.forEach { (name, s) ->
                a.put(JSONObject().put("name", name).put("temp", JSONArray().also { x -> s.temp.forEach { x.put((it * 10).roundToInt() / 10.0) } })
                    .put("rain", JSONArray().also { x -> s.rain.forEach { x.put((it * 100).roundToInt() / 100.0) } }))
            }
        })
    }

    /** What would change plans, from (highest temperature, rain in mm, wind km/h) of each service; "" = they agree well enough. */
    fun differ(v: List<Triple<Double, Double, Double>>): String {
        if (v.size < 3) return ""
        val t = v.map { it.first }; val r = v.map { it.second }; val w = v.map { it.third }
        fun range(l: List<Double>) = "${l.min().roundToInt()}–${l.max().roundToInt()}"
        return listOfNotNull(
            "rain ${range(r)} mm".takeIf { r.max() >= 3 && r.max() - r.min() >= 3 && r.min() < r.max() / 3 },
            "${range(t)}°".takeIf { t.max() - t.min() >= 5 },
            "wind ${range(w)} km/h".takeIf { w.max() >= 40 && w.max() - w.min() >= 20 },
        ).joinToString(", ")
    }
}
