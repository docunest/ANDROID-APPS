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

    @Test fun webTimeCorrectsOnlyARealDifference() {
        val real = Upkeep.FLOOR + 400_000_000L
        assertEquals(real + 500 + 100, Upkeep.webTime(real - 3 * 3_600_000L, real, 200)) // hours behind after a night off
        assertEquals(real + 500 + 100, Upkeep.webTime(1_703_495_244_000L, real, 200)) // December 2023 at power-on
        assertNull(Upkeep.webTime(real + 10_000, real, 200)) // a few seconds: leave it
        assertNull(Upkeep.webTime(real - 3_600_000L, real, 9_000)) // too slow an answer to trust
        assertNull(Upkeep.webTime(real, 1_703_495_244_000L, 200)) // a server saying 2023
    }
}
