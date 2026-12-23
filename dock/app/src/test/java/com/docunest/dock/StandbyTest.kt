package com.docunest.dock

import com.docunest.dock.Standby.Do
import org.junit.Assert.assertEquals
import org.junit.Test

class StandbyTest {
    @Test fun oneOfTheTwoWorks() {
        assertEquals(Do.STEP_BACK, Standby.next(answers = true, working = true, silentMs = 0))
        assertEquals(Do.NOTHING, Standby.next(answers = true, working = false, silentMs = 0))
        // Car home updates or restarts: not at once.
        assertEquals(Do.NOTHING, Standby.next(answers = false, working = false, silentMs = 60_000))
        assertEquals(Do.TAKE_OVER, Standby.next(answers = false, working = false, silentMs = 180_000))
        // Car home not installed, or too old to take over.
        assertEquals(Do.NOTHING, Standby.next(answers = false, working = true, silentMs = 900_000))
    }
}
