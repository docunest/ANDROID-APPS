package com.docunest.dock.home.core

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class OwnAppsTest {
    private fun rel(tag: String, asset: String) = """{"tag_name":"$tag","published_at":"2026-12-22T04:15:00Z","assets":[{"name":"$asset","browser_download_url":"https://x/$tag","size":7}]}"""

    @Test fun `each app finds its own newest release`() {
        val a = JSONArray("[" + listOf(rel("dock-v9", "dock.apk"), rel("dock-home-v66", "dock-home.apk"), rel("dock-home-v7", "dock-home.apk"), rel("dock-restart-v2", "dock-restart.apk"), rel("dock-home-v99", "other.apk")).joinToString() + "]")
        assertEquals(listOf(66, 9, 2), OwnApps.ALL.map { OwnApps.newest(it, a)!!.build })
        assertEquals(7L, OwnApps.newest(OwnApps.ALL[0], a)!!.size)
        assertNull(OwnApps.newest(OwnApps.ALL[0], JSONArray("[]")))
    }

    @Test fun `an opened frozen app freezes again only when nobody uses it`() {
        val min = 60_000L
        assertFalse(Freezer.again(listOf(0), 10 * min, 60 * min))        // on screen
        assertFalse(Freezer.again(listOf(200, 900), 10 * min, 60 * min)) // plays in the background
        assertTrue(Freezer.again(listOf(905), 10 * min, 60 * min)); assertTrue(Freezer.again(emptyList(), 10 * min, 60 * min))
        assertFalse(Freezer.again(emptyList(), 1 * min, 60 * min))       // still starting
        assertTrue(Freezer.again(listOf(200), 500 * min, 2 * min))       // started by itself with the unit
    }
}
