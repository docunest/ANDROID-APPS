package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YtLinkTest {
    private val id = "Ig0XZFK8d2c"

    @Test fun everyFormOfAVideoLink() {
        listOf("https://m.youtube.com/watch?v=$id", "https://www.youtube.com/watch?app=desktop&v=$id#x", "https://youtu.be/$id?si=abc", "https://youtube.com/shorts/$id",
            "https://www.youtube.com/live/$id?feature=share", "https://www.youtube.com/embed/$id", "https://music.youtube.com/watch?v=$id", "http://www.youtube-nocookie.com/embed/$id")
            .forEach { assertEquals(it, YtLink(id, null, 0), YtLink.parse(it)) }
    }

    @Test fun listAndStart() {
        assertEquals(YtLink(id, "PL1234567890", 90), YtLink.parse("https://youtu.be/$id?list=PL1234567890&t=90s"))
        assertEquals(YtLink(null, "PL1234567890", 0), YtLink.parse("https://m.youtube.com/playlist?list=PL1234567890"))
        assertEquals(3723, YtLink.seconds("1h2m3s")); assertEquals(0, YtLink.seconds("soon")); assertEquals(0, YtLink.seconds("99999999999"))
    }

    @Test fun pagesToLookAroundIn() {
        listOf(null, "", "https://m.youtube.com/", "https://m.youtube.com/results?search_query=$id", "https://m.youtube.com/@channel", "https://accounts.google.com/watch?v=$id",
            "https://notyoutube.com/watch?v=$id", "https://m.youtube.com/watch?v=');alert(1)", "https://evil.example/youtube.com/watch?v=$id").forEach { assertNull(it, YtLink.parse(it)) }
    }
}
