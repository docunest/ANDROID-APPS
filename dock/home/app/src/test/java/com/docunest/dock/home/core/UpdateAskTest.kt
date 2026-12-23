package com.docunest.dock.home.core

import org.junit.Assert.*
import org.junit.Test

class UpdateAskTest {
    private val now = 1_798_000_000_000L; private val min = 60_000L

    @Test fun `later waits half an hour, skip waits for the next version`() {
        assertTrue(UpdateAsk.due(78, 0, 0, 0, now))
        assertFalse(UpdateAsk.due(78, 0, 78, now - 29 * min, now)); assertTrue(UpdateAsk.due(78, 0, 78, now - 30 * min, now))
        assertTrue("a newer one doesn't wait for the old one's later", UpdateAsk.due(79, 0, 78, now - min, now))
        assertFalse(UpdateAsk.due(78, 78, 0, 0, now)); assertTrue(UpdateAsk.due(79, 78, 0, 0, now))
        assertTrue("clock back in 2023", UpdateAsk.due(78, 0, 78, now, now - 3 * 365 * 24 * 60 * min))
    }

    @Test fun `adbd becoming root is waited for, also when its answer is cut off`() {
        assertTrue(AdbShell.restarts("restarting adbd as root"))
        assertTrue(AdbShell.restarts("connection dropped (EOFException)")) // car, 2026-12-23
        assertFalse(AdbShell.restarts("adbd cannot run as root in production builds")); assertFalse(AdbShell.restarts("adbd is already running as root"))
        assertTrue(AdbShell.retryAfterMs(20_000) <= 1_000); assertEquals(60_000L, AdbShell.retryAfterMs(10 * min))
    }
}
