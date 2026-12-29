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
    @Test fun gpsIsAskedOftenOnlyWhenItHelps() {
        assertEquals(TrackFilter.SLOW, TrackFilter.pace(false, 10_000))
        assertEquals(TrackFilter.FAST, TrackFilter.pace(true, 10_000))
        assertEquals(TrackFilter.FAST, TrackFilter.pace(false, 40_000))
    }
}
