package com.docunest.hike

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestFilterTest {
    private fun lie(f: RestFilter, from: Long, to: Long) { for (t in from..to step 200) f.feed(9.8f + if (t % 400 == 0L) 0.05f else -0.05f, t) }
    @Test fun restsAfterTwoStillMinutesWithAFix() { val f = RestFilter(0); f.gotFix(); lie(f, 0, 119_000); assertFalse(f.mayRest(119_000)); lie(f, 119_200, 120_000); assertTrue(f.mayRest(120_000)) }
    @Test fun keepsSearchingForTheFirstFix() { val f = RestFilter(0); lie(f, 0, 600_000); assertFalse(f.mayRest(600_000)); lie(f, 600_200, 900_000); assertTrue(f.mayRest(900_000)) }
    @Test fun walkingKeepsItAwake() { val f = RestFilter(0); f.gotFix(); for (t in 0L..600_000L step 200) f.feed(9.8f + 2f * Math.sin(t / 90.0).toFloat(), t); assertFalse(f.mayRest(600_000)) }
    @Test fun oneStepStartsTheWaitAgain() { val f = RestFilter(0); f.gotFix(); lie(f, 0, 100_000); assertTrue(f.feed(12f, 100_200)); lie(f, 100_400, 130_000); assertFalse(f.mayRest(130_000)) }
}
