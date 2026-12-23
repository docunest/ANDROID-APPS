package com.docunest.dock.home

import org.junit.Assert.*
import org.junit.Test

class CarTestTest {
    private fun words(s: String): String {
        val u = s.map { it.code } + List(2 - s.length % 2) { 0 }
        val w = listOf(0, s.length) + u.chunked(2).map { it[0] or (it[1] shl 16) }
        return "Result: Parcel(\n" + w.chunked(4).mapIndexed { i, l -> "  0x%08x: ".format(i * 16) + l.joinToString(" ") { "%08x".format(it) } + " '................'" }.joinToString("\n") + ")\n"
    }

    /** Replies copied from the car (2026-12-23). */
    @Test fun readsReplies() {
        assertEquals(1, CarTest.int("Result: Parcel(00000000 00000001   '........')"))
        assertEquals(40, CarTest.int("Result: Parcel(00000000 00000028   '....(...')"))
        assertNull(CarTest.int("Result: Parcel(Error: 0xffffffffffffffb6 \"Not a data message\")"))
        assertEquals("com.waze", CarTest.string("Result: Parcel(\n  0x00000000: 00000000 00000008 006f0063 002e006d '........c.o.m...'\n  0x00000010: 00610077 0065007a 00000000          'w.a.z.e.....    ')"))
    }

    @Test fun readsEverythingAndListsChanges() {
        fun out(door: Int, speed: Int) = "i lastMode Result: Parcel(00000000 00000000   '........')\ni mcu_volume_level Result: Parcel(Error: 0xffb6 \"x\")\nb btSwitch Result: Parcel(00000000 00000001   '........')\n" +
            "s EQ_mode Result: Parcel(00000000 00000004   '........')\nmcuJson\n" + words("""{"acData":{"mode":0},"carData":{"carDoor":$door,"speed":$speed,"airTemperature":19.5},"mediaData":{"disc":{"min":0},"type":0}}""")
        val a = CarTest.values(out(0, 50)); val b = CarTest.values(out(16, 60))
        assertEquals(mapOf("lastMode" to "0", "btSwitch" to "yes", "set.EQ_mode" to "4", "carDoor" to "0", "speed" to "50", "airTemperature" to "19.5", "ac.mode" to "0", "bmwMedia.type" to "0"), a)
        assertEquals(listOf("carDoor: 0 → 16"), CarTest.changes(a, b)); assertTrue(CarTest.changes(emptyMap(), b).isEmpty())
        assertTrue(CarTest.values("").isEmpty())
    }

    @Test fun whatHidesOurScreenComesBack() {
        assertTrue(CarTest.hidesUs(604, "6")); assertTrue(CarTest.hidesUs(601, "")); assertTrue(CarTest.hidesUs(113, "")); assertFalse(CarTest.hidesUs(604, "1")); assertFalse(CarTest.hidesUs(604, "3"))
        assertEquals(MUSIC_COMMAND, CarTest.send(604, "1")); assertEquals(DVR_COMMAND, CarTest.send(609))
    }
}
