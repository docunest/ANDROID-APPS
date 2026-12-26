package com.docunest.dock.home

import com.docunest.dock.home.BackupOffer.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    private val m = 1 / 111_320.0
    /** 1 km north, 500 m east, then south for 1 km on a road 20 m from nothing. East metres are at 40° N. */
    private fun pt(n: Double, e: Double) = 40.0 + n * m to -3.0 + e * m / Math.cos(Math.toRadians(40.0))
    private fun route(vararg p: Pair<Double, Double>, turns: List<Guide.Turn>) = Guide.Route(DoubleArray(p.size) { p[it].first }, DoubleArray(p.size) { p[it].second }, 200.0, turns)
    private val r = route(pt(0.0, 0.0), pt(1000.0, 0.0), pt(1000.0, 500.0), pt(0.0, 500.0), turns = listOf(Guide.Turn(1, 5, 0), Guide.Turn(2, 13, 2), Guide.Turn(3, 100, 0)))
    private fun Guide.at(n: Double, e: Double, b: Double, s: Int, kmh: Double = 50.0) = pt(n, e).let { fix(it.first, it.second, 5.0, kmh, b, s * 1000L) }

    @Test fun turnsComeAndAreSaidTwice() {
        val g = Guide(r); val said = ArrayList<String>()
        var n = g.at(0.0, 5.0, 0.0, 0); assertEquals(5, n.turn!!.cmd); assertEquals(1000.0, n.turnM, 5.0); assertEquals(2500.0, n.leftM, 10.0)
        for (i in 1..70) { n = g.at(minOf(i * 14.0, 1000.0), if (i > 71) 10.0 else 3.0, 0.0, i); n.say?.let { said += it } }
        assertEquals(listOf("In 500 metres, turn right", "Turn right"), said)
        n = g.at(1000.0, 60.0, 90.0, 80); assertEquals(13, n.turn!!.cmd); assertEquals(440.0, n.turnM, 6.0)
        assertEquals("At the roundabout take the second exit", Guide.words(n.turn!!))
    }

    @Test fun leavingTheRouteAndComingBack() {
        val g = Guide(r); g.at(300.0, 0.0, 0.0, 0)
        assertFalse(g.at(400.0, 120.0, 90.0, 1).off); assertFalse(g.at(400.0, 160.0, 90.0, 4).off); assertTrue(g.at(400.0, 200.0, 90.0, 7).off)
        assertFalse(g.at(500.0, 2.0, 0.0, 9).off)
        assertFalse(Guide(r).let { it.at(400.0, 200.0, 0.0, 0, 2.0); it.at(400.0, 200.0, 0.0, 20, 2.0) }.off) // parked beside it
    }

    @Test fun aLoopDoesntJumpAhead() {
        // North, a square around the block, and north again over the same crossing.
        val l = Guide(route(pt(0.0, 0.0), pt(200.0, 0.0), pt(200.0, 80.0), pt(120.0, 80.0), pt(120.0, 0.0), pt(100.0, -100.0), turns = listOf(Guide.Turn(1, 5, 0))))
        l.at(80.0, 0.0, 0.0, 0, 20.0)
        assertEquals(118.0, l.at(118.0, 0.0, 0.0, 4, 20.0).alongM, 4.0) // not 460, where the loop crosses here
    }

    @Test fun courseFromMoving() {
        val c = Course(); fun at(n: Double, e: Double) = pt(n, e).let { c.fix(it.first, it.second) }
        assertNull(at(0.0, 0.0)); assertNull(at(3.0, 0.0)) // jitter while parked
        assertEquals(90.0, at(0.0, 20.0)!!, 1.0); assertEquals(180.0, at(-20.0, 20.0)!!, 1.0); assertEquals(180.0, at(-22.0, 23.0)!!, 1.0)
        assertNull(at(5000.0, 0.0))
    }

    @Test fun arrives() {
        val g = Guide(r); g.at(1000.0, 480.0, 90.0, 0)
        for (i in 1..60) g.at(1000.0 - i * 15, 500.0, 180.0, i)
        val n = g.at(20.0, 500.0, 180.0, 70); assertTrue(n.arrived); assertEquals("You have arrived", n.say); assertNull(g.at(10.0, 500.0, 180.0, 71).say)
    }

    @Test fun offersOnlyAsk() {
        val o = BackupOffer(); fun t(s: Int) = s * 1000L
        assertEquals(Ask.NONE, o.tick(false, false, t(0))) // no internet, nobody wants to go anywhere
        o.chosen("a", t(1)); assertEquals(Ask.BACKUP, o.tick(false, false, t(2)))
        assertEquals(Ask.NONE, o.tick(false, false, t(2), wazeGuiding = true)) // Waze has its route already: no question
        o.refuse(); assertEquals(Ask.NONE, o.tick(false, false, t(3)))
        o.chosen("b", t(4)); assertEquals(Ask.BACKUP, o.tick(false, false, t(5)))
        o.started(); assertEquals(Ask.NONE, o.tick(false, true, t(6)))
        assertEquals(Ask.NONE, o.tick(true, true, t(10))); assertEquals(Ask.NONE, o.tick(true, true, t(25))) // may be a blip
        assertEquals(Ask.WAZE, o.tick(true, true, t(31)))
        o.stay(); assertEquals(Ask.NONE, o.tick(true, true, t(60)))
        o.tick(false, true, t(70)); o.tick(true, true, t(80)); assertEquals(Ask.WAZE, o.tick(true, true, t(101))) // asked again after the next outage
        val w = BackupOffer(); w.chosen("c", t(0)); assertEquals(Ask.NONE, w.tick(true, false, t(1))) // Waze can do it
    }
}
