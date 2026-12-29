package com.docunest.dock.home.core.car

import org.junit.Assert.*
import org.junit.Test

class RoadSimTest {
    private val solo = RoadSim(1900.0, false); private val tow = RoadSim(3300.0, true)
    private fun flat(km: Double, lim: Double = 130.0) = listOf(RoadSim.Piece(km, lim))
    private fun RoadSim.at(v: Double, r: List<RoadSim.Piece>) = drive(r) { v }

    @Test fun `faster costs more and saves the right time`() {
        val a = solo.at(80.0, flat(100.0)); val b = solo.at(90.0, flat(100.0)); val t = tow.at(90.0, flat(100.0))
        assertEquals(75.0, a.min, 0.3); assertEquals(66.7, b.min, 0.3)
        assertTrue(a.litres in 3.0..6.0); assertTrue(b.litres > a.litres + 0.2); assertTrue(t.litres > b.litres * 1.7)
        println("SIM 100 km flat: " + listOf(80, 90, 100, 110, 120).joinToString { v -> "$v %.1f/%.1f".format(solo.at(v.toDouble(), flat(100.0)).litres, tow.at(v.toDouble(), flat(100.0)).litres) })
    }

    @Test fun `nothing is saved where the road is slow`() {
        val a = solo.at(80.0, flat(50.0, 60.0)); val b = solo.at(110.0, flat(50.0, 60.0))
        assertEquals(a.min, b.min, 0.01); assertEquals(a.litres, b.litres, 0.001)
    }

    @Test fun `hills up 80 down 100 against steady 90`() {
        for (s in listOf(solo, tow)) for (g in listOf(0.02, 0.04, 0.06)) {
            val r = (1..5).flatMap { listOf(RoadSim.Piece(5.0, 130.0, g), RoadSim.Piece(5.0, 130.0, -g)) }
            val even = s.at(90.0, r); val mix = s.drive(r) { if (it.grade > 0) 80.0 else 100.0 }; val other = s.drive(r) { if (it.grade > 0) 100.0 else 80.0 }
            println("SIM hill %.0f %% %s: steady %.1f min %.2f l · 80 up 100 down %.1f min %.2f l · 100 up 80 down %.1f min %.2f l".format(g * 100, if (s === solo) "solo" else "tow", even.min, even.litres, mix.min, mix.litres, other.min, other.litres))
            assertTrue(mix.min > even.min - 0.2)
        }
    }

    @Test fun `changing speed costs more than one speed in between`() {
        val r = (1..10).flatMap { listOf(RoadSim.Piece(2.0, 120.0), RoadSim.Piece(2.0, 80.0)) }
        for (s in listOf(solo, tow)) {
            val f = s.at(120.0, r); val g = s.drive(r, gentle = true) { 120.0 }; val low = s.at(80.0, r)
            val same = s.at(f.kmh, listOf(RoadSim.Piece(40.0, 130.0)))
            println("SIM 120/80 every 2 km, 40 km: follow %.1f min %.2f l · gentle %.1f %.2f · steady 80 %.1f %.2f · steady %.0f %.2f".format(f.min, f.litres, g.min, g.litres, low.min, low.litres, f.kmh, same.litres))
            assertTrue(f.litres > same.litres); assertTrue(g.litres < f.litres); assertTrue(low.litres < f.litres && low.min > f.min)
        }
    }

    @Test fun `road joins speeds and heights`() {
        val r = RoadSim.road(listOf(10.0 to 50.0, 20.0 to 100.0), listOf(0.0 to 100.0, 15.0 to 400.0, 30.0 to 100.0), 5.0)
        assertEquals(25.0, r.sumOf { it.km }, 1e-6); assertEquals(listOf(5.0, 5.0, 15.0), r.map { Math.round(it.km * 1e6) / 1e6 })
        assertEquals(0.02, r[1].grade, 1e-9); assertEquals(-0.02, r[2].grade, 1e-9); assertEquals(50.0, r[0].limit, 0.0); assertEquals(122.0, r[1].limit, 1e-9)
    }

    @Test fun `closing time decides`() {
        fun rows(vararg m: Double?) = m.mapIndexed { i, x -> SpeedChoice.Row(80 + i * 10, 120.0 - i * 10, 8.0 + i, x) }
        assertNull("no deadline: the owner decides", SpeedChoice.pick(rows(null, null, null)))
        assertEquals("plenty of time at every speed: the slowest", 80, SpeedChoice.pick(rows(90.0, 100.0, 110.0))!!.kmh)
        assertEquals("80 leaves only 10 min", 100, SpeedChoice.pick(rows(10.0, 20.0, 31.0))!!.kmh)
        assertEquals("nobody makes it comfortably", 100, SpeedChoice.pick(rows(-5.0, 5.0, 15.0))!!.kmh)
        assertEquals("closed anyway: don't hurry", 80, SpeedChoice.pick(rows(-30.0, -20.0, -10.0))!!.kmh)
        assertEquals(6.0, SpeedChoice.litresPerHour(rows(null, null)[0], rows(null, null)[1])!!, 1e-9)
    }
}
