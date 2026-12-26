package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Test

class BootTraceTest {
    @Test fun androidsMilestonesInPlainWords() {
        val ev = "12-26 13:11:12.0  515  515 I boot_progress_start: 6123\n" +
            "12-26 13:11:20.0  900  900 I boot_progress_ams_ready: 15100\n12-26 13:11:21.0 I sf_stop_bootanim: 18050\n"
        assertEquals("kernel ready 3.2 s · Android's core starts 6.1 s · system ready 15.1 s · boot animation off 18.1 s", BootTrace.android(ev, 3_210_000_000))
        assertEquals("no boot milestones in Android's events log", BootTrace.android("", null))
    }
}
