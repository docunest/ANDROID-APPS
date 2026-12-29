package com.docunest.dock.home.core.car

import org.junit.Assert.*
import org.junit.Test

class ReverseCountTest {
    private fun shift(c: ReverseCount, t: Long, rawBefore: Boolean = true) { if (rawBefore) c.raw(t - 10); c.message("11", "03-01", t); c.raw(t + 300); c.tick(t + 5_000); c.message("11", "03-00", t + 5_000) }

    @Test fun tenGoodShiftsPass() {
        val c = ReverseCount(); assertTrue(c.say(0).startsWith("Starting"))
        for (i in 1..9) shift(c, i * 20_000L)
        assertFalse(c.over); shift(c, 200_000); assertTrue(c.passed); assertEquals(300, c.worstStop); assertTrue(c.say(0).startsWith("PASSED"))
    }

    @Test fun aShiftWithoutRawProvesNothing() {
        val c = ReverseCount(); c.raw(0); shift(c, 20_000, false); assertEquals(0, c.good); assertEquals(1, c.skipped)
        c.message("11", "05-01", 30_000); c.message("11", "03", 30_000); c.tick(90_000); assertFalse("not the camera", c.over)
    }

    @Test fun aCameraThatStaysFails() {
        val c = ReverseCount(); shift(c, 20_000); c.raw(39_990); c.message("11", "03-01", 40_000); c.message("11", "03-01", 60_000)
        c.tick(69_000); assertFalse(c.over); c.tick(70_100); assertTrue(c.over); assertFalse(c.passed)
        c.message("11", "03-00", 80_000); assertTrue("stays failed", c.say(80_000).startsWith("FAILED after 1"))
    }
}
