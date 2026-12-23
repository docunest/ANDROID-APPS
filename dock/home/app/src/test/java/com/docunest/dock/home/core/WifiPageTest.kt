package com.docunest.dock.home.core

import com.docunest.dock.home.core.WifiPlan.Action
import com.docunest.dock.home.core.WifiPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Car home's Wi-Fi page: what it says is going on, and that a kick by hand restarts the wait. */
class WifiPageTest {
    private fun progress(
        connected: Boolean = false, wifiOn: Boolean = true, auto: Boolean = true, busy: String? = null,
        step: Step? = null, ageMs: Long = 0, kicked: Int? = null, near: String? = null,
    ) = WifiPage.progress(connected, wifiOn, auto, busy, 3, step, ageMs, kicked, near)

    @Test fun waitingAfterAKickSaysHowLongAgoAndWhenTheNextOneIs() {
        val p = progress(step = Step(Action.NONE, "kicked", Action.BT_KICK, 33_000), ageMs = 2_000, kicked = 12)
        assertEquals("waiting", p.state)
        assertEquals("Bluetooth was kicked 12 s ago, waiting for the iPhone's hotspot", p.text)
        assertEquals("next kick", p.next)
        assertEquals(31, p.inS)
        assertEquals("Bluetooth kick", progress(step = Step(Action.NONE, "x", Action.BT_KICK, 5_000)).next)
    }

    @Test fun aNetworkInRangeIsBeingJoined() {
        val p = progress(step = Step(Action.NONE, "visible", Action.JOIN, 8_000), near = "StarlinkVilnius")
        assertEquals("StarlinkVilnius is in range", p.text)
        assertEquals("joining", p.next)
        assertEquals(8, p.inS)
    }

    @Test fun runningBeatsWaitingAndConnectedIsQuiet() {
        assertEquals("busy", progress(busy = "Resetting Wi-Fi", step = Step(Action.NONE, "x", Action.BT_KICK, 9_000)).state)
        val ok = progress(connected = true, kicked = 6)
        assertEquals("ok", ok.state)
        assertEquals("", ok.text)
        assertNull(ok.inS)
    }

    @Test fun offAndNotAutomaticAreSaid() {
        assertTrue(progress(wifiOn = false).text.contains("off"))
        assertTrue(progress(auto = false).text.contains("Automatic fixing is off"))
    }

    @Test fun aWaitNeverGoesBelowZero() {
        assertEquals(0, progress(step = Step(Action.NONE, "x", Action.BT_KICK, 1_000), ageMs = 9_000).inS)
    }

    @Test fun kickByHandRestartsTheAutomaticWait() {
        val plan = WifiPlan()
        var t = 100_000L
        fun next() = plan.next(WifiPlan.Input(t, false, false, false, true, 0L, false, true))
        next()
        t += 5_000
        assertEquals(Action.BT_KICK, next().next) // 5 s to go
        plan.kickedByHand(t)
        repeat(44) { t += 1_000; assertEquals(Action.NONE, next().action) }
        t += 1_000
        assertEquals(Action.BT_KICK, next().action)
    }

    @Test fun everyWaitTellsWhatComesNext() {
        val plan = WifiPlan()
        fun at(t: Long) = plan.next(WifiPlan.Input(t, false, false, true, true, 0L, false, true))
        assertEquals("no wait before the first join", Action.JOIN, at(100_000L).action)
        val s = at(101_000L)
        assertEquals(Action.JOIN, s.next)
        assertEquals(WifiPlan.JOIN_TRY_MS - 1_000, s.waitMs)
    }
}
