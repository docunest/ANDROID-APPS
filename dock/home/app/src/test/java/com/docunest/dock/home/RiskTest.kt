package com.docunest.dock.home

import com.docunest.dock.home.Risk.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class RiskTest {
    private val m = 1 / 111_320.0
    private fun way(vararg p: Pair<Double, Double>) = ExploreRule.Way(DoubleArray(p.size) { 40.0 + p[it].first * m }, DoubleArray(p.size) { -3.0 + p[it].second * m / cos(Math.toRadians(40.0)) })
    private val rig = Rig(2.7, 2.3, 12.0, 3.5)
    private fun risks(w: ExploreRule.Way, tag: String = "highway=tertiary", elev: (Int) -> Double = { 0.0 }, junctions: Set<Int> = emptySet(), limits: List<Limits.Hit> = emptyList()) =
        RiskRule.of(w, List(w.size) { tag }, DoubleArray(w.size) { elev(it) }, junctions, rig, limits)
    /** 200 m north, a half circle of [r] metres, 200 m back. */
    private fun hairpin(r: Double) = way(*(listOf(0.0 to 0.0) + (0..8).map { val a = Math.PI * it / 8; 200 + r * sin(a) to r - r * cos(a) } + listOf(0.0 to 2 * r)).toTypedArray())

    @Test fun hairpinsByTheirRadius() {
        assertTrue(risks(hairpin(6.0)).single().let { it.red && it.kind == Kind.CORNER && it.fromM in 185.0..205.0 })
        assertFalse(risks(hairpin(12.0)).single().red)
        assertTrue(risks(hairpin(30.0)).isEmpty())
        assertTrue(risks(hairpin(12.0), "highway=tertiary junction=roundabout").isEmpty())
    }

    @Test fun anOrdinaryTurnIsNone() {
        val w = way(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0)
        assertTrue(risks(w, junctions = setOf(1)).isEmpty())
        val back = way(0.0 to 0.0, 200.0 to 0.0, 0.0 to 40.0)
        assertEquals("Sharp turn", risks(back, junctions = setOf(1)).single().words); assertTrue(risks(back, junctions = setOf(1)).single().red)
    }

    @Test fun hills() {
        val w = way(*(0..20).map { it * 50.0 to 0.0 }.toTypedArray())
        assertTrue(risks(w, elev = { it * 4.0 }).isEmpty()) // 8 %
        val r = risks(w, elev = { it * 6.0 }).single(); assertEquals("Steep climb 12%", r.words); assertFalse(r.red); assertEquals(1000.0, r.toM - r.fromM, 5.0)
        assertTrue(risks(w, elev = { it * -8.0 }).single().let { it.red && it.words == "Steep descent 16%" })
        assertTrue(risks(w, "highway=motorway", { it * 8.0 }).isEmpty())
        assertTrue(risks(w, elev = { if (it == 10) 9.0 else 0.0 }).isEmpty()) // one uneven point
    }

    @Test fun roads() {
        val w = way(0.0 to 0.0, 100.0 to 0.0, 200.0 to 0.0)
        assertEquals("One lane for both ways", risks(w, "highway=unclassified lanes=1").single().words)
        assertTrue(risks(w, "highway=unclassified lanes=1 oneway=yes").isEmpty())
        assertTrue(risks(w, "highway=track surface=gravel").single().red)
        assertTrue(risks(w, "").isEmpty())
    }

    @Test fun limitsOnTheRoadAndNotAcross() {
        // On the route from 100 to 220 m; a road crossing it at 300 m; joined half way.
        fun line(kind: String, vararg p: Pair<Double, Double>): String { var a = 0; var b = 0; return kind + p.joinToString("") { (n, e) -> val la = Math.round((40 + n * m) * 1e5).toInt(); val ln = Math.round((-3 + e * m / cos(Math.toRadians(40.0))) * 1e5).toInt(); val s = " ${la - a} ${ln - b}"; a = la; b = ln; s } }
        val l = Limits(sequenceOf(line("h2.5", 100.0 to 0.0, 160.0 to 0.0, 220.0 to 0.0), line("h2", 300.0 to -40.0, 300.0 to 0.0, 300.0 to 40.0), line("w3.5", 950.0 to 0.0, 1000.0 to 0.0, 1050.0 to 0.0)))
        assertEquals(3, l.size)
        val w = way(0.0 to 0.0, 1000.0 to 0.0)
        val hits = l.on(w); assertEquals(listOf(2.5, 3.5), hits.map { it.value }.sorted())
        val r = risks(w, limits = hits).single(); assertEquals("Height limit 2.5 m", r.words); assertTrue(r.red); assertEquals(100.0, r.fromM, 3.0); assertEquals(220.0, r.toM, 3.0)
    }

    @Test fun aLimitInPiecesIsOne() {
        val w = way(0.0 to 0.0, 1000.0 to 0.0); val h = listOf(Limits.Hit('h', 2.5, 100.0, 200.0), Limits.Hit('h', 2.5, 200.0, 300.0), Limits.Hit('b', 2.0, 100.0, 300.0), Limits.Hit('h', 2.5, 700.0, 720.0))
        assertEquals(listOf("Height limit 2.5 m", "Width limit 2.0 m", "Height limit 2.5 m"), risks(w, limits = h).map { it.words })
    }

    @Test fun theWayAroundHasToBeWorthIt() {
        val limit = listOf(Risk(Kind.LIMIT, true, 0.0, 50.0, "Height limit 2.5 m")); val corner = listOf(Risk(Kind.CORNER, true, 0.0, 30.0, "Hairpin"))
        assertTrue(RiskRule.better(emptyList(), 1500.0, corner, 1000.0, 1000.0)); assertFalse(RiskRule.better(emptyList(), 2500.0, corner, 1000.0, 1000.0))
        assertTrue(RiskRule.better(corner, 4000.0, limit, 1000.0, 1000.0)); assertFalse(RiskRule.better(corner, 900.0, emptyList(), 1000.0, 1000.0))
    }
}
