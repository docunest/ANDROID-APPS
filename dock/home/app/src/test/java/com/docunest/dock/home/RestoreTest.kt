package com.docunest.dock.home

import com.docunest.dock.home.Restore.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreTest {
    private val at = 1_797_950_000_000L
    private fun step(now: Long = at + 600_000, online: Boolean = true, gps: Boolean = true, left: Double? = 12_000.0, waited: Long = 6_000) =
        Restore.step(now, at, online, gps, left, waited)

    @Test fun `sent once internet, GPS and the clock are there`() {
        assertEquals(Step.SEND, step())
        assertEquals(Step.WAIT, step(online = false))
        assertEquals(Step.WAIT, step(gps = false))
        assertEquals(Step.WAIT, step(now = 1_703_495_243_000L))
    }

    @Test fun `never back to a place already reached`() = assertEquals(Step.DROP, step(left = 400.0, online = false))

    @Test fun `old trips and endless waits end`() {
        assertEquals(Step.DROP, step(now = at + 7 * 3_600_000L))
        assertEquals(Step.DROP, step(online = false, waited = 21 * 60_000L))
    }
}
