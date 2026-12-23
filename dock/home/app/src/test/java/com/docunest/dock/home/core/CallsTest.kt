package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallsTest {
    /** The unit's log of 2026-12-23, number changed. */
    @Test fun numberComesAndGoesWithTheCall() {
        val s = GocState()
        listOf("[MG3]", "[IC]", "[MG6]", "[IG]").forEach { s.feed(0, "goc: send_ind: $it serial") }
        assertNull(s.number)
        s.feed(1, "goc: send_ind: [IG+34600111222] serial")
        assertEquals("+34600111222", s.number)
        s.feed(2, "goc: send_ind: [MG6] serial")
        assertEquals("+34600111222", s.number)
        s.feed(3, "goc: send_ind: [IF] serial"); s.feed(3, "goc: send_ind: [MG3] serial")
        assertNull(s.number)
        // The phone's Bluetooth address isn't a number.
        s.feed(4, "goc: send_ind: [MG5] serial"); s.feed(4, "goc: send_ind: [IB843328081613] serial")
        assertNull(s.number)
    }

    @Test fun cardForEachState() {
        assertEquals(Calls.Show.NOTHING, Calls.show(3, false, false, 0, 0))
        assertEquals(Calls.Show.RINGING, Calls.show(5, false, false, 60_000, 0)) // stays while it rings
        assertEquals(Calls.Show.DIALLING, Calls.show(4, false, false, 0, 0))
        assertEquals(Calls.Show.TALKING, Calls.show(6, false, false, 9_999, 0))
        assertEquals(Calls.Show.PILL, Calls.show(6, false, false, 10_000, 0))
        assertEquals(Calls.Show.NOTHING, Calls.show(6, false, true, 0, 0))
        assertEquals(Calls.Show.PAUSED, Calls.show(6, true, false, 0, 0))
        assertEquals("2:05", Calls.clock(125))
    }

    @Test fun pauseHoldsThePhoneOffThenEnds() {
        assertEquals(BtPause.Do.DROP, BtPause.next(0, 180_000, true, -4_000))
        assertEquals(BtPause.Do.WAIT, BtPause.next(1_000, 180_000, true, 0)) // just dropped: the log needs a moment
        assertEquals(BtPause.Do.WAIT, BtPause.next(60_000, 180_000, false, 0))
        assertEquals(BtPause.Do.DROP, BtPause.next(60_000, 180_000, true, 0)) // it came back by itself
        assertEquals(BtPause.Do.END, BtPause.next(180_000, 180_000, true, 0))
    }

    @Test fun pauseAfterARestart() {
        assertEquals(200_000L, BtPause.resume(100_000, 200_000))
        assertNull(BtPause.resume(200_000, 200_000))
        assertNull(BtPause.resume(20_000, 5_000_000)) // from before the unit was switched off
    }
}
