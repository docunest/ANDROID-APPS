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

    private fun forecast(): JSONObject {
        val n = 14 * 24
        fun col(f: (Int) -> Number) = JSONArray().also { a -> repeat(n) { a.put(f(it)) } }
        fun day(f: (Int) -> Number) = JSONArray().also { a -> repeat(14) { a.put(f(it)) } }
        return JSONObject().put("elevation", 560.4)
            .put("hourly", JSONObject().put("time", col { midnight + it * 3600L }).put("temperature_2m", col { it % 24 }).put("precipitation", col { if (it == 20 || it == 21) 1.26 else 0.0 })
                .put("precipitation_probability", col { if (it == 20) 80 else 5 }).put("weather_code", col { if (it == 20) 63 else 2 })
                .put("wind_speed_10m", col { if (it == 21) 44.6 else 10.0 }).put("wind_gusts_10m", col { 20 }).put("wind_direction_10m", col { if (it == 21) 270 else 90 }))
            .put("daily", JSONObject().put("time", day { midnight + it * 86400L }).put("weather_code", day { 3 }).put("temperature_2m_max", day { 15 + it }).put("temperature_2m_min", day { it })
                .put("precipitation_sum", day { 0.04 }).put("precipitation_probability_max", JSONArray("[10,null]")).put("wind_speed_10m_max", day { 30 }).put("wind_gusts_10m_max", day { 50 }).put("wind_direction_10m_dominant", day { 180 }))
    }
    private fun JSONArray.at(i: Int) = getJSONObject(i)
    private val t = WeatherText.build(forecast(), (midnight + 19 * 3600L + 1500) * 1000, zone) // Tue 19:25

    @Test fun twelveHoursFromTheCurrentOne() {
        val h = t.getJSONArray("h12")
        assertEquals(12, h.length())
        assertEquals(listOf("Now", "20", "21"), (0..2).map { h.at(it).getString("label") })
        assertEquals("Wed", h.at(5).getString("sub")) // midnight
        assertEquals(1.3, h.at(1).getDouble("mm"), 0.0)
        assertEquals(560, t.getInt("elev"))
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

    @Test fun sevenAndFourteenDays() {
        assertEquals(7, t.getJSONArray("d7").length()); assertEquals(14, t.getJSONArray("d14").length())
        val d = t.getJSONArray("d14")
        assertEquals("Today 22", d.at(0).getString("label") + " " + d.at(0).getString("sub"))
        assertEquals("Mon 4", d.at(13).getString("label") + " " + d.at(13).getString("sub"))
        assertEquals(0, d.at(5).getInt("pct")) // not known that far ahead
        assertTrue(WeatherText.code(listOf(1, 1, 3)) == 1 && WeatherText.code(emptyList()) == 0)
    }
}
