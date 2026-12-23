package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasksTest {
    @Test fun cpuTicks() {
        val c = Tasks.cpu("cpu  100 10 50 800 40 5 5 0 7 0\n")!!
        assertEquals(1010, c.total); assertEquals(840, c.idle)
        assertNull(Tasks.cpu("nothing"))
    }

    @Test fun processes() {
        val stats = "914 (com.waze) S 1 0 0 0 -1 0 0 0 0 0 120 30 0 0 20\n77 (odd) name (x)) R 1 0 0 0 -1 0 0 0 0 0 5 6 0 0 20\nbroken\n"
        val mem = "/proc/914/status:VmRSS:\t  300000 kB\n/proc/914/status:RssAnon:\t  200000 kB\n/proc/914/status:VmSwap:\t    1000 kB\n/proc/77/status:VmRSS:\t 50 kB\n"
        val l = Tasks.procs(stats, mem, "  PID   UID NAME\n  914 10167 com.waze\n   77     0 odd\n  999 10001 gone.already\n")
        assertEquals(listOf("com.waze", "odd"), l.map { it.name })
        assertEquals(150, l[0].ticks); assertEquals(201_000, l[0].kb); assertEquals(10167, l[0].uid)
        assertEquals(11, l[1].ticks); assertEquals(50, l[1].kb) // an old kernel without RssAnon
    }

    @Test fun onlyOrdinaryAppsAreStopped() {
        assertTrue(Tasks.mayStop("com.waze", 10167, false))
        assertFalse(Tasks.mayStop("com.android.systemui", 1000, false)); assertFalse(Tasks.mayStop("com.android.phone", 1001, false))
        assertFalse(Tasks.mayStop("com.docunest.dock", 10166, false)); assertFalse(Tasks.mayStop("com.docunest.dock.home", 10168, false))
        assertFalse(Tasks.mayStop("com.android.systemui", 10149, false)); assertFalse(Tasks.mayStop("com.wits.ksw", 10050, false)); assertFalse(Tasks.mayStop("com.some.service", 10051, true))
        assertFalse(Tasks.mayStop("com.waze; reboot", 10167, false)); assertFalse(Tasks.mayStop("waze", 10167, false)); assertFalse(Tasks.mayStop("a.b", 99042, false))
    }
}
