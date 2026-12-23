package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpkeepTest {
    private val good = Upkeep.FLOOR + 1_800_000_000L

    @Test fun `the unit's power-on dates get the last good time`() {
        assertEquals(good, Upkeep.clockToSet(0, good))
        assertEquals(good, Upkeep.clockToSet(1_703_495_243_000L, good)) // 2023-12-25
    }

    @Test fun `a believable clock is never touched, not even back`() {
        assertNull(Upkeep.clockToSet(Upkeep.FLOOR + 1, good))
        assertNull(Upkeep.clockToSet(good + 86_400_000L, good))
    }

    @Test fun `nothing remembered, nothing set`() = assertNull(Upkeep.clockToSet(0, 0))
}
