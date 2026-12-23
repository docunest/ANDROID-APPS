package com.docunest.dock.home.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CoreTest {
    /** The very command that runs as root on the unit, on two folders here. */
    @Test fun movesDocksThings() {
        val d = File(System.getProperty("java.io.tmpdir"), "coretest${System.nanoTime()}"); val a = File(d, "dock"); val b = File(d, "home")
        fun put(f: String, t: String) = File(f).apply { parentFile!!.mkdirs(); writeText(t) }
        put("$a/shared_prefs/dock.xml", "D"); put("$a/shared_prefs/offline.xml", "O"); put("$a/shared_prefs/osmdroid.xml", "no")
        put("$a/files/trip.json", "dock trip"); put("$a/files/offline/es.db", "places"); put("$a/files/adb/adbkey", "key")
        put("$b/shared_prefs/home.xml", "H"); put("$b/files/trip.json", "home trip")
        try {
            val p = ProcessBuilder("sh", "-c", Core.moveScript("$a", "$b")).redirectErrorStream(true).start(); val out = p.inputStream.bufferedReader().readText()
            assertTrue(out, out.trim().endsWith("MOVED"))
            assertEquals("D", File("$b/shared_prefs/core_dock.xml").readText()); assertEquals("O", File("$b/shared_prefs/core_offline.xml").readText())
            assertFalse(File("$b/shared_prefs/core_osmdroid.xml").exists()); assertEquals("H", File("$b/shared_prefs/home.xml").readText())
            assertEquals("dock trip", File("$b/files/core/trip.json").readText()); assertEquals("home trip", File("$b/files/trip.json").readText())
            assertEquals("places", File("$b/files/core/offline/es.db").readText()); assertEquals("key", File("$b/files/core/adb/adbkey").readText())
            assertEquals("D", File("$a/shared_prefs/dock.xml").readText()) // Dock keeps its own: it's the backup
        } finally { d.deleteRecursively() }
    }
}
