package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TripTest {
    private fun fix(t: Long, lat: Double, lon: Double, v: Float? = null) = Trip.Fix(t, lat, lon, v, 5f)

    @Test fun countsDrivenDistanceAndIgnoresLeaps() {
        val trip = Trip()
        // 0.01° of latitude ≈ 1112 m, every 40 s ≈ 100 km/h
        for (i in 0..10) trip.add(fix(i * 40_000L, 38.70 + i * 0.01, -9.14, 27.8f))
        assertEquals(11.1, trip.drivenM / 1000, 0.1)
        trip.add(fix(11 * 40_000L, 40.0, -9.14)) // 140 km in 40 s: a glitch
        assertEquals(11.1, trip.drivenM / 1000, 0.1)
        assertEquals(100.0, trip.speedKmh, 1.0)
    }

    @Test fun average15MinSurvivesAShortStop() {
        val trip = Trip()
        var t = 0L
        for (i in 0..20) { trip.add(fix(t, 38.70 + i * 0.01, -9.14, 27.8f)); t += 40_000L } // ~13 min at 100 km/h
        for (i in 0..3) { trip.add(fix(t, 38.90, -9.14, 0f)); t += 30_000L } // 2 min stopped
        assertEquals(0.0, trip.speedKmh, 0.5)
        assertTrue("avg ${trip.avg15Kmh(t)}", trip.avg15Kmh(t) in 70.0..100.0)
    }

    @Test fun newTripAfterTheCarWasOff() {
        val trip = Trip()
        trip.add(fix(0, 38.70, -9.14)); trip.add(fix(60_000, 38.71, -9.14))
        trip.add(fix(3 * 3_600_000L, 38.72, -9.14))
        assertEquals(0.0, trip.drivenM, 0.001)
        assertEquals(3 * 3_600_000L, trip.startedAt)
    }
}

class SunTest {
    @Test fun lisbonOnTheWinterSolstice() {
        val tz = TimeZone.getTimeZone("Europe/Lisbon")
        val c = Calendar.getInstance(tz).apply { clear(); set(2026, Calendar.DECEMBER, 21, 0, 0, 0) }
        val d = Sun.day(38.72, -9.14, c.timeInMillis)
        val rise = Calendar.getInstance(tz).apply { timeInMillis = d.riseMs!! }
        val set = Calendar.getInstance(tz).apply { timeInMillis = d.setMs!! }
        // Published: 07:51 and 17:18
        assertEquals(7 * 60 + 51.0, (rise.get(Calendar.HOUR_OF_DAY) * 60 + rise.get(Calendar.MINUTE)).toDouble(), 3.0)
        assertEquals(17 * 60 + 18.0, (set.get(Calendar.HOUR_OF_DAY) * 60 + set.get(Calendar.MINUTE)).toDouble(), 3.0)
    }

    @Test fun polarNight() {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(2026, Calendar.DECEMBER, 21) }
        val d = Sun.day(78.2, 15.6, c.timeInMillis) // Svalbard
        assertNull(d.riseMs); assertEquals("night", d.polar)
    }
}

class WeatherRuleTest {
    private fun h(t: Double, r: Int, c: Int = 3) = WeatherRule.Hour("20:00", t, r, c)
    @Test fun rainShowsChanceThenRange() = assertEquals("70%  11–14°", WeatherRule.pill(listOf(h(14.0, 40), h(13.0, 70), h(11.0, 60)))!!.short)
    @Test fun warningWins() = assertEquals("warn", WeatherRule.pill(listOf(h(14.0, 90, 95), h(12.0, 20)))!!.icon)
    @Test fun hotShowsMax() = WeatherRule.pill(listOf(h(27.0, 0), h(31.4, 10)))!!.let { assertEquals("sun", it.icon); assertEquals("Max 31°", it.short) }
    @Test fun steadyShowsOneNumber() = assertEquals("18°", WeatherRule.pill(listOf(h(18.2, 0), h(17.9, 5)))!!.short)
    @Test fun nothing() = assertNull(WeatherRule.pill(emptyList()))
}

class StackListTest {
    private val text = javaClass.classLoader!!.getResource("stacklist-android11.txt")!!.readText()

    @Test fun readsRealOutput() {
        val waze = StackList.find(text, "com.waze")
        assertNotNull(waze)
        assertEquals(10, waze!!.id); assertEquals("fullscreen", waze.mode); assertEquals(1920, waze.r)
        assertNull(StackList.find(text, "com.nope"))
    }

    @Test fun freeformTask() {
        val t = """Stack id=12 bounds=[0,0][1920,720] displayId=0 userId=0
 configuration={1.0 winConfig={ mBounds=Rect(144, 16 - 1264, 704) mWindowingMode=freeform mDisplayWindowingMode=fullscreen } s.9}
  taskId=14: com.waze/com.waze.FreeMapAppActivity bounds=[144,16][1264,704] userId=0 visible=true topActivity=ComponentInfo{com.waze/com.waze.MainActivity}"""
        val w = StackList.find(t, "com.waze")!!
        assertEquals("freeform", w.mode); assertEquals(144, w.l); assertEquals(704, w.b)
    }
}

class LevelsTest {
    @Test fun wifi() {
        assertEquals(3, Levels.wifiBars("ONLINE", -55)); assertEquals(2, Levels.wifiBars("ONLINE", -72)); assertEquals(1, Levels.wifiBars("ONLINE", -80))
        assertEquals(1, Levels.wifiBars("NO_INTERNET", -50)); assertEquals(0, Levels.wifiBars("LOST", 0)); assertEquals(0, Levels.wifiBars(null, 0))
    }
    @Test fun gps() { assertEquals(3, Levels.gpsBars("GREAT")); assertEquals(1, Levels.gpsBars("WEAK")); assertEquals(0, Levels.gpsBars("NO_SKY")) }
}
