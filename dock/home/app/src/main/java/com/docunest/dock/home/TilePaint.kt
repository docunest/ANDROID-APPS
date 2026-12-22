package com.docunest.dock.home

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.roundToInt

/**
 * The dark map: OpenStreetMap's light tiles in Car home's colours. OSM tiles are PNGs with a colour table, so only that
 * table is rewritten (well under a millisecond, the picture isn't unpacked). It used to be six CSS filters on every tile,
 * worked out by the graphics chip again for each picture on screen. Lettering and borders are lifted above the ground
 * (owner, 2026-12-22: "about 30% more contrast for country and city labels and outlines").
 */
object TilePaint {
    private fun sat(s: Double) = arrayOf(
        doubleArrayOf(.213 + .787 * s, .715 - .715 * s, .072 - .072 * s),
        doubleArrayOf(.213 - .213 * s, .715 + .285 * s, .072 - .072 * s),
        doubleArrayOf(.213 - .213 * s, .715 - .715 * s, .072 + .928 * s))
    private val SAT = sat(0.6)
    private val HUE = sat(-1.0) // hue-rotate(180deg) is the same table with cos = -1
    private fun mul(m: Array<DoubleArray>, c: DoubleArray) = DoubleArray(3) { (m[it][0] * c[0] + m[it][1] * c[1] + m[it][2] * c[2]).coerceIn(0.0, 1.0) }

    /** What the ground (OSM's near-white land) comes out as, and how far above it lettering begins. */
    private const val GROUND = 0.42
    private const val LIFT = 1.3

    /** 0xRRGGBB → 0xRRGGBB. */
    fun color(rgb: Int): Int {
        var c = DoubleArray(3) { ((rgb shr (16 - 8 * it)) and 255) / 255.0 * .55 }
        c = mul(HUE, mul(SAT, c))
        c = DoubleArray(3) { (((1 - c[it]) * .9 - .5) * .9 + .5).coerceIn(0.0, 1.0) }
        val lum = .2126 * c[0] + .7152 * c[1] + .0722 * c[2]
        val t = ((lum - GROUND - .10) / .08).coerceIn(0.0, 1.0) // 0 = ground (land, sea, woods), 1 = lettering, borders
        var out = 0
        for (v in c) out = (out shl 8) or (((v - .02) * (1 - t) + (GROUND + (v - GROUND) * LIFT) * t).coerceIn(0.0, 1.0) * 255).roundToInt()
        return out
    }

    /** The recoloured tile, or null when it has no colour table ([pixels] then). */
    fun palette(png: ByteArray): ByteArray? {
        if (png.size < 33 || png[25].toInt() != 3) return null
        val out = png.copyOf(); var p = 8
        while (p + 12 <= out.size) {
            val len = int(out, p); if (len < 0 || p + 12 + len > out.size) return null
            if (String(out, p + 4, 4, Charsets.US_ASCII) == "PLTE") {
                for (i in p + 8 until p + 8 + len - 2 step 3) {
                    val c = color(((out[i].toInt() and 255) shl 16) or ((out[i + 1].toInt() and 255) shl 8) or (out[i + 2].toInt() and 255))
                    out[i] = (c shr 16).toByte(); out[i + 1] = (c shr 8).toByte(); out[i + 2] = c.toByte()
                }
                val crc = CRC32().apply { update(out, p + 4, len + 4) }.value.toInt()
                for (k in 0..3) out[p + 8 + len + k] = (crc shr (24 - 8 * k)).toByte()
                return out
            }
            p += 12 + len
        }
        return null
    }
    private fun int(b: ByteArray, p: Int) = (0..3).fold(0) { a, k -> (a shl 8) or (b[p + k].toInt() and 255) }

    /** Tiles without a table (drawn from the offline map): pixel by pixel, each colour worked out once. */
    private fun pixels(png: ByteArray): ByteArray? {
        val b = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val seen = HashMap<Int, Int>()
        for (i in px.indices) px[i] = (px[i] and (0xFF shl 24)) or seen.getOrPut(px[i] and 0xFFFFFF) { color(px[i] and 0xFFFFFF) }
        val o = android.graphics.Bitmap.createBitmap(px, b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream(32_000).also { o.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    fun dark(png: ByteArray): ByteArray = palette(png) ?: runCatching { pixels(png) }.getOrNull() ?: png
}
