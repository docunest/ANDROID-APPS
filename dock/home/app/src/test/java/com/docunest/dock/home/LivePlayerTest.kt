package com.docunest.dock.home

import com.docunest.dock.home.radio.*
import org.junit.Assert.*
import org.junit.Test

class LivePlayerTest {
    private fun mp3(kbpsIndex: Int = 9, fill: Int = 0) = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), (kbpsIndex shl 4 or 4).toByte(), 0).let { h ->
        ByteArray(FrameHead.at(h + ByteArray(3), 0)!!.size) { if (it < 4) h[it] else fill.toByte() }
    }
    private fun adts(size: Int) = ByteArray(size).also {
        it[0] = 0xFF.toByte(); it[1] = 0xF1.toByte(); it[2] = (1 shl 6 or (6 shl 2)).toByte() // LC, 24 kHz (HE-AAC's core)
        it[3] = (2 shl 6 or (size shr 11)).toByte(); it[4] = (size shr 3).toByte(); it[5] = (size and 7 shl 5 or 0x1F).toByte(); it[6] = 0xFC.toByte()
    }
    private fun Buffer.put(b: ByteArray) = write(b, b.size)

    @Test fun readsHeaders() {
        val m = FrameHead.at(mp3(), 0)!!
        assertEquals(listOf(384, 48000, 2, 1152), listOf(m.size, m.rate, m.channels, m.samples)); assertFalse(m.aac)
        val a = FrameHead.at(adts(371), 0)!!
        assertEquals(listOf(371, 24000, 2, 1024), listOf(a.size, a.rate, a.channels, a.samples)); assertTrue(a.aac)
        assertNull(FrameHead.at("<html>!".toByteArray(), 0))
    }

    @Test fun findsFramesInTheMiddleAndAfterABreak() {
        val b = Buffer(1 shl 20)
        b.put(byteArrayOf(1, 2, 0xFF.toByte(), 0xFB.toByte(), 0x94.toByte(), 9, 9)) // half a frame that looks like one
        repeat(3) { b.put(mp3(fill = it)) }
        b.put(ByteArray(50) { 7 }) // the connection broke here
        repeat(3) { b.put(mp3(fill = 10 + it)) }
        val r = FrameReader(b, 0); val got = generateSequence { r.next(20) }.map { it[100].toInt() }.toList()
        // The last one of a new start waits for the frame after it.
        assertEquals(listOf(0, 1, 2, 10, 11, 12), got)
        assertEquals(128, r.kbps); assertEquals(0, r.aheadMs())
        assertFalse(r.ended); b.close(); assertNull(r.next(20)); assertTrue(r.ended)
    }

    @Test fun knowsHowMuchIsWaitingAndGivesUpOnOtherFormats() {
        val b = Buffer(1 shl 20); repeat(101) { b.put(adts(371)) }
        val r = FrameReader(b, 0); assertNotNull(r.next(20))
        assertEquals(4266.0, r.aheadMs().toDouble(), 60.0) // 100 frames of 1024 at 24 kHz
        val o = Buffer(1 shl 20); o.put(ByteArray(100_000) { (it * 31).toByte() })
        val x = FrameReader(o, 0); assertNull(x.next(20)); assertTrue(x.lost > 96 * 1024)
    }

    /** Haze Pub Radio (Ogg), 2026-12-23: 8 s until Android's player got it. */
    @Test fun anOggStreamIsKnownAtOnce() {
        val b = Buffer(1 shl 20); b.put(ByteArray(300) { 7 }); b.put("OggS".toByteArray() + ByteArray(60))
        val r = FrameReader(b, 0); assertNull(r.next(20)); assertTrue(r.ogg)
    }

    private fun st(url: String, codec: String, br: Int) = Station.fromJson(org.json.JSONObject().put("id", url).put("name", "Power Hit Radio LT").put("url", url).put("cc", "LT").put("codec", codec).put("br", br))

    /** The car's case: 192 kbit/s MP3 listed without a bit rate, next to an 89 kbit/s AAC without one. */
    @Test fun unlistedRateInTheUrlWins() {
        val mp3 = st("https://ice.leviracloud.eu/phr192-mp3", "MP3", 0); val aac = st("https://n02a-eu.rcs.revma.com/f31w7e0fveuvv", "AAC", 0)
        listOf(listOf(mp3, aac), listOf(aac, mp3)).forEach { l -> Quality.upgradeStreams(l).forEach { assertEquals(mp3.url, it.url) } }
        assertEquals(192, Quality.rate(mp3)); assertEquals(0, Quality.rate(aac))
    }

    @Test fun levels() {
        assertEquals(1f, LivePlayer.loudness(0, false, false), 0.001f)
        assertEquals(0.398f, LivePlayer.loudness(-8, false, false), 0.001f)
        assertTrue(LivePlayer.loudness(-8, false, true) < 0.32f) // under Waze's voice (-10 dB)
        assertTrue(LivePlayer.loudness(-8, true, true) < LivePlayer.loudness(-8, false, true))
    }
}
