package com.docunest.dock.home.core

import com.docunest.dock.home.Levels
import org.junit.Assert.assertEquals
import org.junit.Test

/** The 4G coverage probe only calms the Wi-Fi doctor down in a dead spot (owner, 2026-12-28). */
class CellularPlanTest {
    private fun input(t: Long, coverage: Boolean?) =
        WifiPlan.Input(t, connected = false, joining = false, oursVisible = false, btPhone = true, btSince = -1, inCall = false, wifiOn = true, coverage = coverage)

    @Test fun deadSpotNoKick() {
        val p = WifiPlan()
        p.next(input(0, false))
        val s = p.next(input(60_000, false))
        assertEquals(WifiPlan.Action.NONE, s.action)
        assertEquals(0, p.kicks)
    }

    @Test fun coverageStillKicks() {
        val p = WifiPlan()
        p.next(input(0, true))
        assertEquals(WifiPlan.Action.BT_KICK, p.next(input(60_000, true)).action)
        val q = WifiPlan()
        q.next(input(0, null))
        assertEquals(WifiPlan.Action.BT_KICK, q.next(input(60_000, null)).action)
    }

    @Test fun deadSpotNoAskOwner() {
        assertEquals("down/you", Levels.wifiState("LOST", true, false, false, false, false, 60).let { it.state + "/" + it.why })
        assertEquals("down/searching", Levels.wifiState("LOST", true, false, false, false, false, 60, cell = false).let { it.state + "/" + it.why })
    }
}
