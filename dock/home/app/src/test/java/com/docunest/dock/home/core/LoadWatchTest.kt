package com.docunest.dock.home.core

import com.docunest.dock.home.core.LoadWatch.Judge.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoadWatchTest {
    @Test fun aCpuIncidentNeedsTwoHighSamplesAndEndsAfterTwoCalmOnes() {
        val j = LoadWatch.Judge(); var t = 0L; fun s(p: Int) = j.cpu(p, 3000L * ++t)
        assertEquals(Event.NONE, s(90)); assertEquals(Event.NONE, s(40)) // one spike isn't an incident
        assertEquals(Event.NONE, s(85)); assertEquals(Event.START, s(100))
        assertEquals(Event.NONE, s(100)); assertEquals(Event.NONE, s(50)); assertEquals(Event.NONE, s(70)) // one calm sample isn't the end
        assertEquals(Event.NONE, s(55)); assertEquals(Event.END, s(30))
        assertEquals(100, j.peak); assertEquals(6000L, j.fullS)
    }

    @Test fun memoryFallingFastOrLow() {
        val j = LoadWatch.Judge()
        assertNull(j.memory(900, 0)); assertNull(j.memory(800, 20_000))
        assertEquals(350, j.memory(550, 40_000)) // −350 MB within a minute
        assertNull(j.memory(200, 50_000)) // already told 10 s ago
        assertEquals(0, j.memory(200, 200_000)) // low, a while later
    }
}
