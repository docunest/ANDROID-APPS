package com.docunest.dock.home

import org.junit.Assert.*
import org.junit.Test

class GoButtonTest {
    private val w = 700; private val h = 460
    private fun page(draw: (IntArray, (Int, Int, Int, Int, Int) -> Unit) -> Unit) = IntArray(w * h) { 0xFFFFFFFF.toInt() }.also { px ->
        draw(px) { l, t, r, b, c -> for (y in t until b) for (x in l until r) px[y * w + x] = c } }
    private val blue = 0xFF0099FF.toInt()

    @Test fun findsTheStartButton() {
        val px = page { _, box ->
            box(0, 100, 700, 112, blue)                     // a route line across the map
            box(500, 40, 590, 68, blue)                     // the small "Car info" pill
            box(250, 380, 680, 428, blue); for (k in 0..4) box(430 + k * 14, 396, 438 + k * 14, 412, -1) // the button and its white letters
        }
        val b = GoButton.find(px, w, h, 1f)!!
        assertTrue(b.x in 455..475 && b.y in 400..408)
    }

    @Test fun nothingWithoutOne() {
        assertNull(GoButton.find(page { _, box -> box(0, 100, 700, 112, blue); box(500, 40, 590, 68, blue) }, w, h, 1f))
        assertNull(GoButton.find(page { _, box -> box(0, 0, 700, 460, blue) }, w, h, 1f)) // all blue is no button
    }

    @org.junit.Test fun `a black map with buttons around it isn't a picture yet`() {
        val w = 587; val h = 459; val px = IntArray(w * h) { 0xFF000000.toInt() }
        org.junit.Assert.assertFalse(GoButton.drawn(px, w, h))
        org.junit.Assert.assertFalse(GoButton.drawn(IntArray(0), 0, 0))
        for (y in h * 6 / 10 until h) for (x in 0 until w) px[y * w + x] = 0xFF2A2F36.toInt() // Waze's search sheet
        org.junit.Assert.assertFalse(GoButton.drawn(px, w, h))
        for (y in 0 until h * 6 / 10) for (x in 0 until w) px[y * w + x] = 0xFF1E2A3C.toInt() // its night map
        org.junit.Assert.assertTrue(GoButton.drawn(px, w, h))
    }

    @org.junit.Test fun `Waze's logo page isn't the map, a day map with sea is`() {
        val w = 300; val h = 460
        fun flat(c: Long) = IntArray(w * h) { c.toInt() }
        org.junit.Assert.assertFalse(GoButton.drawn(flat(0xFF33CCFF), w, h))
        org.junit.Assert.assertFalse("dimmed", GoButton.drawn(flat(0xFF195E75), w, h))
        org.junit.Assert.assertTrue("sea", GoButton.drawn(flat(0xFFAADAFF), w, h))
        org.junit.Assert.assertTrue("night", GoButton.drawn(flat(0xFF1E2A3C), w, h))
    }

    @Test fun pressesWhenStillAndNotTheSameSpotAgainAtOnce() {
        val a = GoButton.Box(100, 500, 400, 560); val moved = GoButton.Box(100, 540, 400, 600)
        assertFalse(GoButton.pressNow(null, a, null, 0)) // first sight
        assertFalse(GoButton.pressNow(moved, a, null, 0)) // still sliding in
        assertTrue(GoButton.pressNow(a, a, null, 0))
        assertFalse(GoButton.pressNow(a, a, a, 1_500)) // just pressed there
        assertTrue(GoButton.pressNow(a, a, a, 4_500)) // Waze asks again at the same spot
        assertTrue(GoButton.pressNow(moved, moved, a, 500)) // the second question, elsewhere
    }

    /** Like the car's picture (2026-12-30, Waze 720 wide): a cyan "Go now" pill, 71 × 39, with dark letters across its middle
     *  rows, beside a red "Stop", on a dark trip card. Drawn here: the real picture shows where the car was going. */
    @Test fun findsTheNarrowCyanGoNow() {
        val w = 480; val h = 460; val px = IntArray(w * h) { 0xFF2A2E33.toInt() }
        fun pill(l: Int, t: Int, r: Int, b: Int, c: Int) {
            val rad = (b - t) / 2.0
            for (y in t until b) for (x in l until r) {
                val cx = if (x < l + rad) l + rad else if (x > r - rad) r - rad else x.toDouble(); val dy = y - (t + rad); val dx = x - cx
                if (dx * dx + dy * dy <= rad * rad) px[y * w + x] = c
            }
        }
        pill(292, 412, 388, 451, 0xFFFF8A8A.toInt())
        pill(404, 412, 476, 451, 0xFF2CCCFF.toInt())
        // The letters: dark strokes over rows 429..438.
        for (y in 429..438) for (x in 414..466) if ((x / 3) % 2 == 0) px[y * w + x] = 0xFF22587E.toInt()
        val b = GoButton.find(px, w, h, 1f)!!
        org.junit.Assert.assertTrue("x ${b.x}", b.x in 405..475)
        org.junit.Assert.assertTrue("y ${b.y}", b.y in 412..451)
    }
}
