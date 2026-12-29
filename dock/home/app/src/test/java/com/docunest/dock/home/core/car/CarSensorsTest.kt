package com.docunest.dock.home.core.car

import org.junit.Assert.*
import org.junit.Test

/** The bytes are real ones from the drives of 27 to 29 December (positions and odometer changed). */
class CarSensorsTest {
    private fun b(s: String) = s.chunked(2).map { it.toInt(16) }.toIntArray()
    private fun r(id: Int, s: String) = CarSensors.read(id, b(s))

    @Test fun realMessages() {
        assertEquals("OPEN, unlocked", r(0x0EA, "b1ffe7fdffffffff")["doorA"]); assertEquals("shut, locked", r(0x0E2, "f2ffe7fcffffffff")["doorB"])
        assertEquals("16:14", r(0x2F8, "100e141ccfea07f5")["clock"])
        r(0x330, "010000221829ac20").let { assertEquals("34 l", it["tank"]); assertEquals("522 km", it["range"]); assertEquals("1 km", it["odo"]) }
        assertEquals("20.0°", r(0x2E6, "646464ff1f030f28")["set1"]); assertEquals("– · – · – · 118", r(0x36D, "fefdfdfd76fe")["park2"])
        assertEquals("Eco Pro", r(0x3A7, "00f100004711c0")["mode"]); assertEquals("22.0°", r(0x32E, "ffffffa031ffff07")["inside"])
    }

    @Test fun shortOnesDontCrash() { for (id in 0..0x7FF) for (n in 1..8) CarSensors.read(id, IntArray(n) { 0xFF }) }

    @Test fun gearAndForce() {
        assertEquals(8, CarSensors.gear(intArrayOf(0, 0, 0, 0, 0, 0, 0x4C, 0))); assertNull(CarSensors.gear(intArrayOf(0, 0, 0, 0, 0, 0, 2, 0)))
        // -100 forward = braking, +100 sideways = a left bend.
        val f = (-100) and 0xFFF; val s = 100
        val g = CarSensors.force(intArrayOf(0, 0, f and 255, (f shr 8) or ((s and 15) shl 4), s shr 4, 0, 0, 0))!!
        assertEquals(-0.255, g.first, 0.002); assertEquals(0.255, g.second, 0.002)
    }

    @Test fun onlyWhatWasHeardIsListed() {
        val c = CarSensors(); c.feed(0, 0x2CA, intArrayOf(110, 0)); c.feed(0, 0x7FF, intArrayOf(1))
        val j = c.json(100_000); assertEquals(1, j.length())
        val i = j.getJSONObject(0).getJSONArray("items").getJSONObject(0); assertEquals("15.0°", i.getString("v")); assertTrue(i.getBoolean("old"))
    }

    @Test fun fuelCounterLearnsFromTheTank() {
        val c = FuelCounter(); var v = 0; var t = 0L; var learned = false
        fun run(s: Int) = repeat(s) { t += 1000; v = (v + 1000) and 0xFFFF; c.feed(t, intArrayOf(v and 255, v shr 8)) }
        run(5); assertNull(c.lph(t))
        for (l in 40 downTo 34) { learned = c.gauge(l) || learned; run(1000) }
        assertTrue(learned); assertEquals(0.001, c.mlPerStep!!, 0.00001); assertEquals(3.6, c.lph(t)!!, 0.05)
        assertNull(c.lph(t + 5_000))
    }

    @Test fun aRefuelOrSilenceTeachesNothing() {
        val c = FuelCounter(); c.feed(0, intArrayOf(0, 0)); c.gauge(30); c.gauge(29); c.gauge(50); c.feed(1000, intArrayOf(9, 0))
        for (l in 49 downTo 46) assertFalse(c.gauge(l))
        assertNull(c.mlPerStep)
    }
}

class ReverseBoxTest {
    private fun speed(v: Int) = "19-00-00-00-00-00-00-%02X-%02X-00-00-00-00-00-00".format(v shr 8, v and 255)

    @Test fun keepsWhatWasBeforeAndAfter() {
        val b = ReverseBox()
        b.message(1_000, "A1", "too old"); b.message(30_000, "A1", "1D-before"); b.message(35_000, "11", "03-01"); b.message(36_000, "A1", "1D-during")
        b.message(40_000, "11", "03-00"); assertNull(b.done(50_000)); b.message(55_000, "A1", "1D-after")
        val s = b.done(60_001)!!; assertFalse(s.contains("too old")); listOf("before", "during", "after", "11,03-00").forEach { assertTrue(it, s.contains(it)) }
        assertNull(b.done(70_000))
    }

    @Test fun stuckOnlyWhenReallyDriving() {
        val b = ReverseBox(); b.message(0, "11", "03-01")
        repeat(20) { assertFalse(b.message(1000L + it, "A1", speed(8))) }
        repeat(3) { assertFalse(b.message(2000L + it, "A1", speed(25))) }
        assertTrue(b.message(2003, "A1", speed(25))); assertFalse(b.message(2004, "A1", speed(25)))
        b.message(3000, "11", "03-00"); assertFalse(b.stuck)
        repeat(9) { assertFalse(b.message(4000L + it, "A1", speed(90))) }
    }
}
