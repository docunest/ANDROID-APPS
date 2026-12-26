package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val a = trip.averages(t, Trip.Count.DRIVE).second; assertTrue("avg $a", a in 70.0..101.0)
    }

    @Test fun average15MinIgnoresAStaleRestoredPath() {
        // Car home restarted mid-drive: its saved path ended ~31 km and 40 min back (the car drove on at
        // ~45 km/h meanwhile). Then 10 min at 90 km/h. The whole 31 km used to land in the window (~180 km/h).
        val trip = Trip()
        var t = 0L
        for (i in 0..10) { trip.add(fix(t, 38.40 + i * 0.002, -9.14, 25f)); t += 9_000L }
        t += 40 * 60_000L
        var lat = 38.70 // the first fix after the restart
        for (i in 0..60) { trip.add(fix(t, lat, -9.14, 25f)); lat += 0.00225; t += 10_000L } // 250 m / 10 s = 90 km/h
        val avg = trip.averages(t - 10_000L, Trip.Count.DRIVE).second
        assertTrue("avg15 $avg (towing at 90)", avg in 60.0..95.0)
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

class RadioRulesTest {
    private fun st(id: String, tags: List<String>, lang: String = "lithuanian", cc: String = "LT") =
        com.docunest.dock.home.radio.Station(id, id, "http://x/$id", cc, "Vilnius", lang, tags, "mp3", 128, 10, 10, null, null)

    @Test fun startsWithPopDanceRock() {
        val t = com.docunest.dock.home.radio.Taste()
        val ranked = t.rank(listOf(st("news", listOf("news")), st("jazz", listOf("jazz")), st("pop", listOf("pop"))))
        assertEquals("pop", ranked.first().id); assertEquals("news", ranked.last().id)
    }

    @Test fun learnsFromKeepAndSkip() {
        val t = com.docunest.dock.home.radio.Taste()
        val a = st("a", listOf("rock")); val b = st("b", listOf("rock"))
        repeat(3) { t.heard(b, 30_000, skipped = true) }
        t.heard(a, 200_000, skipped = false)
        assertEquals("a", t.rank(listOf(b, a)).first().id)
    }

    @Test fun blocksStationsAndWholeKinds() {
        val t = com.docunest.dock.home.radio.Taste()
        t.block(st("x", listOf("pop")))
        t.blockedKinds += "lang:russian"
        val ranked = t.rank(listOf(st("x", listOf("pop")), st("ru", listOf("pop"), lang = "russian", cc = "RU"), st("ok", listOf("pop"))))
        assertEquals(listOf("ok"), ranked.map { it.id })
    }

    @Test fun keepRuleAndStorageCap() {
        assertTrue(com.docunest.dock.home.radio.LibraryRule.keep(180_000, true))
        assertTrue(!com.docunest.dock.home.radio.LibraryRule.keep(179_000, true))
        assertTrue(!com.docunest.dock.home.radio.LibraryRule.keep(600_000, false))
        val recs = listOf(com.docunest.dock.home.radio.LibraryRule.Rec("old", 3, 1), com.docunest.dock.home.radio.LibraryRule.Rec("mid", 3, 2), com.docunest.dock.home.radio.LibraryRule.Rec("new", 3, 3))
        assertEquals(listOf("old"), com.docunest.dock.home.radio.LibraryRule.evict(recs, 6).map { it.file })
    }

    @Test fun icyTitle() {
        assertEquals("Queen - Bohemian Rhapsody", com.docunest.dock.home.radio.LibraryRule.streamTitle("StreamTitle='Queen - Bohemian Rhapsody';StreamUrl='';"))
        assertNull(com.docunest.dock.home.radio.LibraryRule.streamTitle("StreamTitle='';"))
    }

    @Test fun bufferKeepsOrderAndSkipsWhenOverrun() {
        val b = com.docunest.dock.home.radio.Buffer(8)
        b.write("abcdef".toByteArray(), 6)
        val at = longArrayOf(0); val out = ByteArray(4)
        assertEquals(4, b.read(at, out, 10)); assertEquals("abcd", String(out))
        b.write("ghijkl".toByteArray(), 6) // 12 written, holds the last 8: efghijkl
        val n = b.read(at, out, 10); assertEquals("efgh", String(out, 0, n)); assertEquals(8L, at[0])
    }
}

class TripAverageTest {
    @Test fun tripAverageCountsStops() {
        val trip = Trip()
        val t0 = 1_000_000L // real fixes carry wall-clock times; 0 means "no trip yet"
        for (i in 0..10) trip.add(Trip.Fix(t0 + i * 40_000L, 38.70 + i * 0.01, -9.14, 27.8f, 5f)) // ~11 km in 400 s
        assertEquals(100.0, trip.averages(t0 + 400_000L, Trip.Count.ALL).first, 3.0)
        assertEquals(50.0, trip.averages(t0 + 800_000L, Trip.Count.ALL).first, 2.0) // then parked as long again: half
    }

    /** The owner's drive of 2026-12-22: 10 minutes standing, out of the gate, 25 km/h, a light, a shop. */
    @Test fun averageIsAboutDriving() {
        val trip = Trip(); var t = 1_000_000L; var lat = 36.73
        val go = { ms: Double, secs: Int -> for (i in 0 until secs / 5) { t += 5_000; lat += ms * 5 / 111_195; trip.add(Trip.Fix(t, lat, -3.95, ms.toFloat(), 5f)) } }
        go(0.0, 60); go(0.8, 100)          // garage and gate
        go(7.0, 300); go(0.0, 90); go(7.0, 300) // 25 km/h with a red light
        for (i in 1..40) { t += 30_000; trip.add(Trip.Fix(t, lat + (i % 2) * 0.0002, -3.95, 0f, 20f)) } // 20 min at the shop, the position wandering
        val d = trip.averages(t, Trip.Count.DRIVE); val r = trip.averages(t, Trip.Count.ROLL); val a = trip.averages(t, Trip.Count.ALL)
        assertEquals(22.0, d.first, 1.5); assertEquals(22.0, d.second, 1.5); assertEquals(25.0, r.first, 1.5); assertTrue("all ${a.first}", a.first < 12)
        assertTrue(Trip().averages(t, Trip.Count.DRIVE).first.isNaN())
    }
}

class TileCacheTest {
    @Test fun tileNumbersMatchOsm() {
        // Lisbon at z10: OSM tile 486/392
        assertEquals(486, TileCache.xTile(-9.14, 10)); assertEquals(392, TileCache.yTile(38.72, 10))
    }
    @Test fun viewTilesIncludeMargin() {
        val t = TileCache.tilesFor(38.70, -9.15, 38.73, -9.12, 12)
        assertTrue(t.size in 9..20); assertTrue(t.all { it.first == 12 })
    }
}

class StreamQualityTest {
    private fun st(id: String, name: String, url: String, codec: String, br: Int, cc: String = "LT") =
        com.docunest.dock.home.radio.Station(id, name, url, cc, "", "", emptyList(), codec, br, 0, 0, null, null)
    private val Q = com.docunest.dock.home.radio.Quality

    @Test fun sameStationPlaysItsBestStreamUpToTheCapAndKeepsItsId() {
        val list = listOf(
            st("a", "ZIP FM", "http://z/128.mp3", "mp3", 128),
            st("b", "Zip FM [AAC 64]", "http://z/64.aac", "aac", 64),
            st("c", "ZIP FM 320", "http://z/320.mp3", "mp3", 320),
            st("f", "ZIP FM 192", "http://z/192.mp3", "mp3", 192),
            st("d", "Zip FM is Kasetes", "http://k/192", "mp3", 192),
            st("e", "ZIP FM", "http://other/128", "mp3", 128, cc = "JM"),
        )
        val out = Q.upgradeStreams(list)
        assertEquals(listOf("a", "b", "c", "f", "d", "e"), out.map { it.id })
        assertEquals("http://z/192.mp3", out[0].url); assertEquals("http://z/128.mp3", out[0].alt); assertEquals(192, out[0].bitrate)
        assertEquals("http://z/192.mp3", out[1].url)
        assertEquals("http://z/192.mp3", out[2].url) // 320 listed: the 192 one plays (cap)
        assertEquals("", out[3].alt) // already the best
        assertEquals("http://k/192", out[4].url) // another channel
        assertEquals("http://other/128", out[5].url) // another country
    }

    @Test fun qualityNotRawBitRateAndTheCap() {
        // AAC 128 sounds better than MP3 160; AAC 192 beats MP3 192; over 192 only without a smaller one; never FLAC.
        assertTrue(Q.better(st("a", "x", "u1", "mp3", 160), st("b", "x", "u2", "aac", 128)))
        assertTrue(Q.better(st("a", "x", "u1", "mp3", 192), st("b", "x", "u2", "aac", 192)))
        assertFalse(Q.better(st("a", "x", "u1", "mp3", 128), st("b", "x", "u2", "mp3", 320)))
        assertTrue(Q.better(st("a", "x", "u1", "mp3", 320), st("b", "x", "u2", "mp3", 128)))
        assertTrue(Q.better(st("a", "x", "u1", "mp3", 320), st("b", "x", "u2", "mp3", 256)))
        assertFalse(Q.better(st("a", "x", "u1", "mp3", 128), st("b", "x", "u2", "flac", 1411)))
        assertTrue(Q.better(st("a", "x", "u1", "mp3", 96), st("b", "x", "u2", "opus", 128)))
    }

    @Test fun badUrlsAreNeverPicked() {
        val list = listOf(st("a", "R", "http://r/128", "mp3", 128), st("b", "R", "http://r/192", "mp3", 192))
        assertEquals("http://r/128", Q.upgradeStreams(list, setOf("http://r/192"))[0].url)
    }

    @Test fun variantsOnlyWhenTheUrlCarriesTheRateAndUpToTheCap() {
        assertEquals(listOf("https://stream1.zipfm.lt/zipfm192.mp3" to 192, "https://stream1.zipfm.lt/zipfm160.mp3" to 160),
            Q.betterVariants("https://stream1.zipfm.lt/zipfm128.mp3", 128))
        assertEquals(listOf("http://s.lt:8000/live/192" to 192), Q.betterVariants("http://s.lt:8000/live/320", 320)) // over the cap: down to it
        assertTrue(Q.betterVariants("http://s.lt:8000/live/192", 192).isEmpty())
        assertTrue(Q.betterVariants("http://s.lt:8000/stream", 128).isEmpty()) // no rate in the URL (the port doesn't count)
        assertTrue(Q.betterVariants("http://s.lt/radio1/128", 64).isEmpty()) // the number isn't the bit rate
        assertTrue(Q.betterVariants("http://s.lt/a128/b64", 128).isEmpty()) // ambiguous
        assertTrue(Q.wantsProbe(st("a", "x", "u", "mp3", 128))); assertTrue(Q.wantsProbe(st("a", "x", "u", "mp3", 320)))
        assertFalse(Q.wantsProbe(st("a", "x", "u", "mp3", 192))); assertFalse(Q.wantsProbe(st("a", "x", "u", "aac", 128)))
    }
}

class DrivesTest {
    private fun p(t: Long, lat: Double, lon: Double) = Drives.P(t, lat, lon)

    @Test fun polylineRoundTripMatchesGoogle() {
        // Google's documented example.
        val pts = listOf(p(0, 38.5, -120.2), p(1, 40.7, -120.95), p(2, 43.252, -126.453))
        val s = DriveRules.encodeOne(pts)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", s)
        val back = DriveRules.decode(s)
        assertEquals(3, back.size)
        assertEquals(43.252, back[2][0], 1e-5); assertEquals(-126.453, back[2][1], 1e-5)
    }

    @Test fun drivesSplitAtLongStopsAndJumpsNeverJoined() {
        val pts = ArrayList<Drives.P>()
        var t = 0L
        for (i in 0..5) { pts += p(t, 36.70 + i * 0.001, -4.40); t += 10_000 }   // drive 1
        t += 30 * 60_000L                                                         // 30 min parked
        for (i in 0..5) { pts += p(t, 36.71 + i * 0.001, -4.40); t += 10_000 }   // drive 2
        pts += p(t, 37.50, -4.40); t += 10_000                                    // 88 km jump
        for (i in 1..5) { pts += p(t, 37.50 + i * 0.001, -4.40); t += 10_000 }
        val segs = DriveRules.segments(pts)
        assertEquals(3, segs.size)
        assertEquals(listOf(6, 6, 6), segs.map { it.size })
        assertEquals(3, DriveRules.encode(segs).split(' ').size)
    }
}

/** Turning the iDrive knob on the keyboard: key by key along each row, on to the next row, round in a loop. */
class KnobStepTest {
    private val g = com.docunest.dock.home.keyboard.KeyGrid
    private val P = com.docunest.dock.home.keyboard.KeyGrid::Pos

    @Test fun walksTheRowThenTheNext() {
        val page = g.LETTERS
        assertEquals(P(0, 1), g.step(page, P(0, 0), true))
        assertEquals(P(1, 0), g.step(page, P(0, page[0].lastIndex), true)) // end of "1…0" → "q"
        assertEquals(P(0, page[0].lastIndex), g.step(page, P(1, 0), false)) // back from "q" → "0"
    }

    @Test fun loopsRound() {
        val page = g.LETTERS
        val last = P(page.lastIndex, page.last().lastIndex)
        assertEquals(P(0, 0), g.step(page, last, true))
        assertEquals(last, g.step(page, P(0, 0), false))
        // A full turn visits every key once and comes back.
        var p = P(0, 0); val seen = mutableSetOf<com.docunest.dock.home.keyboard.KeyGrid.Pos>()
        repeat(page.sumOf { it.size }) { seen += p; p = g.step(page, p, true) }
        assertEquals(page.sumOf { it.size }, seen.size); assertEquals(P(0, 0), p)
    }

    @Test fun wifiIconStatesAndWhy() {
        fun w(l: String?, phone: Boolean = true, kicking: Boolean = false, notBack: Boolean = false, paused: Boolean = false, down: Long = 60) =
            Levels.wifiState(l, true, phone, kicking, notBack, paused, down).let { it.state + "/" + it.why }
        assertEquals("ok/", w("ONLINE")); assertEquals("issues/", w("POOR")); assertEquals("off/", w("OFF"))
        assertEquals("down/phone", w("NO_INTERNET")); assertEquals("down/joining", w("JOINING"))
        assertEquals("down/fixing", w("KICKED", kicking = true))
        assertEquals("down/you", w("KICKED", notBack = true)) // the kick didn't bring the phone back
        assertEquals("down/you", w("LOST", phone = false)) // not on Bluetooth for 60 s of no internet
        assertEquals("down/searching", w("LOST", phone = false, down = 5)) // just lost: give it a moment
        assertEquals("down/searching", w("LOST")) // on Bluetooth: the next kick can still help
        assertEquals("down/paused", w("LOST", phone = false, paused = true))
    }
}
