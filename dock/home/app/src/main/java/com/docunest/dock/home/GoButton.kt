package com.docunest.dock.home

/**
 * Finds Waze's big blue button ("Go now", "Start") in a picture of its window. After Car home sent a destination, Waze
 * shows the trip and waits for that button; the owner wants the drive to start by itself (2026-12-22). Android 10 shows
 * accessibility services nothing of a second display, so it's found by its colour and shape. Pure, tested.
 */
object GoButton {
    /** The middle of the picture (where a map is) is neither black nor Waze's blue logo page (also dimmed); buttons around a black map don't count. */
    fun drawn(px: IntArray, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0 || px.size < w * h) return false
        var black = 0; var all = 0
        for (y in h / 4 until h * 11 / 20 step maxOf(1, h / 60)) for (x in w / 8 until w * 5 / 8 step maxOf(1, w / 60)) {
            val c = px[y * w + x]; all++
            val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            if (r < 14 && g < 14 && b < 14) black++
            else if (b > 60 && r * 100 < b * 35 && g * 100 > b * 65 && g * 100 < b * 95) black++ // #33CCFF
        }
        return all > 0 && black * 10 < all * 4
    }

    /**
     * Press [box] now? It must hold still (same place as the picture before: still sliding in otherwise). The same spot as the last
     * press only after 4 s: the first touch didn't take, or Waze asks a second time at that spot.
     */
    fun pressNow(before: Box?, box: Box?, lastPressed: Box?, sincePressMs: Long): Boolean {
        if (box == null || before == null || Math.abs(before.x - box.x) + Math.abs(before.y - box.y) > 8) return false
        if (lastPressed != null && Math.abs(lastPressed.x - box.x) + Math.abs(lastPressed.y - box.y) <= 8 && sincePressMs < 4_000) return false
        return true
    }

    /** Waze's darker blue, and its newer cyan "Go now" (2026-12-30, seen at the 720 size: about #2CCCFF). */
    private fun blue(c: Int) = (c shr 16 and 255) < 110 && (c shr 8 and 255) in 125..225 && (c and 255) > 225

    class Box(val l: Int, val t: Int, val r: Int, val b: Int) { val x get() = (l + r) / 2; val y get() = (t + b) / 2 }

    /** [px]: the picture row by row. [dp]: pixels per dp. The lowest filled blue pill 28–72 dp high and at least 50 dp wide
     *  (narrow Waze, 2026-12-30: "Go now" is about 70 × 40 dp beside "Stop"). Rows through its white letters aren't blue enough:
     *  up to 14 dp of them inside one pill are skipped over. */
    fun find(px: IntArray, w: Int, h: Int, dp: Float): Box? {
        val gap = (26 * dp).toInt(); val need = (50 * dp).toInt(); val skip = (14 * dp).toInt()
        var out: Box? = null; var cur: Box? = null; var seen = -1
        fun close(c: Box?) { if (c != null && (c.b - c.t) >= 28 * dp && (c.b - c.t) <= 72 * dp) out = c }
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
            if (l < 0) {
                if (c != null && (y - seen > skip || y == h)) { close(c); cur = null }
                continue
            }
            if (c != null && kotlin.math.abs(c.x - (l + r) / 2) < 14 * dp) cur = Box(minOf(c.l, l), c.t, maxOf(c.r, r), y)
            else { close(c); cur = Box(l, y, r, y) }
            seen = y
        }
        close(cur)
        return out
    }
}
