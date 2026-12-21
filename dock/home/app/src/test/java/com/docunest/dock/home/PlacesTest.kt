package com.docunest.dock.home

import com.docunest.dock.home.BookmarkList.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The short Bookmarks list and the town on its tiles, with the owner's real places. */
class PlacesTest {
    private val now = 1_800_000_000_000L
    private val h = 3_600_000L
    private val torrox = 36.7327 to -3.9607
    private fun p(id: String, km: Double, sentH: Long, usedH: Long? = null, camp: Boolean = false, title: String = id) =
        Place(id, title, torrox.first + km / 111.2, torrox.second, camp, now - sentH * h, usedH?.let { now - it * h } ?: 0L, "https://maps.app.goo.gl/x")
    private fun short(vararg l: Place, at: Pair<String, Long>? = null) = BookmarkList.short(l.toList(), torrox.first, torrox.second, now, at)

    @Test fun lastUsedCampsiteFirstAndANewOneSecond() {
        val old = p("canelas", 400.0, 240, usedH = 120, camp = true)
        val pino = p("pino", 0.2, 60, usedH = 50, camp = true)
        assertEquals(listOf("pino"), short(old, pino)) // other campsites are the past, however near
        assertEquals(listOf("pino", "taiga"), short(old, pino, p("taiga", 180.0, 3, camp = true)))
        assertEquals(listOf("pino"), short(old, pino, p("taiga", 180.0, 30, camp = true))) // sent over 24 h ago, never used
    }

    @Test fun parkedInACampsiteCountsAsUsed() {
        val pino = p("pino", 0.2, 60, usedH = 50, camp = true)
        val walkIn = p("walkin", 0.0, 90, camp = true)
        assertEquals("walkin", short(pino, walkIn, at = "walkin" to now - h).first())
        assertEquals("walkin", BookmarkList.campHere(listOf(pino, walkIn), torrox.first, torrox.second))
        assertNull(BookmarkList.campHere(listOf(pino), torrox.first + 0.1, torrox.second))
    }

    @Test fun otherPlacesNearOrRecentNewestUnopenedFirst() {
        assertEquals(
            listOf("new", "near", "far-recent"),
            short(p("far-recent", 900.0, 100, usedH = 99), p("near", 5.0, 900, usedH = 800), p("new", 30.0, 2), p("gone", 250.0, 200, usedH = 190)),
        )
    }

    @Test fun videosAndWebPagesAreNotPlaces() {
        assertFalse(BookmarkList.isPlace(Place("v", "Keistuolių Teatras", null, null, false, now, 0, "https://m.youtube.com/playlist?list=1")))
        assertFalse(BookmarkList.isPlace(Place("w", "Some article", null, null, false, now, 0, "https://example.com/google.com/maps")))
        assertFalse(BookmarkList.isPlace(Place("u", "https://maps.app.goo.gl/abc", null, null, false, now, 0, "https://maps.app.goo.gl/abc")))
        assertFalse(BookmarkList.isPlace(Place("i", "Eglė’s iPhone", null, null, false, now, 0, "")))
        assertTrue(BookmarkList.isPlace(Place("t", "TAIGA Puerto Santa María", null, null, true, now, 0, "https://www.google.com/maps?q=TAIGA")))
    }

    @Test fun theSamePlaceSentTwiceIsOneRow() {
        val a = p("a", 1.0, 5, usedH = 4, title = "Bazar Beijing"); val b = p("b", 1.2, 2, title = "Bazar Beijing")
        assertEquals(listOf("b"), short(a, b))
        assertEquals(now - 4 * h, BookmarkList.merged(listOf(a, b)).single().opened)
    }

    @Test fun townAndRegion() {
        mapOf(
            "Av. de Andalucía, 122, 29793 Torrox Costa, Málaga, España" to ("Torrox Costa" to "Málaga"),
            "P.º Marítimo de la Puntilla, s/n, 11500 El Puerto de Sta María, Cádiz, Spain" to ("El Puerto de Sta María" to "Cádiz"),
            "11006 Cádiz, Spain" to ("Cádiz" to "Spain"),
            "7630-740 Zambujeira do Mar, Portugal" to ("Zambujeira do Mar" to "Portugal"),
            "Largo Do Mercado, Edif Infante Lj B, Aljezur, Faro, Portugal" to ("Aljezur" to "Faro"),
            "N360, Caldas da Rainha, Portugal" to ("Caldas da Rainha" to "Portugal"),
            "Rúa Ribeira Sacra, 50, 32003 Ourense, Province of Ourense, España" to ("Ourense" to "España"),
            "Tr.ª Alfredo Nan, 4 - 6, 32660 Allariz, Province of Ourense, España" to ("Allariz" to "Ourense"),
            "Lidl, 6, Rua Leão de Oliveira, Santo Amaro, Alcântara, Lisboa, 1300-350, Portugal" to ("Alcântara" to "Lisboa"),
            "A-7206, Árchez, Spain" to ("Árchez" to "Spain"),
            "7630-174, Portugal" to ("Portugal" to ""),
            "" to ("" to ""),
        ).forEach { (a, want) -> assertEquals(a, want, BookmarkList.town(a)) }
    }
}

/** The height warning, with the owner's day: coast 19 m / 15°, mountains 704 m / 9°. */
class HeightTest {
    private fun s(elev: Double, temp: Double, km: Double = 10.0, rain: Double = 0.0, snow: Double = 0.0, gust: Double = 10.0, code: Int = 1, lat: Double = 36.83) =
        HeightWatch.Spot(lat, -3.96, km, elev, temp, rain, snow, gust, code)
    private val coast = s(19.0, 15.0, 0.0, lat = 36.73)

    @Test fun climbOnTheRouteWithColderWetterWeatherWarns() {
        val a = HeightRule.judge(coast, listOf(s(120.0, 14.0, 4.0), s(560.0, 9.0, rain = 1.2)), true)!!
        assertEquals(2, a.level)
        assertEquals("In 10 km: 560 m, 541 m higher · 9° instead of 15° · rain", HeightRule.note(a))
    }

    @Test fun climbWithTheSameWeatherIsOnlyTold() {
        val a = HeightRule.judge(coast, listOf(s(560.0, 13.0)), true)!!
        assertEquals(1, a.level)
        assertNull(HeightRule.judge(coast, listOf(s(200.0, 5.0, rain = 3.0)), true)) // not a matter of height
    }

    @Test fun parkedAtTheCoastItDoesNotWarnJustForColdHills() {
        assertNull(HeightRule.judge(coast, listOf(s(704.0, 9.0)), false))
        val a = HeightRule.judge(coast, listOf(s(704.0, 1.0, snow = 0.4, code = 73)), false)!!
        assertEquals("10 km north: 704 m, 685 m higher · 1° instead of 15° · snow", HeightRule.note(a))
    }

    @Test fun theWorstPlaceWins() {
        val a = HeightRule.judge(coast, listOf(s(900.0, 10.0, 20.0), s(600.0, 8.0, 30.0, rain = 2.0, gust = 70.0)), true)!!
        assertEquals(600.0, a.spot.elev, 0.0)
        assertEquals(listOf("rain", "gusts 70 km/h", "7° colder"), a.worse)
    }

    @Test fun pointsAlongTheRouteStartAtTheCar() {
        val line = (0..100).map { 36.0 + it * 0.01 to -4.0 } // ~111 km due north
        val pts = HeightRule.ahead(line, 36.2, -4.0, null)
        assertEquals(4.0, pts.first().third, 0.0)
        assertEquals(36.2 + 4 / 111.2, pts.first().first, 0.002)
        assertEquals(37.0, pts.last().first, 0.0001) // ends at the destination
        assertTrue(HeightRule.ahead(line.take(1), 36.2, -4.0, null).isEmpty())
        assertEquals(16, HeightRule.around(36.7, -4.0).size)
    }
}
