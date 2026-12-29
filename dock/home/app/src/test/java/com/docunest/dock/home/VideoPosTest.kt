package com.docunest.dock.home

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VideoPosTest {
    private fun VideoPos.of(key: String) = JSONObject(toString()).optJSONObject(key)

    @Test fun remembersWhereItStopped() {
        val p = VideoPos(null)
        assertFalse("only just started", p.at("aaaaaaaaaaa", null, 4, 600, 1)); assertTrue(p.at("aaaaaaaaaaa", null, 100, 600, 1))
        assertEquals(100, p.of("aaaaaaaaaaa")!!.getInt("t"))
        assertFalse("begun again by mistake: the old place stays", p.at("aaaaaaaaaaa", null, 3, 600, 2)); assertEquals(100, p.of("aaaaaaaaaaa")!!.getInt("t"))
        assertFalse("live", p.at("bbbbbbbbbbb", null, 100, 0, 3))
        assertEquals(100, VideoPos(p.toString()).of("aaaaaaaaaaa")!!.getInt("t")); assertEquals("{}", VideoPos("broken").toString())
        assertTrue("watched to the end", p.at("aaaaaaaaaaa", null, 590, 600, 4)); assertNull(p.of("aaaaaaaaaaa"))
    }

    @Test fun aPlaylistRemembersItsVideo() {
        val p = VideoPos(null)
        p.at("aaaaaaaaaaa", "PL1", 100, 600, 1); assertFalse(p.at("aaaaaaaaaaa", "PL1", 595, 600, 2)); p.at("bbbbbbbbbbb", "PL1", 20, 600, 3)
        assertEquals("bbbbbbbbbbb", p.of("PL1")!!.getString("v")); assertNull(p.of("aaaaaaaaaaa"))
    }

    @Test fun keepsTheNewest() {
        val p = VideoPos(null); for (i in 0..VideoPos.MAX) p.at("v$i", null, 50, 600, i.toLong())
        assertNull(p.of("v0")); assertNotNull(p.of("v1")); assertEquals(VideoPos.MAX, JSONObject(p.toString()).length())
    }
}
