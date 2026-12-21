package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Alarm times, and where "today" and "this month" start for the data counter. */
class ClockTest {
    private fun cal() = Calendar.getInstance(TimeZone.getTimeZone("Europe/Madrid"))
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = cal().apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis

    @Test fun alarmIsTodayOrTomorrow() {
        val now = at(2026, 12, 22, 19, 30)
        assertEquals(at(2026, 12, 22, 21, 0), AlarmTimes.next(now, 21, 0, cal()))
        assertEquals(at(2026, 12, 23, 7, 5), AlarmTimes.next(now, 7, 5, cal()))
        assertEquals(at(2026, 12, 23, 19, 30), AlarmTimes.next(now, 19, 30, cal())) // this very minute = tomorrow
    }

    @Test fun alarmKeepsItsTimeOverAClockChange() {
        // Spain goes to summer time in the night to 2027-03-28: 07:00 is 23 h after 07:00 the day before.
        assertEquals(at(2027, 3, 28, 7, 0), AlarmTimes.next(at(2027, 3, 27, 7, 0), 7, 0, cal()))
        assertEquals(23 * 3_600_000L, at(2027, 3, 28, 7, 0) - at(2027, 3, 27, 7, 0))
    }

    @Test fun labels() {
        assertEquals("5 min", AlarmTimes.minutes(5))
        assertEquals("1 h", AlarmTimes.minutes(60))
        assertEquals("1 h 30 min", AlarmTimes.minutes(90))
    }

    @Test fun dataCountersStartAtMidnightAndOnTheFirst() {
        val now = at(2026, 12, 22, 19, 30)
        assertEquals(at(2026, 12, 22, 0, 0), Usage.dayStart(now, cal()))
        assertEquals(at(2026, 12, 1, 0, 0), Usage.monthStart(now, cal()))
        assertEquals(at(2026, 12, 1, 0, 0), Usage.monthStart(at(2026, 12, 1, 0, 0), cal()))
    }
}
