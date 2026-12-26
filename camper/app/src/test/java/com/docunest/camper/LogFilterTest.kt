package com.docunest.camper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogFilterTest {
    private fun line(s: Long, level: String, tag: String, msg: String, tid: Int = 20) = "        $s.123  1000    $tid $level $tag  : $msg"
    private val f = LogFilter(listOf("supersecretkey", "short"))
    private fun kept(raw: String) = f.accept(raw)!!.second

    @Test fun parsesAndKeepsOwnLines() {
        assertEquals(1766750000123L to listOf(LogLine(1766750000123L, "I", "Camper", "ac <- off: x")), f.accept(line(1766750000, "I", "Camper", "ac <- off: x")))
        assertNull(f.accept("--------- beginning of main"))
    }

    @Test fun librariesOnlyFromWarningsUp() {
        assertTrue(kept(line(1, "I", "Adreno", "hello")).isEmpty())
        assertEquals(1, kept(line(1, "W", "Adreno", "hello")).size)
        assertEquals(1, kept(line(1, "I", "chromium", "[INFO:CONSOLE(8)] \"oops\"")).size)
    }

    @Test fun repeatedErrorAndItsStackAreCountedNotStored() {
        assertEquals(1, kept(line(1000, "W", "Camper", "floor poll")).size)
        assertEquals(1, kept(line(1000, "W", "Camper", "\tat a.b.C(D.kt:1)")).size)
        for (i in 1..3) {
            assertTrue(kept(line(1000 + i * 30L, "W", "Camper", "floor poll")).isEmpty())
            assertTrue(kept(line(1000 + i * 30L, "W", "Camper", "\tat a.b.C(D.kt:1)")).isEmpty())
        }
        assertEquals("(3 more times since the last one) floor poll", kept(line(1700, "W", "Camper", "floor poll")).single().msg)
    }

    @Test fun longStacksAreCutButCrashesAreNot() {
        kept(line(1, "E", "Camper", "boom"))
        assertEquals(12, (1..40).sumOf { kept(line(1, "E", "Camper", "\tat x.Y(Z.kt:$it)")).size })
        kept(line(1, "E", "AndroidRuntime", "FATAL EXCEPTION: main", 30))
        assertEquals(40, (1..40).sumOf { kept(line(1, "E", "AndroidRuntime", "\tat x.Y(Z.kt:$it)", 30)).size })
    }

    @Test fun noKeysAndNoNeighboursBluetooth() {
        assertEquals("token *** short", f.clean("token supersecretkey short"))
        assertEquals("heater scan: no name match; saw 2 devices", f.clean("heater scan: no name match; saw 2 devices: Ona's iPhone, TV"))
    }

    @Test fun configKeysAreSecretButSettingsAreNot() {
        val c = Config(mapOf("VICTRON_MPPT" to "F0:93:00:00:00:01, 0123456789abcdef0123456789abcdef", "CAMPER_REMOTE_TOKEN" to "tok12345", "CAMPER_REMOTE_URL" to "https://x"))
        assertEquals(setOf("F0:93:00:00:00:01", "0123456789abcdef0123456789abcdef", "tok12345"), c.secrets().toSet())
    }
}
