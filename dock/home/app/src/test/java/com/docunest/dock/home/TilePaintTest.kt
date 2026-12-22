package com.docunest.dock.home

import org.junit.Assert.*
import org.junit.Test

class TilePaintTest {
    private fun line(v: Int) = (v / 255.0).let { if (it <= .03928) it / 12.92 else Math.pow((it + .055) / 1.055, 2.4) }
    private fun lum(c: Int) = .2126 * line(c shr 16 and 255) + .7152 * line(c shr 8 and 255) + .0722 * line(c and 255)
    private fun contrast(a: Int, b: Int) = (maxOf(lum(a), lum(b)) + .05) / (minOf(lum(a), lum(b)) + .05)

    @Test fun `letters and borders stand out from the ground`() {
        val land = TilePaint.color(0xF2EFE9)
        assertTrue(contrast(TilePaint.color(0x222222), land) > 4.0)   // city names
        assertTrue(contrast(TilePaint.color(0x8D618B), land) > 2.6)   // country borders
        assertTrue(contrast(TilePaint.color(0xAAD3DF), land) < 1.6)   // the sea stays ground
        assertTrue(lum(land) < lum(TilePaint.color(0x8D618B)))        // dark map, light ink
    }

    @Test fun `every look has more contrast than the old one`() {
        val old = contrast(TilePaint.color(0x222222, TilePaint.Style.SOFT), TilePaint.color(0xF2EFE9, TilePaint.Style.SOFT))
        for (s in TilePaint.Style.values()) if (s != TilePaint.Style.SOFT) assertTrue(s.name, contrast(TilePaint.color(0x222222, s), TilePaint.color(0xF2EFE9, s)) > old * 1.5)
    }

    private fun chunk(name: String, data: ByteArray): ByteArray {
        val b = java.nio.ByteBuffer.allocate(12 + data.size).putInt(data.size).put(name.toByteArray()).put(data)
        return b.putInt(java.util.zip.CRC32().apply { update(name.toByteArray()); update(data) }.value.toInt()).array()
    }
    private fun png(type: Int, pal: ByteArray) = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10) + chunk("IHDR", byteArrayOf(0, 0, 1, 0, 0, 0, 1, 0, 8, type.toByte(), 0, 0, 0)) + chunk("PLTE", pal) + chunk("IDAT", byteArrayOf(1, 2, 3))

    @Test fun `only the colour table is rewritten, with its checksum`() {
        val pal = byteArrayOf(0xF2.toByte(), 0xEF.toByte(), 0xE9.toByte(), 0x22, 0x22, 0x22)
        val want = intArrayOf(0xF2EFE9, 0x222222).map { TilePaint.color(it) }.flatMap { listOf((it shr 16).toByte(), (it shr 8).toByte(), it.toByte()) }.toByteArray()
        assertArrayEquals(png(3, want), TilePaint.palette(png(3, pal)))
        assertNull(TilePaint.palette(png(2, pal))); assertNull(TilePaint.palette(ByteArray(40)))
    }
}
