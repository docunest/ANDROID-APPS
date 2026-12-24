package com.docunest.dock.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeWindowTest {
    @Test fun onlyYouTube() {
        assertTrue(YouTubeWindow.has("https://m.youtube.com/watch?v=Ig0XZFK8d2c&list=RD|x"))
        assertTrue(YouTubeWindow.has("https://youtube.com/"))
        assertFalse(YouTubeWindow.has("https://notyoutube.com/"))
        assertFalse(YouTubeWindow.has("https://example.com/?u=https://m.youtube.com/"))
        assertFalse(YouTubeWindow.has(null)); assertFalse(YouTubeWindow.has("about:blank"))
    }
}
