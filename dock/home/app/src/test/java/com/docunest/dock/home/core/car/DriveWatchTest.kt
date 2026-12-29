package com.docunest.dock.home.core.car

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DriveWatchTest {
    private fun run(s: Sway, kmh: Double = 90.0, secs: Double = 12.0, yaw: (Double) -> Double): Boolean {
        var hit = false; var t = 0L
        while (t < secs * 1000) { s.feed(1_000_000 + t, yaw(t / 1000.0), kmh); hit = hit || s.alert(1_000_000 + t); t += 100 }
        return hit
    }

    @Test fun `caravan sway, not bends or lane changes`() {
        assertTrue("0.6 Hz, 5 °/s side to side", run(Sway()) { 2.5 * sin(2 * PI * 0.6 * it) })
        assertTrue("also in a bend", run(Sway()) { 4 + 2.5 * sin(2 * PI * 0.6 * it) })
        assertFalse("small wobble", run(Sway()) { 0.8 * sin(2 * PI * 0.6 * it) })
        assertFalse("lane change", run(Sway()) { if (it in 3.0..6.0) 3 * sin(2 * PI * (it - 3) / 3) else 0.0 })
        assertFalse("two lane changes", run(Sway(), secs = 20.0) { when (it) { in 3.0..6.0 -> 3 * sin(2 * PI * (it - 3) / 3); in 9.0..12.0 -> -3 * sin(2 * PI * (it - 9) / 3); else -> 0.0 } })
        assertFalse("winding road, 8 s a bend", run(Sway(), secs = 60.0) { 8 * sin(2 * PI * it / 16) })
        assertFalse("slow", run(Sway(), 40.0) { 2.5 * sin(2 * PI * 0.6 * it) })
        assertFalse("sensor noise", run(Sway(), secs = 60.0) { 0.4 * sin(it * 97) + 0.3 * sin(it * 31) })
    }

    @Test fun `one wheel slips, bends don't count`() {
        val s = Slip()
        for (t in 0..20) s.feed(t * 100L, listOf(50.0, 47.0, 50.1, 47.1)); assertFalse(s.now(2_000)); assertEquals(0, s.count)
        s.feed(2_100, listOf(20.0, 20.0, 31.0, 20.0)); assertFalse("one odd message", s.now(2_100))
        for (t in 22..25) s.feed(t * 100L, listOf(20.0, 20.0, 31.0, 20.0)); assertTrue(s.now(2_500)); assertEquals(1, s.count); assertFalse(s.now(9_000))
    }

    @Test fun `caravan seen in the fuel`() {
        val t = TowDetect(); assertNull(t.towing)
        repeat(300) { t.step(1.0, 90.0, 9.5, 4.1) }; assertEquals(true, t.towing)
        repeat(1500) { t.step(1.0, 90.0, 4.3, 4.1) }; assertEquals(false, t.towing)
        val u = TowDetect(); repeat(100) { u.pull(50.0, 0.6, 0.0, 3300 * (1.05 * 0.6 + 9.81 * 0.011) * 50 / 3.6 / 1000 + 0.72 * Math.pow(50 / 3.6, 3.0) / 1000) }
        assertEquals(3300.0, u.massKg!!, 60.0)
    }

    @Test fun `heat on a climb`() {
        val h = HeatTrend(); for (i in 0..40) h.feed(i * 5_000L, 90 + i * 0.35, 105.0); assertEquals("Coolant", h.soon()!!.first); assertTrue(h.soon()!!.second in 1..4)
        val c = HeatTrend(); for (i in 0..40) c.feed(i * 5_000L, 60 + i * 0.5, 60 + i * 0.5); assertNull("just warming up", c.soon())
        val f = HeatTrend(); for (i in 0..40) f.feed(i * 5_000L, 104.0, 118.0); assertNull("hot but steady", f.soon())
    }

    @Test fun `timer`() {
        val s = Sprint(); var t = 0L
        fun go(from: Double, to: Double, per: Double) { var v = from; while (if (per > 0) v < to else v > to) { s.feed(t, v); t += 100; v += per / 10 }; s.feed(t, to); t += 100 }
        repeat(5) { s.feed(t, 0.0); t += 100 }
        go(0.0, 125.0, 10.0)
        assertEquals(10.0, s.last["0-100"]!!, 0.25); assertEquals(5.0, s.last["0-50"]!!, 0.25); assertEquals(4.0, s.last["80-120"]!!, 0.15)
        go(125.0, 0.0, -32.4) // 9 m/s²
        assertEquals(42.9, s.last["100-0"]!!, 1.5)
        val b = Sprint(s.saved()); assertEquals(s.best["0-100"]!!, b.best["0-100"]!!, 1e-9)
        // Lifting off half-way isn't a run.
        val l = Sprint(); t = 0; for (v in listOf(0, 0, 5, 30, 60, 50, 55, 80, 101)) { l.feed(t, v.toDouble()); t += 1000 }; assertNull(l.last["0-100"])
    }

    @Test fun `dashboard messages`() {
        assertEquals(DashWarning.W(0x0E, true), DashWarning.read(intArrayOf(0x40, 0x0E, 0, 0x29, 255, 255, 255, 255)))
        assertEquals(DashWarning.W(0x11, false), DashWarning.read(intArrayOf(0x40, 0x11, 0, 0x28, 255, 255, 255, 255)))
        assertNull(DashWarning.read(intArrayOf(0x0C, 0x33, 0, 0x33, 0x10, 1, 0, 0)))
    }

    @Test fun `drive report`() {
        val t = TripLog(); var at = 1_798_570_000_000L; var h = 100.0
        fun drive(s: Int) { repeat(s) { h += 0.1; t.step(at, 1.0, 0.025, 90.0, 5.4, h, 90.0, 95.0 , 80.0, "Eco Pro", false)?.let { x -> done += TripLog.report(x, 1.5) }; at += 1000 } }
        done.clear(); drive(1000); at += 5 * 60_000; drive(1000); assertTrue("a coffee stop is the same drive", done.isEmpty())
        val u = TripLog(t.saved()); assertEquals(50.0, u.now()!!.getDouble("km"), 0.01)
        at += 60 * 60_000; drive(10); val r = done.single()
        assertEquals(3.0, r.getDouble("l"), 0.01); assertEquals(6.0, r.getDouble("per100"), 0.05); assertEquals(4.5, r.getDouble("eur"), 0.02); assertEquals(200.0, r.getDouble("up"), 10.0); assertEquals("Eco Pro", r.getString("mode")); assertEquals(80.0, r.getDouble("score"), 0.1)
    }
    @Test fun `range from the last kilometres`() {
        val r = RangeLeft(); assertNull(r.left(30.0)); repeat(60) { r.step(1.0, 0.07, false) }; assertEquals(371.0, r.left(30.0)!!, 2.0)
        repeat(20) { r.step(1.0, 0.13, true) }; assertEquals("hooked up: only the towing counts", 200.0, r.left(30.0)!!, 2.0); assertEquals(0.0, r.left(3.0)!!, 0.0)
    }

    @Test fun `phones hear about parking, locking and driving on`() {
        assertEquals(Locks.State("locked", emptyList()), Locks.read(intArrayOf(0x82, 0)))
        assertEquals(Locks.State("unlocked", listOf("both front doors", "rear door")), Locks.read(intArrayOf(0x81, 0x15)))
        val r = ParkedRule(); val u = Locks.State("unlocked", emptyList()); val l = Locks.State("locked", emptyList()); val out = ArrayList<String>()
        fun s(from: Int, to: Int, engine: Boolean, v: Double, k: Locks.State?) { for (i in from until to) r.step(i * 1000L, engine, v, k)?.let { out += "$i ${it.name}" } }
        s(0, 5, false, 0.0, u); assertTrue("the unit starts in a parked car", out.isEmpty())
        s(5, 20, true, 0.0, u); s(20, 60, true, 50.0, u); s(60, 80, false, 0.0, u); s(80, 81, false, 0.0, Locks.State("partly", emptyList())); s(81, 100, false, 0.0, l); s(100, 130, true, 30.0, u)
        assertEquals(listOf("20 DRIVING", "63 PARKED", "83 PARKED", "100 DRIVING"), out)
    }

    @Test fun `score tells brisk from calm`() {
        val calm = DriveScore(); val brisk = DriveScore()
        for (i in 0 until 1200) { calm.step(1.0, 90.0, if (i % 60 < 5) 0.8 else 0.0, 1900.0, false, 0.8); brisk.step(1.0, 60.0, if (i % 150 < 3) 2.4 else if (i % 150 in 70..72) -2.4 else 0.0, 2300.0, false, if (i % 100 < 4) 3.0 else 0.0) }
        assertEquals(100.0, calm.trip!!, 0.1); assertTrue("${brisk.trip}", brisk.trip!! in 40.0..85.0)
    }

    @Test fun `replay rows keep the place`() {
        val r = CarHistory.Row(1000, 50.0, 1800.0, 20.0, 4.0, 90.0, 92.0, true, 97.0, "Comfort", 0.07, 22.0, 39.47012, -0.37654, 24.0, 0.31)
        val b = CarHistory.parse(CarHistory.line(r))!!; assertEquals(39.47012, b.lat, 1e-9); assertEquals(-0.37654, b.lng, 1e-9); assertEquals(0.31, b.g, 1e-9)
        assertTrue(CarHistory.parse(CarHistory.line(r.copy(lat = Double.NaN)))!!.lat.isNaN())
        val a = CarHistory.replay((0 until 4000).map { r.copy(at = it * 5000L, g = if (it == 7) 0.9 else 0.1) } + r.copy(lat = Double.NaN)); assertTrue(a.length() in 1000..1500)
        assertEquals("a short jolt isn't averaged away", 90, (0 until a.length()).maxOf { a.getJSONArray(it).getInt(6) }); assertEquals(39470120, a.getJSONArray(0).getInt(1))
    }

    private val done = ArrayList<org.json.JSONObject>()
}
