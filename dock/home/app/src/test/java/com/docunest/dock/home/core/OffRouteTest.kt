package com.docunest.dock.home.core

import org.junit.Assert.*
import org.junit.Test

class OffRouteTest {
    private val o = OffRoute()
    private fun s(t: Int, off: Double, along: Double, speed: Double = 12.0, acc: Double = 8.0, left: Double = 5000.0) = o.step(t * 1000L, off, along, acc, speed, left, 1)

    @Test fun aDetourIsNoticedWithinSeconds() {
        s(100, 10.0, 500.0); assertNull(s(105, 90.0, 560.0)); assertNull(s(110, 140.0, 580.0))
        assertEquals("off the route by 190 m", s(115, 190.0, 600.0))
        o.asked(115_000)
        assertNull("not again at once", s(125, 300.0, 600.0)); assertNull(s(133, 320.0, 600.0))
        assertNotNull(s(140, 350.0, 600.0))
    }
    @Test fun aGpsWobbleOrStandingStillIsNot() {
        s(100, 80.0, 0.0); s(105, 20.0, 50.0); assertNull(s(110, 80.0, 100.0))
        for (t in 200..260 step 5) assertNull(s(t, 300.0, 100.0, speed = 0.0))
        for (t in 300..360 step 5) assertNull(s(t, 90.0, 100.0, acc = 40.0))
        for (t in 400..460 step 5) assertNull("a car park at the end", s(t, 120.0, 100.0, left = 200.0))
    }
    @Test fun turningBackIsNoticed() {
        s(100, 5.0, 2000.0); assertNull(s(110, 5.0, 1800.0)); assertEquals("driving back along the route (320 m)", s(130, 5.0, 1680.0))
    }
    @Test fun wazesOwnRoute() {
        val l = "[x] New route: OnlineRoute(route=Route(altId=0, alternativeRouteUuid='9554ab3a-6c4e-4c7f-b55e-a3e3c309d36a', tollInfo=null, totalLengthMeters=2637, x"
        WazeRoute.line(l, 1_000_000); assertEquals(2637, WazeRoute.lengthM(1_010_000))
        WazeRoute.line(l, 1_300_000); assertNull("said again later: not its length from here", WazeRoute.lengthM(1_300_000))
        assertNull(WazeRoute.changedSince(999_000, 1_005_000)) // the route the line was built for
        WazeRoute.line(l.replace("9554", "aaaa").replace("2637", "3100"), 1_400_000)
        assertNotNull(WazeRoute.changedSince(1_002_000, 1_401_000)); assertEquals(3100, WazeRoute.lengthM(1_401_000))
    }
    @Test fun onlyAnotherMusicAppIsTakenOut() {
        assertTrue(UnitMusic.opens("com.spotify.music"))
        for (p in listOf("", "null", "cls.local.music", "com.wits.ksw.music", UnitMusic.NOBODY)) assertFalse(p, UnitMusic.opens(p))
    }
}
