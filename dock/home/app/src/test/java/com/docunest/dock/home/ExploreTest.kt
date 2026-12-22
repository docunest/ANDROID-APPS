package com.docunest.dock.home

import com.docunest.dock.home.ExploreRule.Pace
import com.docunest.dock.home.ExploreRule.Place
import com.docunest.dock.home.Hours.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.GregorianCalendar

class ExploreTest {
    private fun t(d: Int, h: Int, m: Int = 0, mo: Int = 12, y: Int = 2026) = GregorianCalendar(y, mo - 1, d, h, m)
    private fun at(s: String?, c: GregorianCalendar, special: Map<String, String> = emptyMap(), cc: String = "es") = Hours.at(Hours.parse(s), special, c, cc)

    // 22 December 2026 is a Tuesday, 27 a Sunday, 25 Christmas (Friday).
    @Test fun shopHours() {
        val s = "Mo-Fr 09:00-14:00,17:00-20:30; Sa 09:00-14:00; Su,PH off"
        assertEquals("Open · closes 14:00", at(s, t(22, 10)).label)
        assertEquals("Closed · opens 17:00", at(s, t(22, 15)).label) // the afternoon break
        assertEquals("Closed · opens tomorrow 09:00", at(s, t(22, 21)).label)
        assertEquals("Closed · opens tomorrow 09:00", at(s, t(27, 11)).label) // Sunday
        assertEquals("Closed · opens tomorrow 09:00", at(s, t(25, 11)).label) // Christmas, Saturday next
        assertEquals("Closed · opens Mon 09:00", at(s, t(26, 15)).label)
    }

    @Test fun holidaysTheTextDoesntMentionAreAQuestion() {
        assertEquals(State.UNKNOWN, at("Mo-Sa 09:00-21:00", t(25, 11)).state)
        assertEquals("Holiday: hours not known", at("Mo-Sa 09:00-21:00", t(25, 11)).label)
        assertEquals(State.OPEN, at("24/7", t(25, 11)).state)
        assertEquals(State.OPEN, at("Mo-Sa 09:00-21:00", t(25, 11), mapOf("2026-12-25" to "10:00-14:00")).state) // somebody checked
        assertEquals(State.CLOSED, at("Mo-Sa 09:00-21:00", t(24, 11), mapOf("2026-12-24" to "off")).state)
        assertTrue(Holidays.isHoliday("es", t(26, 1, mo = 3, y = 2027))) // Good Friday
        assertTrue(Holidays.isHoliday("fr", t(29, 1, mo = 3, y = 2027))); assertFalse(Holidays.isHoliday("es", t(29, 1, mo = 3, y = 2027)))
    }

    @Test fun pastMidnightSeasonsAndTheRest() {
        assertEquals("Open · closes 02:00", at("Mo-Su 20:00-02:00", t(23, 1)).label)
        assertEquals("Open 24 h", at("24/7", t(22, 3)).label)
        assertEquals(State.CLOSED, at("Apr-Sep Mo-Su 10:00-20:00; Oct-Mar off", t(22, 12)).state)
        assertEquals(State.OPEN, at("Nov 15-Mar 15 10:00-18:00", t(22, 12)).state)
        assertEquals(State.OPEN, at("Mo-Fr 11:00-14:00, 18:00-21:00; Sa 11:00-14:00", t(22, 19)).state)
        assertEquals(State.OPEN, at("Mo-Fr 08:00-20:00, Sa 09:00-13:00", t(26, 10)).state)
        assertEquals(State.OPEN, at("Mo-Sa,PH 09:00-21:00", t(25, 12)).state)
        assertEquals(State.OPEN, at("Fr-Mo 10:00-12:00", t(27, 11)).state)
        val pt = "Mo-Su 08:30-21:00; easter, Dec 25, Jan 01 off" // Pingo Doce
        assertEquals(State.CLOSED, at(pt, t(25, 12), cc = "pt").state); assertEquals(State.CLOSED, at(pt, t(28, 12, mo = 3, y = 2027), cc = "pt").state); assertEquals(State.OPEN, at(pt, t(22, 12), cc = "pt").state)
        assertEquals(State.OPEN, at("Mo-Su 08:30-22:00; easter 08:30-15:00", t(28, 12, mo = 3, y = 2027), cc = "pt").state)
        for (s in listOf("sunrise-sunset", "Su[1] 10:00-12:00", "Mo-Fr by appointment", "\"call us\"", "", null)) assertNull(s, Hours.parse(s))
        assertEquals("closed", Hours.week(Hours.parse("Mo-Sa 09:00-21:00; Su off"), emptyMap(), t(27, 9), "es")[0].second)
        assertEquals("Fri (holiday)" to "?", Hours.week(Hours.parse("Mo-Sa 09:00-21:00"), emptyMap(), t(22, 9), "es")[3])
    }

    private fun p(id: String, lat: Double, lng: Double, kind: String = "fuel", tab: String = "pit", hours: String? = "24/7", road: Int? = null, sub: String? = null, name: String = id, checked: Boolean = false, score: Int? = null, gone: Boolean = false) =
        Place(id, tab, kind, lat, lng, name, null, null, sub, hours, road = road, checked = checked, score = score, gone = gone)
    /** Straight north from the car, 1° = 111 km. */
    private val north = ExploreRule.Way.ahead(listOf(39.9 to -3.0, 40.0 to -3.0, 40.2 to -3.0, 40.9 to -3.0), 40.0, -3.0)!!
    private fun around(pace: Pace, way: ExploreRule.Way? = north, now: GregorianCalendar = t(22, 10)) = ExploreRule.Around(40.0, -3.0, 0.0, way, pace, now)

    @Test fun paceDecidesHowFar() {
        assertEquals(Pace.HIGHWAY, ExploreRule.pace(0.0, 100.0)) // just stopped at a toll
        assertEquals(Pace.ROAD, ExploreRule.pace(70.0, 50.0)); assertEquals(Pace.CITY, ExploreRule.pace(20.0, 25.0))
    }

    @Test fun theOtherSideOfTheMotorwayIsNoUse() {
        val l = listOf(p("south", 40.10, -3.0006, road = 180), p("north", 40.20, -2.9994, road = 0), p("behind", 39.95, -2.9994, road = 0))
        val r = ExploreRule.pick("pit", null, around(Pace.HIGHWAY)) { l }
        assertEquals(listOf("north", "south"), r.hits.map { it.p.id })
        assertEquals(listOf("yours", "other"), r.hits.map { it.side }); assertEquals(0, r.doubled)
        assertEquals(22.2, r.hits[0].km, 0.4)
        assertEquals("north", ExploreRule.pick("pit", null, around(Pace.HIGHWAY, null)) { l }.hits[0].p.id) // without a route, by heading
    }

    @Test fun onTheMotorwayBeforeLeavingIt() {
        val l = listOf(p("town", 40.10, -2.995), p("on", 40.14, -2.9994, road = 0), p("side", 40.10, -2.85))
        val r = ExploreRule.pick("pit", null, around(Pace.HIGHWAY, null)) { l }.hits
        assertEquals(listOf("on", "town"), r.map { it.p.id }); assertEquals("exit", r[1].side)
    }

    @Test fun nothingUsableLooksTwiceAsFar() {
        val far = listOf(p("closed", 40.1, -3.0, hours = "Mo-Su 06:00-07:00"), p("far", 40.7, -3.0))
        val r = ExploreRule.pick("pit", null, around(Pace.HIGHWAY)) { far }
        assertEquals(1, r.doubled); assertEquals("far", r.hits[0].p.id); assertEquals(3, r.hits[1].group)
    }

    @Test fun openWhenTheCarGetsThere() {
        val h = "Mo-Sa 09:00-14:00"
        // 13:50 now, 20 km = 18 min by motorway-ish road: closed by then.
        val r = ExploreRule.hit(p("shop", 40.18, -3.0, "grocery", "shopping", h), around(Pace.ROAD, now = t(22, 13, 50)), 32.0, 4.0)!!
        assertEquals(3, r.group)
        assertTrue(ExploreRule.hit(p("shop", 40.02, -3.0, "grocery", "shopping", h), around(Pace.ROAD, now = t(22, 13, 50)), 32.0, 4.0)!!.open.label.endsWith("too late"))
        assertEquals(1, ExploreRule.hit(p("x", 40.02, -3.0, "grocery", "shopping", null), around(Pace.ROAD), 32.0, 4.0)!!.group)
        assertEquals(0, ExploreRule.hit(p("wc", 40.02, -3.0, "toilets", "pit", null), around(Pace.ROAD), 32.0, 4.0)!!.group)
    }

    @Test fun smallShopsOnlyWhenAlone() {
        val small = p("Paco", 40.01, -3.0, "grocery", "shopping", "24/7", sub = "convenience"); val lidl = p("Lidl", 40.05, -3.0, "grocery", "shopping", "24/7", sub = "supermarket")
        val shut = p("Lidl", 40.05, -3.0, "grocery", "shopping", "Su 10:00-12:00", sub = "supermarket")
        assertEquals(listOf("Lidl"), ExploreRule.pick("shopping", null, around(Pace.CITY)) { listOf(small, lidl) }.hits.map { it.p.id })
        assertEquals("Paco", ExploreRule.pick("shopping", null, around(Pace.CITY)) { listOf(small, shut) }.hits[0].p.id)
    }

    @Test fun checkedPlacesJoinTheirPointOnTheMap() {
        val map = listOf(p("node/1", 40.0, -3.0, "grocery", "shopping", null, name = "LIDL"), p("node/2", 40.0, -3.1, "grocery", "shopping", null, name = "Dia"), p("node/3", 40.1, -3.0, "grocery", "shopping", null, name = "Aldi"))
        val checked = listOf(p("x/9", 40.0004, -3.0, "grocery", "shopping", "Mo-Sa 09:00-21:30", name = "Lidl Torrox", checked = true, score = 70), p("node/2", 40.0, -3.1, "grocery", "shopping", null, name = "Dia", checked = true, gone = true), p("x/3", 40.2, -3.0, "bazaar", "shopping", "24/7", name = "Bazar Li", checked = true))
        val m = ExploreRule.merge(map, checked)
        assertEquals(listOf("node/1", "node/3", "x/3"), m.map { it.id }) // closed for good is gone from the map too
        assertEquals("Mo-Sa 09:00-21:30", m[0].hours); assertTrue(m[0].checked); assertFalse(m[1].checked)
    }

    @Test fun boxesCoverTheWay() {
        val b = ExploreRule.boxes(40.0, -3.0, north, 52.0, 2.0)
        var y = 40.0; while (y < 40.46) { assertNotNull("$y", b.firstOrNull { y in it.s..it.n && -3.0 in it.w..it.e }); y += 0.01 }
        assertEquals(1, ExploreRule.boxes(40.0, -3.0, null, 12.0, 2.0).size)
        assertNull(ExploreRule.Way.ahead(listOf(41.0 to -3.0, 42.0 to -3.0), 40.0, -3.0)) // not on the route
    }

    @Test fun shortTripLooksAroundItsEnd() {
        val way = ExploreRule.Way.ahead(listOf(40.0 to -3.0, 40.02 to -3.0), 40.0, -3.0)!!
        val past = p("past", 40.07, -3.02)
        assertNotNull(ExploreRule.hit(past, around(Pace.CITY, way), 12.0, 2.0))
        assertTrue(ExploreRule.boxes(40.0, -3.0, way, 12.0, 2.0).any { past.lat in it.s..it.n && past.lng in it.w..it.e })
        val many = (1..20).map { p("p$it", 40.0 + it / 10000.0, -3.0, "parking") } + p("wc", 40.01, -3.0, "toilets")
        assertEquals(4, ExploreRule.mixed(ExploreRule.pick("pit", null, around(Pace.CITY)) { many }.hits).size)
    }

    @Test fun theMapsOwnAreaIsListed() {
        val l = listOf(p("here", 40.0, -3.0, "bazaar", "shopping", null), p("far", 40.5, -3.0, "bazaar", "shopping", null), p("mid", 40.51, -3.0, "bazaar", "shopping", null), p("food", 40.5, -3.0, "grocery", "shopping", null))
        val r = ExploreRule.area("shopping", "bazaar", 40.51, -3.0, 5.0, around(Pace.CITY), l)
        assertEquals(listOf("mid", "far"), r.map { it.p.id }); assertEquals(73.0, r[0].km, 2.0) // nearest to the map's middle first, km from the car
    }

    @Test fun severalWithoutHoursStopTheSearch() {
        val l = (1..4).map { p("b$it", 40.0 + it / 1000.0, -3.0, "bazaar", "shopping", null) }
        val r = ExploreRule.pick("shopping", "bazaar", around(Pace.CITY, null)) { l }
        assertEquals(0, r.doubled); assertEquals(4, r.hits.size)
    }

    @Test fun coolPlacesBestFirst() {
        val l = listOf(p("map", 40.01, -3.0, "castle", "explore", null), p("good", 40.2, -3.0, "nature", "explore", null, checked = true, score = 90), p("ok", 40.05, -3.0, "beach", "explore", null, checked = true, score = 60), p("far", 41.0, -3.0, "nature", "explore", null, checked = true, score = 99))
        assertEquals(listOf("good", "ok"), ExploreRule.cool(l, "nature", 40.0, -3.0, { t(22, 10) }).map { it.p.id }) // beaches are nature
        assertEquals(listOf("good", "ok", "map"), ExploreRule.cool(l, null, 40.0, -3.0, { t(22, 10) }).map { it.p.id })
    }
}
