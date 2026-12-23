package com.docunest.dock.home

import org.junit.Assert.*
import org.junit.Test

class DriveMergeTest {
    private fun pts(n: Int, lat: Double, t0: Long = 0) = (0 until n).map { Drives.P(t0 + it * 5000L, lat + it * 0.0004, -3.95 + it * 0.0001) }
    private val morning = DriveRules.encodeOne(pts(40, 36.70)); private val evening = DriveRules.encodeOne(pts(20, 36.75))

    @Test fun aDayOnlyGrows() {
        assertEquals("$morning $evening", DriveRules.merge(morning, evening))
        assertEquals(morning, DriveRules.merge(morning, "")); assertEquals(morning, DriveRules.merge("", morning))
        assertEquals("$morning $evening", DriveRules.merge("$morning $evening", evening))
    }
    @Test fun aPieceThatGrewIsKeptOnce() {
        val longer = DriveRules.encodeOne(pts(60, 36.70))
        assertEquals(longer, DriveRules.merge(morning, longer)); assertEquals(longer, DriveRules.merge(longer, morning))
        val rounded = DriveRules.encodeOne(pts(40, 36.70).map { it.copy(lat = it.lat + 0.00001) })
        assertEquals("a metre of rounding", 1, DriveRules.merge(morning, rounded).split(' ').size)
    }
    @Test fun theClockAtPowerOnIsNotADay() { assertFalse(DriveRules.clockSet("2023-12-25")); assertTrue(DriveRules.clockSet("2026-12-23")) }
}
