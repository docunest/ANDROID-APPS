package com.docunest.dock.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class WeatherTextTest {
    private val zone = TimeZone.getTimeZone("Europe/Madrid")
    /** Tue 2026-12-22 00:00 in Madrid. */
    private val midnight = 1_797_894_000L
    private val now = (midnight + 19 * 3600L + 1500) * 1000 // Tue 19:25

    private fun hourly(suffix: String = "", n: Int = 336, temp: (Int) -> Double = { (it % 24).toDouble() }, rain: (Int) -> Double = { if (it == 20 || it == 21) 1.26 else 0.0 }, wind: (Int) -> Double = { if (it == 21) 44.6 else 10.0 }): JSONObject {
        fun col(f: (Int) -> Any) = JSONArray().also { a -> repeat(336) { a.put(if (it < n) f(it) else JSONObject.NULL) } }
        return JSONObject().put("time", JSONArray().also { a -> repeat(336) { a.put(midnight + it * 3600L) } }).put("temperature_2m$suffix", col { temp(it) }).put("precipitation$suffix", col { rain(it) })
            .put("precipitation_probability$suffix", col { if (it == 20) 80 else 5 }).put("weather_code$suffix", col { if (it == 20) 63 else 2 })
            .put("wind_speed_10m$suffix", col { wind(it) }).put("wind_gusts_10m$suffix", col { 20 }).put("wind_direction_10m$suffix", col { if (it == 21) 270 else 90 })
    }
    private fun JSONArray.at(i: Int) = getJSONObject(i)
    private val t = WeatherText.build(WeatherText.openMeteo(hourly(), ""), now, zone)

    @Test fun twelveHoursFromTheCurrentOne() {
        val h = t.getJSONArray("h12")
        assertEquals(12, h.length())
        assertEquals(listOf("Now", "20", "21"), (0..2).map { h.at(it).getString("label") })
        assertEquals("Wed", h.at(5).getString("sub")) // midnight
        assertEquals(1.3, h.at(1).getDouble("mm"), 0.0)
    }

    @Test fun threeDaysInSixHourPartsLeaveOutWhatIsPast() {
        val d = t.getJSONArray("d3")
        assertEquals(12, d.length())
        val eve = d.at(0)
        assertEquals("Eve Tue", eve.getString("label") + " " + eve.getString("sub"))
        assertEquals(19, eve.getInt("lo")); assertEquals(23, eve.getInt("hi")) // 18:00 is over
        assertEquals(2.5, eve.getDouble("mm"), 0.0); assertEquals(80, eve.getInt("pct"))
        assertEquals(63, eve.getInt("code")) // rain beats clouds
        assertEquals(45, eve.getInt("wind")); assertEquals(270, eve.getInt("dir")) // the windiest hour's direction
        assertEquals(listOf("Night", "Morn", "Day", "Eve", "Night"), (1..5).map { d.at(it).getString("label") })
        assertEquals("Wed", d.at(1).getString("sub")); assertEquals("", d.at(2).getString("sub"))
    }

    @Test fun sevenAndFourteenDaysAreWholeOnes() {
        assertEquals(7, t.getJSONArray("d7").length()); assertEquals(14, t.getJSONArray("d14").length())
        val d = t.getJSONArray("d14")
        assertEquals("Today 22", d.at(0).getString("label") + " " + d.at(0).getString("sub"))
        assertEquals("Mon 4", d.at(13).getString("label") + " " + d.at(13).getString("sub"))
        assertEquals(0, d.at(1).getInt("lo")); assertEquals(23, d.at(1).getInt("hi"))
        assertEquals(midnight * 1000, d.at(0).getLong("at")); assertEquals((midnight + 86400) * 1000, d.at(0).getLong("to"))
    }

    @Test fun aModelThatEndsEarlyIsShorterNotZero() {
        assertEquals(96, WeatherText.openMeteo(hourly("_x", n = 96), "_x").n)
        assertEquals(0, WeatherText.openMeteo(hourly(), "_missing").n)
    }

    @Test fun metNorwayFillsTheHoursBetween() {
        fun at(time: String, temp: Double, key: String, mm: Double, sign: String) = JSONObject("""{"time":"$time","data":{"instant":{"details":{"air_temperature":$temp,"wind_speed":10,"wind_from_direction":180.4}},"$key":{"summary":{"symbol_code":"$sign"},"details":{"precipitation_amount":$mm}}}}""")
        val o = JSONObject().put("properties", JSONObject().put("timeseries", JSONArray().put(at("2026-12-22T00:00:00Z", 10.0, "next_1_hours", 1.0, "lightrain")).put(at("2026-12-22T01:00:00Z", 8.0, "next_6_hours", 6.0, "heavysnow")).put(at("2026-12-22T07:00:00Z", 2.0, "next_6_hours", 0.0, "clearsky_day"))))
        val s = WeatherText.metNorway(o)
        assertEquals(8, s.n)
        assertEquals(5.0, s.temp[4], 0.001) // half way from 8 to 2
        assertEquals(1.0, s.rain[3], 0.001); assertEquals(36.0, s.wind[0], 0.001)
        assertEquals(listOf(61, 75, 0), listOf(s.code[0], s.code[6], s.code[7])); assertEquals(-1, s.pct[0])
    }

    @Test fun servicesDifferOnlyWhereItMatters() {
        val v = { a: Double, b: Double, c: Double -> Triple(a, b, c) }
        assertEquals("", WeatherText.differ(listOf(v(15.0, 1.0, 20.0), v(18.0, 2.5, 30.0), v(16.0, 0.0, 25.0))))
        assertEquals("rain 0–8 mm", WeatherText.differ(listOf(v(15.0, 0.0, 20.0), v(16.0, 8.2, 20.0), v(15.0, 5.0, 20.0))))
        assertEquals("12–19°, wind 20–55 km/h", WeatherText.differ(listOf(v(12.0, 0.0, 20.0), v(19.0, 0.0, 55.0), v(15.0, 0.0, 20.0))))
        assertEquals("", WeatherText.differ(listOf(v(5.0, 0.0, 0.0), v(25.0, 30.0, 90.0)))) // two aren't a comparison
        val m = { rain: Double, n: Int -> WeatherText.openMeteo(hourly("_m", n, rain = { if (it in 44..46) rain else 0.0 }), "_m") }
        val c = WeatherText.compare(listOf("A" to m(0.0, 336), "B" to m(3.0, 336), "C" to m(0.0, 72), "D" to m(0.1, 336)), now, zone)
        assertEquals("Wed Eve: rain 0–9 mm", c.getString("first"))
        assertEquals("rain 0–9 mm", c.getJSONObject("diff").getJSONArray("d3").getString(4))
        assertTrue(c.getJSONObject("diff").getJSONArray("d14").getString(9).isEmpty())
    }

    @Test fun anAnswerFromTheLastHourIsntFetchedAgain() {
        val web = java.net.ServerSocket(0); var asked = 0
        Thread { runCatching { while (true) web.accept().use { c -> asked++; c.getInputStream().read(ByteArray(4096)); c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nn$asked".toByteArray()) } } }.apply { isDaemon = true }.start()
        val dir = java.nio.file.Files.createTempDirectory("wx").toFile()
        try {
            Weather.dir = dir; val url = "http://127.0.0.1:${web.localPort}/a"
            assertEquals("n1", Weather.kept(url, "test", Weather.HOUR_MS)); assertEquals("n1", Weather.kept(url, "test", Weather.HOUR_MS))
            dir.listFiles()!!.single().setLastModified(System.currentTimeMillis() - 2 * Weather.HOUR_MS)
            assertEquals("n2", Weather.kept(url, "test", Weather.HOUR_MS)); assertEquals(2, asked)
        } finally { Weather.dir = null; web.close(); dir.deleteRecursively() }
    }
}
