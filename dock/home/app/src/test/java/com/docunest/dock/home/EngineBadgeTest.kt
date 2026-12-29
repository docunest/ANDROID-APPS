package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EngineBadgeTest {
    @Test fun hardWorkIsSaidOnceAfter20s() {
        val r = EngineBadge.Rules()
        assertNull(r.step(0, 95.0, 88.0, true, 85.0, "NO")); assertNull(r.say)
        assertEquals("hard", r.step(21_000, 95.0, 88.0, true, 85.0, "NO")); assertNotNull(r.say); r.say = null
        r.step(40_000, 95.0, 88.0, true, 85.0, "NO"); assertNull(r.say) // not again
        r.step(42_000, 95.0, 88.0, true, 30.0, "NO")
        r.step(43_000, 95.0, 88.0, true, 85.0, "NO"); r.step(64_000, 95.0, 88.0, true, 85.0, "NO"); assertNull(r.say) // within 10 min
    }

    @Test fun hotWins() {
        val r = EngineBadge.Rules()
        assertEquals("hot", r.step(0, 131.0, 100.0, true, 20.0, "WARM")); assertNotNull(r.say)
    }

    @Test fun oilOverItsOwnNormal() {
        val r = EngineBadge.Rules()
        var t = 0L
        repeat(2000) { r.step(t, 100.0, 88.0, true, 30.0, "NO"); t += 1000 }
        assertNull(r.say)
        assertEquals("oil", r.step(t, 118.0, 90.0, true, 30.0, "NO")); assertNotNull(r.say)
    }

    @Test fun normalSaysNothingAndColdRevsDo() {
        val r = EngineBadge.Rules()
        assertNull(r.step(0, 30.0, 40.0, true, 40.0, "NO", 2500.0)); assertNull(r.say)
        r.step(1_000, 30.0, 40.0, true, 40.0, "NO", 3400.0)
        assertEquals("cold", r.step(4_000, 30.0, 40.0, true, 40.0, "NO", 3400.0)); assertNotNull(r.say)
        assertNull(r.step(5_000, 90.0, 88.0, true, 40.0, "NO", 3400.0))
    }
}
