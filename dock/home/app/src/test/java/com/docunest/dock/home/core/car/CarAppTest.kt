package com.docunest.dock.home.core.car

import com.docunest.dock.home.core.RouteGeo
import com.docunest.dock.home.core.Upkeep
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarAppTest {
    private fun raw(s: String) = CarCodes.decode(CarCodes.raw(CarCodes.bytes(s)!!)!!)

    // ---- Codes: frames recorded on the car, 2026-12-26 ----
    @Test fun `raw frames of the recording`() {
        assertEquals(850.0, raw("1D-00-00-00-A5-00-00-08-D9-0C-07-78-80-48-0D-F1")["rpm"]!!, 0.1)
        val t = raw("1D-00-00-03-F9-00-00-08-B9-F4-82-2E-6C-64-03-6C")
        assertEquals(60.0, t["coolant"]!!, 0.1); assertEquals(52.0, t["oil"]!!, 0.1)
        assertNull(CarCodes.raw(CarCodes.bytes("1D-00-00-03-F9-00-00-08-B9")!!))
    }

    @Test fun `car GPS both hemispheres, made-up place`() {
        fun le(x: Double) = (x / 90 * (1 shl 30)).toInt().let { v -> (0..3).joinToString("-") { "%02X".format(v shr (8 * it) and 255) } }
        val p = raw("1D-00-00-03-4A-00-00-08-${le(-8.5)}-${le(41.25)}")
        assertEquals(-8.5, p["lng"]!!, 1e-6); assertEquals(41.25, p["lat"]!!, 1e-6)
    }

    @Test fun `controller summary`() {
        val d = CarCodes.drive(CarCodes.bytes("19-02-78-00-46-00-32-00-5A-07-D0-00-27-00-82-00")!!)!!
        assertEquals(CarCodes.Drive(632, 90, 2000, 39, 13.0, 7.0), d)
        assertEquals(-2.5, CarCodes.drive(CarCodes.bytes("19-02-78-00-46-00-32-00-5A-07-D0-00-27-80-19-00")!!)!!.outside, 0.01)
        assertNull("asleep", CarCodes.drive(CarCodes.bytes("19-00-00-00-00-00-00-00-00-00-00-00-00-00-00-00")!!))
        assertEquals(CarCodes.Body(false, true, 'P'), CarCodes.body(CarCodes.bytes("10-08-00")!!))
        assertEquals('R', CarCodes.body(CarCodes.bytes("10-00-06")!!)!!.gear)
    }

    @Test fun `awake modules`() {
        assertEquals("Central gateway", CarCodes.moduleName(CarCodes.awakeModule(0x510)!!))
        assertNull(CarCodes.awakeModule(0x580)); assertNull(CarCodes.awakeModule(0x3F9))
    }

    @Test fun `the recorder's slow playback is never live`() {
        val slow = RawClock(); for (i in 0..20) slow.feed(1000.0 + i * 2, i * 18_000L)
        assertFalse(slow.live(20 * 18_000L))
        val good = RawClock(); for (i in 0..20) good.feed(1000.0 + i, i * 1000L)
        assertTrue(good.live(20_000)); assertFalse("stopped", good.live(60_000))
    }

    // ---- Engine ----
    private val e = EngineModel()
    @Test fun `fuel use is believable`() {
        assertEquals(0.6, e.step(0.0, 850.0, 0.0, 0.0, 1900.0, false).lph, 0.15)
        assertEquals(5.0, e.step(100.0, 2000.0, 0.0, 0.0, 1900.0, false).lph, 1.0)
        assertTrue(e.step(90.0, 2000.0, 0.0, 0.0, 3500.0, true).lph > 7.0)
        assertEquals("downhill, foot off", 0.0, e.step(80.0, 1800.0, 0.0, -0.08, 1900.0, false).lph, 0.0)
        assertTrue(e.step(80.0, 2500.0, 0.0, 0.08, 3500.0, true).loadPct > 60)
        assertEquals(0.0, e.step(0.0, 0.0, 0.0, 0.0, 1900.0, false).lph, 0.0)
    }

    @Test fun `power is the car's own torque`() {
        fun raw(hex: String) = CarCodes.decode(CarCodes.Raw(0x0A5, hex.chunked(2).map { it.toInt(16) }.toIntArray()))
        val idle = raw("1e0b4558842c0cf1"); assertEquals(35.0, idle["torque"]!!, 0.1); assertEquals(779.0, idle["rpm"]!!, 0.1)
        assertEquals("foot off", -33.5, raw("c805bcc77b0816f1")["torque"]!!, 0.1)
        assertEquals(0.0, EngineModel.kw(-33.5, 1410.0), 0.0); assertEquals(0.0, EngineModel.loadPct(-33.5, 1410.0), 0.0)
        assertEquals(EngineModel.MAX_KW, EngineModel.kw(400.0, 3400.0), 0.0); assertEquals(100.0, EngineModel.loadPct(400.0, 2000.0), 0.1)
        assertEquals("100 of 140", 71.4, EngineModel.kw(400.0, 2387.0) / EngineModel.MAX_KW * 100, 0.1)
        assertEquals(0.0, EngineModel.loadPct(0.0, 0.0), 0.0)
    }

    @Test fun `warms up in minutes of driving, slowly at idle, never says too hot from an estimate`() {
        val h = Heat(); h.restore(10.0, 10.0, 0.0, 10.0)
        repeat(3 * 60) { h.step(1.0, true, 5.0, 35.0, 10.0) }; assertFalse(h.ready)
        repeat(17 * 60) { h.step(1.0, true, 5.0, 35.0, 10.0) }; assertTrue(h.ready)
        assertEquals(Heat.Hot.UNKNOWN, h.hot)
        val i = Heat(); i.restore(10.0, 10.0, 0.0, 10.0); repeat(10 * 60) { i.step(1.0, true, 0.6, 10.0, 10.0) }; assertFalse(i.ready)
        h.step(1.0, true, 5.0, 35.0, 10.0, 119.0, 120.0); assertEquals(Heat.Hot.STOP, h.hot)
        h.step(1.0, true, 5.0, 35.0, 10.0, 92.0, 100.0); assertEquals(Heat.Hot.NO, h.hot)
        h.restore(90.0, 95.0, 12 * 3600.0, 10.0); assertEquals(10.0, h.oil, 1.0)
    }

    @Test fun `turbo cools down after a hard climb, not after town`() {
        val h = Heat(); repeat(300) { h.step(1.0, true, 14.0, 85.0, 20.0) }
        val s = h.cooldownS(); assertTrue("$s", s in 50..120)
        repeat(s + 5) { h.step(1.0, true, 0.6, 5.0, 20.0) }; assertEquals(0, h.cooldownS())
        val town = Heat(); repeat(600) { town.step(1.0, true, 3.0, 25.0, 20.0) }; assertEquals(0, town.cooldownS())
    }

    @Test fun `score`() {
        val s = DriveScore(); repeat(600) { s.step(1.0, 80.0, 0.3, 1800.0, false) }; assertEquals(100.0, s.now, 0.1)
        repeat(4) { s.step(1.0, 60.0, -6.0, 1800.0, false) }; assertTrue(s.now < 40)
        repeat(900) { s.step(1.0, 80.0, 0.0, 1800.0, false) }; assertTrue(s.now > 90)
        assertTrue(s.trip!! < 100)
    }

    @Test fun `slope from GPS height`() {
        val m = Motion(); var g = 0.0
        for (i in 0..40) { m.move(25.0); g = m.grade(100 + i * 25 * 0.06 + if (i % 2 == 0) 2 else -2) }
        assertEquals(0.06, g, 0.015)
    }

    // ---- Fuel ----
    private fun RefuelDetector.run(n: Int, fuel: (Int) -> Int, v: Double) = (0 until n).mapNotNull { feed(fuel(it), v) }.lastOrNull()

    @Test fun `refuel with the unit off at the pump`() {
        val a = RefuelDetector(); assertNull(a.run(600, { 20 + it % 3 - 1 }, 90.0)); assertNull(a.run(30, { 20 }, 0.0))
        val b = RefuelDetector(a.keep) // power off, on
        val r = b.run(20, { 52 }, 0.0)!!; assertEquals(32.0, r.litres, 0.6)
        // Driving off for half a minute and stopping again isn't a second refuel.
        assertNull(b.run(30, { 52 }, 40.0)); assertNull(b.run(60, { 52 }, 0.0))
    }

    @Test fun `slosh, a slope and traffic lights aren't refuels`() {
        val a = RefuelDetector()
        repeat(20) { i -> assertNull(a.run(200, { 30 + (it / 5) % 5 - 2 }, 60.0)); assertNull(a.run(40, { 30 + i % 3 }, 0.0)) }
        assertNull("no level known yet", RefuelDetector().run(60, { 40 }, 0.0))
        assertNull("no data", a.run(60, { 0 }, 0.0))
    }

    @Test fun sums() {
        assertEquals(1.6, FuelMath.solve(40.0, null, 64.0, 38.0).price!!, 1e-9)
        assertEquals(40.0, FuelMath.solve(null, 1.6, 64.0, 38.0).litres!!, 1e-9)
        assertEquals(64.0, FuelMath.solve(40.0, 1.6, null, null).total!!, 1e-9)
        FuelMath.solve(null, 1.5, null, 30.0).let { assertEquals(45.0, it.total!!, 1e-9); assertTrue(it.guessed) }
        assertNull(FuelMath.solve(null, 1.5, null, null).total)
    }

    @Test fun `fuel book keeps, grows and answers`() {
        val b = FuelBook(null)
        assertTrue(b.refuel(RefuelDetector.Refuel(10.0, 30.0), "1", 1000, 0.0, null, null))
        assertTrue(b.refuel(RefuelDetector.Refuel(10.0, 50.0), "1", 2000, 0.0, null, null)); assertFalse(b.refuel(RefuelDetector.Refuel(10.0, 50.0), "1", 3000, 0.0, null, null))
        assertEquals(40.0, b.asking()!!.getDouble("gaugeL"), 0.0)
        assertTrue(b.fill(1000, null, 1.5, 60.0)); assertNull(b.asking())
        assertTrue(b.refuel(RefuelDetector.Refuel(15.0, 45.0), "7", 9000, 500.0, null, null))
        val c = FuelBook(b.toString()); assertEquals(7.0, c.find(9000)!!.getDouble("per100"), 1e-9)
        assertTrue(c.answer(9000, "no")); assertEquals(1, c.newestFirst(9).length())
    }

    // ---- Position ----
    private class Sim(val logic: BackupLogic = BackupLogic()) { var t = 100_000L; var real = 0L; var acc = 5f; val seen = mutableListOf<BackupLogic.State>()
        fun run(s: Int, fix: Boolean, car: Boolean = false, can: Boolean = true, err: Double = 20.0) = repeat(s) { t += 1000; if (fix) real = t; seen += logic.tick(t, real, acc, car, can, err) } }

    @Test fun `tunnel - estimate, look for the sky, hand back`() {
        val s = Sim(); s.run(20, true); assertEquals(BackupLogic.State.REAL, s.logic.state)
        s.run(8, false); assertEquals(BackupLogic.State.TUNNEL, s.logic.state)
        s.run(60, false); assertTrue(BackupLogic.State.LOOKING in s.seen)
        while (s.logic.state != BackupLogic.State.LOOKING) s.run(1, false)
        s.run(2, true); assertEquals(BackupLogic.State.REAL, s.logic.state)
    }

    @Test fun `the car's GPS ranks above the estimate, and helps when the unit's is rough`() {
        val s = Sim(); s.run(10, true); s.acc = 90f
        s.run(10, true, car = true); assertEquals(BackupLogic.State.CAR, s.logic.state)
        val r = Sim(); r.run(10, true); r.run(8, false); r.run(1, false, car = true); assertEquals(BackupLogic.State.CAR, r.logic.state)
    }

    @Test fun `a short gap, no direction, and too long`() {
        val s = Sim(); s.run(10, true); s.run(5, false); s.run(1, true); assertFalse(BackupLogic.State.TUNNEL in s.seen)
        s.run(30, false, can = false); assertEquals(BackupLogic.State.REAL, s.logic.state)
        val l = Sim(); l.run(10, true); l.run(10, false); l.run(1, false, err = 700.0); assertEquals(BackupLogic.State.REAL, l.logic.state)
        l.run(60, false); assertEquals("gave up until a real fix", BackupLogic.State.REAL, l.logic.state)
    }

    @Test fun `along a bent route, and straight without one`() {
        val la = doubleArrayOf(40.0, 40.02, 40.02); val ln = doubleArrayOf(-4.0, -4.0, -3.97); val cum = RouteGeo.cumulative(la, ln)
        val r = Reckon(40.01, -4.0, 2.0, 10.0, la, ln, cum); assertTrue(r.onRoute)
        val p = r.move(2112.0) // 1112 m north to the bend, 1000 m east
        assertEquals(40.02, p.lat, 1e-4); assertEquals(0.0, RouteGeo.distM(p.lat, p.lng, 40.02, -4.0 + 1000 / (111_195 * Math.cos(Math.toRadians(40.02)))), 15.0); assertEquals(90.0, p.bearing, 2.0)
        assertFalse("other direction", Reckon(40.01, -4.0, 180.0, 10.0, la, ln, cum).onRoute)
        val f = Reckon(40.0, -4.0, 90.0, 10.0).move(1000.0); assertEquals(1000.0, RouteGeo.distM(40.0, -4.0, f.lat, f.lng), 5.0); assertTrue(f.errorM > 200)
    }

    @Test fun `fuel test - totals, averages, a restart half-way`() {
        var b = BurnTest("Sport", 1, 40.0)
        fun half(from: Int) = repeat(1800) { b.step(1.0, 25.0, 6.0, 30.0, 40.0 - (from + it) / 600, 6.4, 100.0 + from / 18) }
        half(0); b = BurnTest.load(b.save())!!; half(1800)
        val r = b.json(); assertEquals(90.0, r.getDouble("km"), 0.1); assertEquals(60.0, r.getDouble("min"), 0.1); assertEquals(30.0, r.getDouble("load"), 0.1)
        assertEquals(6.0, r.getJSONObject("est").getDouble("litres"), 0.05); assertEquals(100.0, r.getJSONObject("est").getDouble("mlMin"), 1.0)
        assertEquals(5.0, r.getJSONObject("gauge").getDouble("litres"), 0.01); assertTrue(r.getJSONObject("gauge").getBoolean("ok")); assertEquals(100.0, r.getDouble("climb"), 0.1)
        assertTrue(r.getJSONArray("points").length() in 150..401)
        BurnTest("Eco Pro", 1, null).json() // nothing known yet: no crash
    }

    @Test fun `the chosen GPS - only the unit's, or the BMW's without pauses`() {
        val l = BackupLogic(); var t = 100_000L; val seen = mutableSetOf<BackupLogic.State>()
        fun run(s: Int, src: BackupLogic.Source, real: Boolean, car: Boolean) = repeat(s) { t += 1000; seen += l.tick(t, if (real) t else 50_000L, 5f, car, true, 20.0, src) }
        run(60, BackupLogic.Source.KSW, false, true); assertEquals(setOf(BackupLogic.State.REAL), seen)
        run(2, BackupLogic.Source.BMW, true, true); assertEquals("a moment first", BackupLogic.State.REAL, l.state)
        run(3, BackupLogic.Source.BMW, true, true); seen.clear()
        run(300, BackupLogic.Source.BMW, false, true); assertEquals("never pauses", setOf(BackupLogic.State.CAR), seen)
        run(1, BackupLogic.Source.BMW, true, false); assertEquals(BackupLogic.State.REAL, l.state); assertEquals(BackupLogic.NO_BMW, l.why)
        run(9, BackupLogic.Source.BMW, false, true); run(2, BackupLogic.Source.AUTO, false, true); assertEquals(BackupLogic.State.CAR, l.state)
        run(1, BackupLogic.Source.KSW, false, true); assertEquals(BackupLogic.State.REAL, l.state)
    }

    @Test fun `drive recorder - as it came, repeats thinned, stops when the disk is nearly full`() {
        val dir = java.nio.file.Files.createTempDirectory("drv").toFile(); var free = 9_000_000_000L; val d = DriveLog(dir) { free }
        for (i in 0..24) { d.frame(1000L + i * 1000, "1C", "01"); d.frame(1000L + i * 1000, "A1", "19-0$i"); d.frame(1000L + i * 1000, "A1", "10-08-00") }
        d.frame(1500, "A1", "1D-00-00-03-4A-01"); d.frame(1501, "A1", "1D-00-00-03-28-01"); d.frame(1502, "A1", "1D-00-00-03-4A-01"); d.frame(1900, "A1", "1D-00-00-03-4A-02")
        d.gps(5000, 40.1234567, -4.0, 3f, 72.04, null, 600.0); d.gps(5000, 40.1234567, -4.0, 3f, 72.0, null, 600.0)
        d.flush(100_000); val f = dir.listFiles()!!.single(); val l = f.readLines()
        assertEquals("25 changing, 3 of each repeat, 2 raw, 1 position", 25 + 3 + 3 + 2 + 1, l.size)
        assertTrue("5000,GPS,40.1234567,-4.0000000,3.0,72.0,,600.0" in l); assertEquals("1000,1C,01", l[0])
        d.frame(200_000, "A1", "12-00"); d.flush(101_000); assertEquals("every 5 s", l.size, f.readLines().size); d.flush(105_000); assertEquals(l.size + 1, f.readLines().size)
        free = 1; d.frame(300_000, "A1", "12-01"); d.flush(200_000); free = 9_000_000_000L; d.flush(300_000); assertEquals(l.size + 1, f.readLines().size)
    }

    @Test fun `handbrake flicker and a gear that always says P (recorded 2026-12-27)`() {
        val s = BodyState(); fun f(t: Long, d: String) = s.feed(t, CarCodes.body(CarCodes.bytes(d)!!)!!)
        assertNull(s.handbrake(0)); var t = 40_976L; f(t, "10-00-01-00")
        repeat(20) { f(t + 4_945, "10-08-01-00"); assertFalse(s.handbrake(t + 4_990)!!); f(t + 5_021, "10-00-01-00"); assertFalse(s.handbrake(t + 5_050)!!); t += 5_000 }
        assertNull("P while driving means nothing", s.gear())
        f(t + 6_000, "10-08-00-00"); assertTrue(s.handbrake(t + 7_100)!!)
        f(t + 9_000, "10-00-06"); assertEquals('R', s.gear()); f(t + 9_500, "10-00-00"); assertEquals('P', s.gear())
    }

    // ---- Which GPS is better ----
    /** North at a changing speed, a fix a second: [late] s behind, [noise] m of scatter, [east] m of steady offset. */
    private fun drive(late: Int = 0, noise: Double = 0.0, east: Double = 0.0, gap: IntRange = IntRange.EMPTY, seconds: Int = 900): JSONObject {
        val g = GpsScore(); val rnd = java.util.Random(7); val pos = ArrayList<Double>(); var m = 0.0
        val k = 111_195 * Math.cos(Math.toRadians(40.0))
        for (i in 0 until seconds) {
            val v = if (i < 100) 0.0 else 70 + 30 * Math.sin(i / 25.0)
            m += v / 3.6; pos += m; val t = 20_000L + i * 1000L
            g.tick(t, 1.0, v)
            if (i in gap) continue
            val e = east + rnd.nextGaussian() * noise
            g.fix(t, 40 + (pos[maxOf(0, i - late)] + rnd.nextGaussian() * noise) / 111_195, -4 + e / k, v, Math.abs(e))
        }
        return g.json()
    }

    @Test fun `a perfect GPS scores near zero`() {
        val j = drive(); assertEquals(20.0, j.getDouble("lockS"), 0.1); assertEquals(0.0, j.getDouble("gapPct"), 0.0)
        assertTrue("$j", j.getDouble("speed") < 1 && j.getDouble("side") < 0.2 && j.getDouble("rest") < 0.2 && j.getDouble("lag") <= 0.5)
    }

    @Test fun `each fault shows in its own line`() {
        assertEquals(3.0, drive(late = 3).getDouble("lag"), 0.5)
        val n = drive(noise = 4.0); assertTrue("$n", n.getDouble("rest") > 6 && n.getDouble("side") > 5 && n.getDouble("speed") > 8)
        val o = drive(east = 15.0); assertEquals("a steady offset: only the road sees it", 15.0, o.getDouble("road"), 0.5); assertTrue("$o", o.getDouble("side") < 0.5 && o.getDouble("rest") < 0.5)
        assertEquals(10.0, drive(gap = 300..379).getDouble("gapPct"), 1.0)
    }

    @Test fun `too little to judge says nothing`() {
        val j = drive(seconds = 130); for (k in listOf("speed", "side", "road", "lag", "gapPct")) assertTrue(k, j.isNull(k))
        assertTrue(GpsScore().json().isNull("lockS"))
    }

    @Test fun `both paths recorded as they came, only changes, read back`() {
        val dir = java.nio.file.Files.createTempDirectory("trk").toFile(); val t = GpsTrack(dir)
        t.add('u', 5, 40.0, -4.0, 5f); assertEquals("not started", 0, t.list().length())
        t.start(1000, 50_000)
        t.add('u', 49_000, 40.0, -4.0, 5f) // from before the start
        for (i in 0..9) { t.add('u', 50_000L + i * 1000, 40.0 + i * 1e-4, -4.0, 5f); t.add('u', 50_100L + i * 1000, 40.0 + i * 1e-4, -4.0, 5f); if (i % 2 == 0) t.add('c', 50_300L + i * 1000, 40.0 + i * 1e-4, -4.0001, null) }
        assertFalse("not while recording", t.delete(1000)); t.stop()
        val l = t.list().getJSONObject(0); assertEquals(10, l.getInt("unit")); assertEquals(5, l.getInt("car"))
        val j = t.json(1000); assertEquals("[2.3,40000200,-4000100,-1]", j.getJSONArray("car").getJSONArray(1).toString()); assertEquals(10, j.getJSONArray("unit").length())
        t.start(2000, 0); t.stop(); assertEquals("an empty one isn't kept", 1, t.list().length())
        t.start(3000, 0); t.add('u', GpsTrack.MAX_MS + 1, 40.0, -4.0, 5f); assertFalse("stops by itself", t.on)
        assertTrue(t.delete(1000)); assertEquals(0, t.list().length()); assertEquals(0, t.json(1000).getJSONArray("unit").length())
    }

    // ---- History, clock ----
    @Test fun history() {
        val r = CarHistory.Row(5000, 88.0, 1900.0, 34.0, 5.25, 90.0, 92.0, false, 97.0, "Eco Pro", 0.122)
        assertEquals(r, CarHistory.parse(CarHistory.line(r))); assertNull(CarHistory.parse("half a li"))
        val rows = (0 until 1000).map { r.copy(at = it * 5000L, km = 0.125, lph = 5.0) } + r.copy(at = 9_000_000L)
        val c = CarHistory.chart(rows); assertTrue(c.getJSONArray("t").length() in 100..245); assertEquals(c.getJSONArray("t").length(), c.getJSONArray("oil").length())
        assertEquals(5.5, CarHistory.modes(rows).getJSONObject(0).getDouble("per100"), 0.1)
    }

    /** Shows every state in turn; [frames] gives the messages for a state at a moment. */
    private fun lesson(s: Teach.Signal, frames: (Int, Int) -> List<Pair<Int, IntArray>>): List<Teach.Code> {
        val l = Teach.Lesson(s); var t = 0L; var k = 0
        while (!l.done) {
            val state = s.states.indexOf(l.want)
            // Tapped a little late: the car has said the new state for 3 s already.
            for (i in 0 until 30) { frames(state, k++).forEach { l.feed(t, it.first, it.second) }; t += 100 }
            assertTrue(l.shown(t))
            while (l.listening) { frames(state, k++).forEach { l.feed(t, it.first, it.second) }; l.tick(t); t += 100 }
        }
        return l.codes()
    }

    @Test fun `a shown signal is found among counters, drift and noise`() {
        val rnd = java.util.Random(7); val mode = Teach.SIGNALS[0]
        val c = lesson(mode) { s, k -> listOf(
            0x100 to intArrayOf(k and 255, rnd.nextInt(256)),               // counter, noise
            0x200 to intArrayOf(k / 60 and 255, 7),                         // drifts
            0x300 to intArrayOf((k and 15) or (listOf(1, 2, 4)[s] shl 4), 9)) } // the mode beside a counter
        assertEquals(listOf(0x300), c.map { it.id }); assertEquals(0, c[0].mask and 15)
        val known = Teach.Known(null); known.put("mode", c); val again = Teach.Known(known.toString())
        assertNull(again.state(mode)); again.feed(0x300, intArrayOf(0x2B, 9)); assertEquals("Sport", again.state(mode))
        again.feed(0x300, intArrayOf(0x8B, 9)); assertNull("a mode it wasn't shown", again.state(mode))
        again.forget(); assertNull(again.state(mode))
    }

    @Test fun `nothing is learned when nothing follows, and a message sent only on change counts`() {
        val ac = Teach.SIGNALS[1]; val rnd = java.util.Random(3)
        assertTrue(lesson(ac) { _, k -> listOf(0x100 to intArrayOf(k and 255, rnd.nextInt(256), k / 60)) }.isEmpty())
        var was = -1
        val c = lesson(ac) { s, _ -> if (s == was) emptyList() else { was = s; listOf(0x222 to intArrayOf(5, s * 8)) } }
        assertEquals(listOf(0x222), c.map { it.id })
    }

    @Test fun `fuel level between the gauge's litres`() {
        val f = FuelLevel(); val rnd = java.util.Random(1); var real = 37.4; var worst = 0.0
        for (s in 0 until 7200) { real -= 8.0 / 3600; f.step(1.0, Math.round(real + rnd.nextGaussian() * 0.5).toInt(), 7.0); if (s > 600) worst = maxOf(worst, Math.abs(f.level!! - real)) }
        assertTrue("off by $worst", worst < 0.7)
        for (s in 0 until 30) f.step(1.0, 60, 0.0); assertEquals(60.0, f.level!!, 0.6) // refuelled
        assertEquals(60.0, f.step(1.0, 0, 0.0)!!, 0.6)
    }

    @Test fun `auto stays on the car's GPS through a long tunnel, takes over fast and at power-on`() {
        val l = BackupLogic(); var t = 0L; var real = 0L; val seen = mutableListOf<BackupLogic.State>()
        fun run(s: Int, fix: Boolean, car: Boolean, still: Boolean = false) = repeat(s) { t += 1000; if (fix) real = t; seen += l.tick(t, real, 5f, car, true, 20.0, BackupLogic.Source.AUTO, still) }
        run(1, false, true, true); assertEquals("no fix since power-on", BackupLogic.State.CAR, l.state)
        run(21, false, true, true); assertEquals("standing: a look", BackupLogic.State.LOOKING, l.state)
        run(1, true, true, true); assertEquals(BackupLogic.State.REAL, l.state)
        run(60, true, true); assertEquals(BackupLogic.State.REAL, l.state); seen.clear()
        run(3, false, true); assertEquals("3 s after the last fix", BackupLogic.State.CAR, l.state)
        run(480, false, true); assertFalse("8 min without a pause", BackupLogic.State.LOOKING in seen)
        run(1, false, false); assertEquals("the car's stopped too: estimate", BackupLogic.State.TUNNEL, l.state)
        run(1, false, true); assertEquals(BackupLogic.State.CAR, l.state)
        run(601, false, true); assertTrue(BackupLogic.State.LOOKING in seen)
    }

    @Test fun `power-on times - first ones only, saved once`() {
        val s = StartLog(); s.mark("app", 21.0); s.mark("bmw", 27.04); s.mark("bmw", 60.0); assertFalse(s.due(100.0))
        s.mark("unit", 41.0); assertFalse(s.due(100.0)); assertTrue(s.due(102.0)); assertFalse(s.due(103.0)); assertEquals(27.0, s.json().getDouble("bmw"), 0.001)
        val e = StartLog(); e.mark("unit", 30.0); assertFalse(e.due(299.0)); assertTrue(e.due(300.0))
    }

    @Test fun `positions through the relay count while the car's clock message pauses`() {
        val c = RawClock(); for (s in 0..20) c.feed(1000.0 + s, s * 1000L)
        assertTrue(c.live(20_000)); assertFalse(c.live(52_000))
        c.feed(1052.0, 52_000); assertFalse("it starts over after a pause", c.live(53_000))
        assertTrue(c.ok(53_000, true, 52_900)); assertFalse(c.ok(53_000, true, 50_000)); assertFalse(c.ok(53_000, false, 52_900))
    }

    @Test fun `live map gets only the new dots`() {
        val t = GpsTrack(java.nio.file.Files.createTempDirectory("t").toFile()); assertNull(t.since(0, 0))
        t.start(1000, 0); t.add('u', 1000, 41.0, -4.0, 5f); t.add('c', 1100, 41.0001, -4.0, null); t.add('u', 2000, 41.001, -4.0, 5f)
        val a = t.since(1, 0)!!; assertEquals(1, a.getJSONArray("unit").length()); assertEquals(1, a.getJSONArray("car").length()); assertEquals(41001000L, a.getJSONArray("unit").getJSONArray(0).getLong(1))
        t.start(9000, 5000); assertEquals(0, t.since(0, 0)!!.getJSONArray("unit").length()); t.stop(); assertNull(t.since(0, 0))
    }

    @Test fun `gear from revs and speed, as driven 2026-12-27`() {
        fun at(v: Double, r: Double) = GearFinder().run { step(v, r); step(v, r) }
        assertEquals(8, at(121.5, 1840.0)); assertEquals(7, at(121.5, 2330.0)); assertEquals(3, at(30.0, 1450.0))
        assertNull(at(3.0, 800.0)); assertNull(at(121.5, 2560.0 * 1.6 / 1.6 - 480)) // between two gears
        val g = GearFinder(); g.step(121.5, 1840.0); assertNull(g.gear); g.step(121.5, 1840.0); g.step(121.5, 2330.0); assertEquals(8, g.gear)
    }

    @Test fun `a car position that stands still while driving is dead`() {
        val m = Moving(); assertTrue(m.ok(0, 41.0, -4.0, 80.0)); assertTrue(m.ok(2_000, 41.0, -4.0, 80.0)); assertFalse(m.ok(3_500, 41.0, -4.0, 80.0))
        assertTrue(m.ok(4_000, 41.001, -4.0, 80.0)); assertTrue(m.ok(60_000, 41.001, -4.0, 0.0)); assertTrue(m.ok(90_000, 41.001, -4.0, 0.0))
    }

    @Test fun `after 20 minutes only useful raw messages are kept`() {
        val dir = java.nio.file.Files.createTempDirectory("d").toFile(); val d = DriveLog(dir) { Long.MAX_VALUE }
        d.frame(1000, "A1", "1D-00-00-03-F9-00-00-01-01"); d.frame(1001, "A1", "1D-00-00-05-10-00-00-01-01"); assertEquals(2, d.lines)
        val t = 1000L + 21 * 60_000; d.frame(t, "A1", "1D-00-00-03-F9-00-00-01-02"); d.frame(t, "A1", "1D-00-00-05-10-00-00-01-02"); d.frame(t, "A1", "10-08-00"); assertEquals(4, d.lines)
    }

    @Test fun `the car's clock`() {
        val h = 3_600_000L; val saved = Upkeep.FLOOR + 10 * 24 * h; val bad = 1_700_000_000_000L
        assertEquals(saved + 9 * h, Upkeep.carTime(saved, saved, saved + 9 * h, false))
        assertEquals("unit starts in 2023", saved + h, Upkeep.carTime(bad, saved, saved + h, false))
        assertNull("the unit's own default", Upkeep.carTime(saved, saved, bad, false))
        assertNull("GPS or web knows better", Upkeep.carTime(saved, saved, saved + h, true))
        assertNull("years ahead", Upkeep.carTime(saved, saved, saved + 400 * 24 * h, false))
        assertNull("right already", Upkeep.carTime(saved + h, saved, saved + h + 5000, false))
    }

    @Test fun `screen dims with the sun, not the headlights`() {
        assertEquals(listOf(100, 100, 100, 90, 80, 80), listOf(40.0, 0.0, -5.9, -9.0, -12.0, -50.0).map { NightDim.percent(it) })
        // Valencia, 2026-12-29 (UTC): noon, sunset 16:47, half an hour later, almost dark, dark; steps never jump by more than 2.
        fun at(h: Int, m: Int) = NightDim.at(39.5, -0.4, 1_798_502_400_000L + (h * 60 + m) * 60_000L)
        assertEquals(100, at(12, 0)); assertEquals(100, at(16, 50)); assertEquals(100, at(17, 10)); assertTrue(at(17, 32) in 86..94); assertEquals(80, at(18, 5)); assertEquals(80, at(2, 0)); assertEquals(100, at(7, 30))
        for (m in 0 until 1439) assertTrue(Math.abs(at(0, m) - at(0, m + 1)) <= 2)
    }

    @Test fun `the car's seconds counter`() {
        val h = 3_600_000L; val saved = Upkeep.FLOOR + 10 * 24 * h; val off = saved - 5_000_000L
        assertEquals(saved + 9 * h, Upkeep.counterTime(5_000 + 9 * 3600, off, saved))
        assertNull("not learned yet", Upkeep.counterTime(5_000, 0, saved))
        assertNull("the battery was off: counts from 0 again", Upkeep.counterTime(12, off, saved))
        assertNull("nonsense", Upkeep.counterTime(0xFFFFFFFFL, off, saved))
    }

    /** Owner, 2026-12-29: on "BMW" with the raw data off, a tunnel had no position at all. */
    @Test fun bmwChosenButNotArrivingStillGetsTheTunnelEstimate() {
        val l = BackupLogic(); var t = 100_000L
        fun go(sec: Int, gps: Boolean, car: Boolean) = repeat(sec) { t += 1000; if (gps) seen = t; l.tick(t, seen, 5f, car, !gps, 10.0, BackupLogic.Source.BMW) }
        go(5, true, false); org.junit.Assert.assertEquals(BackupLogic.State.REAL, l.state); org.junit.Assert.assertEquals(BackupLogic.NO_BMW, l.why)
        go(8, false, false); org.junit.Assert.assertEquals(BackupLogic.State.TUNNEL, l.state)
        go(5, false, true); org.junit.Assert.assertEquals("it arrives after all", BackupLogic.State.CAR, l.state)
        go(1, false, false); org.junit.Assert.assertEquals("and stops inside the tunnel", BackupLogic.State.TUNNEL, l.state)
    }
    private var seen = 0L
}
