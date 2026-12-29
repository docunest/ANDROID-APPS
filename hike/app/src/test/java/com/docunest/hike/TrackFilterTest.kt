package com.docunest.hike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackFilterTest {
    private fun at(s: Int, eastM: Double, acc: Double = 8.0) = Fix(s * 1000L, -3.52 + eastM / (111320 * Math.cos(Math.toRadians(37.127))), 37.127, null, acc)

    @Test fun restingAddsNothing() = assertFalse(TrackFilter.keep(at(0, 0.0), at(60, 3.0), 0f))
    @Test fun walkingCounts() = assertTrue(TrackFilter.keep(at(0, 0.0), at(6, 7.0), 1.2f))
    @Test fun weakFixIsIgnored() = assertFalse(TrackFilter.keep(null, at(0, 0.0, 60.0), null))
    @Test fun gorgeWallJumpIsIgnored() = assertFalse(TrackFilter.keep(at(0, 0.0), at(2, 80.0, 20.0), 1f))
    @Test fun carRideIsNotAWalk() = assertFalse(TrackFilter.keep(at(0, 0.0), at(10, 150.0), 15f))
    @Test fun afterAPauseItStartsAgainAnywhere() = assertTrue(TrackFilter.keep(at(0, 0.0), at(700, 5000.0), 1f))
    @Test fun aSlowWalkInAWeakSpotKeepsItsLength() {
        var last: Fix? = null; var m = 0.0
        for (s in 0..600 step 2) { val f = at(s, s * 0.8, 20.0); if (TrackFilter.keep(last, f, 0.8f)) { last?.let { m += f.metresTo(it) }; last = f } }
        assertEquals(480.0, m, 15.0)
    }
    /** The kid's pace (2 km/h) with a position every 10 s: the length stays right and every find is passed closely enough. */
    @Test fun aSlowWalkEveryTenSeconds() {
        var last: Fix? = null; var m = 0.0; var n = 0
        for (s in 0..1800 step 10) { val f = at(s, s * 0.56); if (TrackFilter.keep(last, f, 0.56f)) { last?.let { m += f.metresTo(it) }; last = f; n++ } }
        assertEquals(1008.0, m, 15.0); assertTrue(m / n < 20)
    }

    @Test fun inTheGorgeARoughFixIsBetterThanAHole() {
        val a = Fix(1_000_000, -3.5150, 37.1270, null, 10.0)
        fun f(s: Int, m: Double, acc: Double) = Fix(a.t + s * 1000L, a.lon, a.lat + m / 110_950, null, acc)
        assertFalse(TrackFilter.keep(a, f(10, 40.0, 50.0), null))   // a better one may still come
        assertTrue(TrackFilter.keep(a, f(40, 40.0, 50.0), null))
        assertFalse(TrackFilter.keep(a, f(40, 20.0, 50.0), null))   // only wobble
        assertFalse(TrackFilter.keep(a, f(40, 60.0, 95.0), null))   // useless
        assertFalse(TrackFilter.keep(null, f(40, 60.0, 50.0), null))   // never the first point
    }

    @Test fun aDriveEndsTheWalkButOneFastFixDoesNot() {
        val c = TrackFilter.Car(); var t = 0L
        fun f(v: Float, n: Int, acc: Double = 5.0) = (1..n).any { t += 1000; c.feed(t, v, acc) }
        assertFalse(f(1.2f, 300)); assertFalse(f(15f, 3)); assertFalse(f(1f, 60)); assertFalse(f(4f, 200)); assertFalse(f(20f, 100, 60.0))
        assertFalse(f(9f, 30)); assertFalse(f(3f, 10)); assertTrue(f(9f, 10))   // a slow corner is still the same drive
    }
}
