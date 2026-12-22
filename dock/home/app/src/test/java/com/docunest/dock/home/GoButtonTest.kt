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

    @org.junit.Test fun `black or one colour isn't a picture yet`() {
        val black = IntArray(587 * 459) { 0xFF000000.toInt() }
        org.junit.Assert.assertFalse(GoButton.drawn(black))
        org.junit.Assert.assertFalse(GoButton.drawn(IntArray(0)))
        for (i in 0 until black.size / 20) black[black.size / 2 + i] = 0xFF33CCFF.toInt()
        org.junit.Assert.assertTrue(GoButton.drawn(black))
    }
}
