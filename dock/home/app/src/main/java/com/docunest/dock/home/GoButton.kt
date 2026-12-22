package com.docunest.dock.home

/**
 * Finds Waze's big blue button ("Go now", "Start") in a picture of its window. After Car home sent a destination, Waze
 * shows the trip and waits for that button; the owner wants the drive to start by itself (2026-12-22). Android 10 shows
 * accessibility services nothing of a second display, so it's found by its colour and shape. Pure, tested.
 */
object GoButton {
    /** A picture, not one flat colour: at least 1 in 200 of the pixels looked at differs clearly from the first. */
    fun drawn(px: IntArray): Boolean {
        if (px.isEmpty()) return false
        val step = maxOf(1, px.size / 4000); val a = px[0]; var other = 0; var all = 0
        for (i in px.indices step step) {
            val b = px[i]; all++
            if (Math.abs((a shr 16 and 255) - (b shr 16 and 255)) + Math.abs((a shr 8 and 255) - (b shr 8 and 255)) + Math.abs((a and 255) - (b and 255)) > 40) other++
        }
        return other * 200 >= all
    }

    private fun blue(c: Int) = (c shr 16 and 255) < 45 && (c shr 8 and 255) in 125..180 && (c and 255) > 225

    class Box(val l: Int, val t: Int, val r: Int, val b: Int) { val x get() = (l + r) / 2; val y get() = (t + b) / 2 }

    /** [px]: the picture row by row. [dp]: pixels per dp. The lowest filled blue pill 34–72 dp high and at least 100 dp wide. */
    fun find(px: IntArray, w: Int, h: Int, dp: Float): Box? {
        val gap = (26 * dp).toInt(); val need = (100 * dp).toInt()
        var out: Box? = null; var cur: Box? = null
        for (y in 0..h) {
            var l = -1; var r = -1
            if (y < h) {
                var s = -1; var e = -1; var n = 0
                for (x in 0..w) {
                    val on = x < w && blue(px[y * w + x])
                    if (on) { if (s < 0) { s = x; n = 0 }; e = x; n++ }
                    // White letters interrupt the blue: small gaps count as one stretch, if it's mostly blue.
                    if (s >= 0 && (x == w || x - e > gap)) { if (e - s > r - l && e - s >= need && n > (e - s) * 0.5) { l = s; r = e }; s = -1 }
                }
            }
            val c = cur
            cur = if (l < 0) null else if (c != null && kotlin.math.abs(c.x - (l + r) / 2) < 14 * dp) Box(minOf(c.l, l), c.t, maxOf(c.r, r), y) else Box(l, y, r, y)
            if (c != null && cur?.t != c.t && (c.b - c.t) >= 34 * dp && (c.b - c.t) <= 72 * dp) out = c
        }
        return out
    }
}
