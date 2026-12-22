package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadTest {
    private fun app(vararg t: Pair<Int, Long>) = LoadRule.App("a.b", mapOf(*t), 1.0, true)

    @Test fun percent() {
        val a = LoadRule.cpu("cpu  100 0 100 800 0 0 0 0 0 0"); val b = LoadRule.cpu("cpu  150 0 125 820 5 0 0 0 0 0")
        assertEquals(75, LoadRule.percent(a, b)); assertNull(LoadRule.percent(null, b)); assertNull(LoadRule.percent(b, b))
        assertNull(LoadRule.cpu("cpu0 1 2 3 4 5"))
    }
    @Test fun shares() {
        assertEquals(30.0, LoadRule.share(app(1 to 100, 2 to 50), app(1 to 120, 2 to 60), 100), 0.01)
        assertEquals("a process that ended takes its ticks along", 5.0, LoadRule.share(app(1 to 100, 2 to 5000), app(1 to 105), 100), 0.01)
        assertEquals(0.0, LoadRule.share(null, app(1 to 5000), 100), 0.01)
    }
    @Test fun colourOnlyWhenItLasts() {
        assertFalse(LoadRule.hot(listOf(100, 100, 100))); assertFalse(LoadRule.hot(listOf(99, 99, 20, 99)))
        assertTrue(LoadRule.hot(listOf(10, 90, 99, 85, 100)))
    }
}
