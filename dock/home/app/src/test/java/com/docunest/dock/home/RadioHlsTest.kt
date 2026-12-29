package com.docunest.dock.home

import com.docunest.dock.home.radio.*
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Test

class RadioHlsTest {
    // LRT's real lists, 2026-12-23.
    private val video = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-STREAM-INF:PROGRAM-ID=1,BANDWIDTH=3667191,RESOLUTION=1280x720,FRAME-RATE=25.000\nstream02/streamPlaylist.m3u8\n"
    private val audio = "#EXTM3U\r\n#ENCODER:StreamS\r\n#EXT-X-VERSION:6\r\n#EXT-X-STREAM-INF:BANDWIDTH=326000,CODECS=\"mp4a.40.2\"\r\n320k/lrt_opus.m3u8\r\n"
    private fun pieces(vararg n: Int) = "#EXTM3U\r\n#EXT-X-MEDIA-SEQUENCE:${n.first()}\r\n#EXT-X-TARGETDURATION:1\r\n" + n.joinToString("") { "#EXTINF:0.5,\r\np-$it.aac\r\n" }

    @Test fun `LRT plays its sound, not its video`() {
        assertEquals("https://stream-live.lrt.lt/radio_opus/lrt_opus.m3u8", Hls.audioOnly("https://stream-live.lrt.lt/opus/master.m3u8"))
        assertEquals("https://x/master.m3u8", Hls.audioOnly("https://x/master.m3u8"))
        val c = Hls.parse(audio, "https://h/radio_opus/lrt_opus.m3u8") as Hls.Playlist.Choose
        assertEquals("https://h/radio_opus/320k/lrt_opus.m3u8", c.url); assertEquals(326, c.kbps)
        assertThrows(Unplayable::class.java) { Hls.parse(video, "https://h/a.m3u8") }
        assertThrows(Unplayable::class.java) { Hls.parse("#EXTM3U\n#EXTINF:4,\na.ts\n", "https://h/a.m3u8") }
    }

    @Test fun `the next pieces`() {
        val l = (Hls.parse(pieces(7, 8, 9, 10, 11), "https://h/x/a.m3u8") as Hls.Playlist.Pieces).list
        assertEquals("https://h/x/p-7.aac", l[0].url)
        fun n(last: Long) = Hls.next(l, last).map { it.seq }
        assertEquals(listOf(9L, 10L, 11L), n(-1)); assertEquals(listOf(11L), n(10)); assertEquals(emptyList<Long>(), n(11))
        assertEquals("started over", listOf(9L, 10L, 11L), n(5000)); assertEquals("a gap", 5, n(3).size)
    }

    private fun tag(title: String): ByteArray {
        val t = byteArrayOf(3) + title.toByteArray(); val f = "TIT2".toByteArray() + byteArrayOf(0, 0, 0, t.size.toByte(), 0, 0) + t
        return "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, f.size.toByte()) + f
    }

    @Test fun `tags are taken out, song titles read`() {
        val got = ArrayList<String>(); val s = ByteArrayInputStream(tag("LRT OPUS") + tag("Solo Ansamblis - Rožės") + ByteArray(50) { 9 })
        val first = Hls.skipTags(s) { got += it }
        assertEquals(listOf("Solo Ansamblis - Rožės"), got); assertEquals(50, first.size + s.readBytes().size); assertEquals(9, first[0].toInt())
    }

    private fun play(handler: (String, Int) -> Pair<Int, ByteArray>, path: String, ms: Long, cut: String? = null): Triple<ByteArray, List<String>, List<String>> {
        val srv = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1")); val hits = HashMap<String, Int>()
        Thread {
            while (!srv.isClosed) runCatching {
                srv.accept().use { c ->
                    val r = c.getInputStream().bufferedReader(); val p = r.readLine().split(' ')[1]
                    while (!r.readLine().isNullOrEmpty()) Unit
                    val n = hits.merge(p, 1, Int::plus)!!; val (code, body) = handler(p, n); val o = c.getOutputStream()
                    o.write("HTTP/1.1 $code X\r\nContent-Type: ${if (p.endsWith("m3u8")) "application/vnd.apple.mpegurl" else "audio/aac"}\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    o.write(body, 0, if (p == cut && n == 1) body.size / 2 else body.size); o.flush()
                }
            }
        }.apply { isDaemon = true; start() }
        val b = Buffer(1 shl 20); val why = CopyOnWriteArrayList<String>(); val never = CopyOnWriteArrayList<String>()
        val r = LiveReader("http://127.0.0.1:${srv.localPort}$path", "t", b, {}, { on, w -> if (!on) why += w }, { _, _ -> }, { never += it })
        r.start(); Thread.sleep(ms); r.stop(); srv.close()
        val out = ByteArray(b.written.toInt()); val at = longArrayOf(0); var n = 0
        while (n < out.size) { val c = ByteArray(4096); val k = b.read(at, c, 10); if (k <= 0) break; c.copyInto(out, n, 0, k); n += k }
        return Triple(out, why, never)
    }
    private fun sound(n: Int) = ByteArray(3000) { n.toByte() }

    @Test fun `pieces join up without a gap or a repeat, also when the connection breaks in the first one`() {
        val h = { p: String, n: Int -> 200 to when { p.endsWith("a.m3u8") -> pieces(*(1..(4 + minOf(n, 5))).toList().toIntArray()).toByteArray(); else -> { val i = p.filter { it.isDigit() }.toInt(); tag("LRT") + sound(i) } } }
        val (out, _, never) = play(h, "/a.m3u8", 3500, cut = "/p-3.aac")
        assertTrue(never.isEmpty()); assertTrue("${out.size}", out.size >= 5 * 3000)
        val runs = ArrayList<Pair<Int, Int>>(); out.forEach { v -> if (runs.lastOrNull()?.first == v.toInt()) runs[runs.size - 1] = v.toInt() to runs.last().second + 1 else runs += v.toInt() to 1 }
        assertEquals("starts 3 behind, each once and whole", (3 until 3 + runs.size).map { it to 3000 }, runs)
    }

    @Test fun `a video station is given up at once, a silent one is not hammered`() {
        val (out, _, never) = play({ _, _ -> 200 to video.toByteArray() }, "/v.m3u8", 700)
        assertEquals(0, out.size); assertEquals(listOf("This station only sends video"), never)
        var asked = 0
        play({ _, _ -> asked++; 200 to ByteArray(400) }, "/s.mp3", 3500)
        assertTrue("asked $asked times", asked in 2..3) // was once a second for ever
    }

    @Test fun `the page says what is going on`() {
        fun s(playing: Boolean = true, offline: Boolean = false, sounding: Boolean = false, bad: String? = null, net: Boolean = true, on: Boolean = false, fails: Int = 0) = RadioStatus.of(playing, offline, sounding, bad, net, on, fails)
        assertEquals(RadioStatus.S.OFF, s(playing = false)); assertEquals(RadioStatus.S.CONNECTING, s()); assertEquals(RadioStatus.S.BUFFERING, s(on = true))
        assertEquals("answering is not yet sound", RadioStatus.S.BUFFERING, s(on = true, fails = 3)); assertEquals(RadioStatus.S.PLAYING, s(sounding = true, net = false))
        assertEquals(RadioStatus.S.NO_INTERNET, s(net = false)); assertEquals(RadioStatus.S.RETRYING, s(fails = 2)); assertEquals(RadioStatus.S.SAVED, s(offline = true, sounding = true))
        assertEquals(RadioStatus.S.UNPLAYABLE, s(playing = false, bad = "x"))
    }

    @Test fun `the steps of a start add up`() {
        var t = 100_000L; val s = StartSteps { t }
        s.step("ignored before a start"); s.start(20_000); s.step("Control"); t += 60_400; s.step("Control"); s.step("Opening Waze"); t += 1_200
        assertEquals(listOf("✓ Screen switched on · 20 s", "✓ Control · 60 s", "… Opening Waze · 1.2 s"), s.lines())
        t += 300; s.end(); t += 9_000; s.step("late")
        assertEquals("82 s = Screen switched on 20 s, Control 60 s, Opening Waze 1.5 s", s.summary()); assertFalse(s.running)
    }

    /** By hand: LIVE_RADIO=<out file> plays the real LRT Opus for 15 s. */
    @Test fun `live LRT`() {
        val f = System.getenv("LIVE_RADIO") ?: return
        val b = Buffer(); val out = java.io.File(f).outputStream(); val says = CopyOnWriteArrayList<String>()
        val r = LiveReader(Hls.audioOnly("https://stream-live.lrt.lt/opus/master.m3u8"), "test", b, {}, { on, w -> says += "$on $w" }, { x, n -> out.write(x, 0, n) }, { says += it })
        r.start(); Thread.sleep(15_000); r.stop(); out.close()
        println("LIVE ${b.written} bytes ${r.contentType} ${r.bitrate} $says")
    }

    @Test fun saysWhyItIsSilent() {
        fun t(s: RadioStatus.S, why: String = "", fails: Int = 1, wait: Long = 0, bad: String? = null) = RadioStatus.text(s, bad, fails, why, wait)
        assertEquals("Connecting…", t(RadioStatus.S.CONNECTING)); assertEquals("Connecting… 5 s", t(RadioStatus.S.CONNECTING, wait = 5))
        assertEquals("The station's link is dead (HTTP 404). Trying again (2)", t(RadioStatus.S.RETRYING, "IOException: HTTP 404", 2))
        assertEquals("The station doesn't answer. Trying again (1)", t(RadioStatus.S.RETRYING, "SocketTimeoutException: timeout"))
        assertTrue("sends no sound yet (12 s)" in t(RadioStatus.S.BUFFERING, wait = 12)); assertTrue(t(RadioStatus.S.NO_INTERNET).startsWith("No internet"))
        assertEquals("Can't play: this station only sends video", t(RadioStatus.S.UNPLAYABLE, bad = "This station only sends video"))
        assertTrue(RadioStatus.dead("IOException: HTTP 404", 3)); assertFalse(RadioStatus.dead("IOException: HTTP 404", 2))
        assertFalse("passes by itself", RadioStatus.dead("IOException: HTTP 429", 9)); assertFalse(RadioStatus.dead("IOException: HTTP 503", 9)); assertFalse(RadioStatus.dead("SocketTimeoutException", 9))
    }
}
