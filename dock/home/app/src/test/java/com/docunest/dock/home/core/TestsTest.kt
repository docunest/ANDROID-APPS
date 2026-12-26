package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TestsTest {
    @Test fun theListInTheAppParses() {
        val defs = Tests.Catalog.parse(File("src/main/assets/tests.json").readText())
        assertTrue(defs.size >= 10)
        assertTrue(defs.any { it.id == "boot" && it.sinceBoot && it.minutes == 0.0 })
        assertTrue(defs.filter { it.active }.all { it.action.isNotBlank() })
        assertEquals(defs.size, defs.map { it.id }.toSet().size)
    }

    @Test fun badEntriesAreSkipped() {
        val defs = Tests.Catalog.parse("""{"tests":[{"id":"Bad Id"},{"id":"ok","minutes":99,"every":0},{"id":"ok"}]}""")
        assertEquals(1, defs.size)
        assertEquals(30.0, defs[0].minutes, 0.0)
        assertEquals(2, defs[0].every)
        assertTrue(Tests.Catalog.parse("not json").isEmpty())
    }

    @Test fun bundleIsCapped() {
        val b = Tests.bundle("head", listOf("a" to "x".repeat(50_000), "empty" to " ", "b" to "short"), each = 9_000, max = 24_000)
        assertTrue(b.length < 24_100)
        assertTrue(b.contains("chars cut"))
        assertTrue(b.contains("=== b\nshort"))
        assertFalse(b.contains("=== empty"))
    }

    @Test fun screenSideTagsCount() {
        assertTrue(Tests.tagged("RADIO", "x", listOf("RADIO")))
        assertTrue(Tests.tagged("HOME", "RADIO playing LRT", listOf("RADIO")))
        assertTrue(Tests.tagged("HOME", "[12:00:01] RADIO late line", listOf("RADIO")))
        assertFalse(Tests.tagged("HOME", "RADIOS x", listOf("RADIO")))
        assertFalse(Tests.tagged("GPS", "x", listOf("RADIO")))
    }
}
