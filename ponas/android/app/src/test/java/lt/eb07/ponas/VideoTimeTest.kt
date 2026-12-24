package lt.eb07.ponas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class VideoTimeTest {
    private val min = 60_000L
    private val nine = Calendar.getInstance().apply { clear(); set(2026, 11, 23, 9, 0) }.timeInMillis

    /** Watches [minutes] second by second, as the player does. */
    private fun VideoTime.watch(minutes: Int, from: Long): VideoTime {
        var s = this
        for (i in 1..minutes * 60) s = s.watched(1, from + i * 1000L)
        return s
    }

    @Test fun sessionThenBreakThenDayLimit() {
        var s = VideoTime().at(nine)
        assertEquals(25 * 60, s.left)
        s = s.watch(25, nine)
        assertTrue(s.out)
        assertEquals(nine + 55 * min, s.nextAt())
        assertTrue(s.at(nine + 54 * min).out)
        s = s.at(nine + 55 * min)
        assertEquals(25 * 60, s.left)
        s = s.watch(25, nine + 55 * min).at(nine + 120 * min)
        assertEquals("the day has 10 min left", 10 * 60, s.left)
        s = s.watch(10, nine + 120 * min)
        assertTrue(s.at(nine + 600 * min).out)
        assertNull(s.nextAt())
        assertEquals("a new day starts fresh", 25 * 60, s.at(nine + 24 * 60 * min).left)
    }

    @Test fun shortPauseDoesNotRestartTheSession() {
        val s = VideoTime().watch(10, nine).at(nine + 30 * min)
        assertEquals(15 * 60, s.left)
        assertEquals(25 * 60, s.at(nine + 40 * min).left)
    }

    @Test fun extraTimeComesOnTopOfTheDay() {
        var s = VideoTime().watch(25, nine).addExtra(15 * 60, nine + 25 * min)
        assertEquals(15 * 60, s.left)
        s = s.watch(15, nine + 25 * min)
        assertTrue(s.out)
        assertEquals(35 * 60, s.dayLeft)
        assertEquals(40 * 60, s.total)
    }

    @Test fun unlimitedLastsUntilTheDayEndsOrIsSwitchedOff() {
        var s = VideoTime().watch(25, nine).setUnlimited(true, nine + 25 * min).watch(60, nine + 25 * min)
        assertFalse(s.out)
        assertEquals(85 * 60, s.total)
        assertTrue(s.setUnlimited(false, nine + 85 * min).out)
        s = s.at(nine + 24 * 60 * min)
        assertFalse(s.unlimited)
    }

    @Test fun endSessionAndClockSetBack() {
        val s = VideoTime().watch(5, nine).addExtra(600, nine).endSession(nine + 5 * min)
        assertTrue(s.out)
        assertFalse(s.at(nine + 35 * min).out)
        val back = s.at(nine - 60 * min)
        assertEquals(nine - 60 * min, back.lastAt)
    }
}
