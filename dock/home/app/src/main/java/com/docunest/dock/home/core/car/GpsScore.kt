package com.docunest.dock.home.core.car

import com.docunest.dock.home.core.RouteGeo
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * How good is one GPS (owner, 2026-12-26)? One of these for the unit's and one for the car's, fed with the same drive:
 *  - lock: seconds from power-on to the first fix; gaps: driving time without a fix;
 *  - speed: distance between fixes against the car's own speed (its known dashboard error taken out);
 *  - jitter: parked, how far 95 % of the fixes lie from their middle; moving, how far each lies beside the line of its neighbours;
 *  - road: how far beside the planned route, the only check that sees a steady offset (speed and jitter don't);
 *  - lag: how many seconds its speed runs behind the car's. At 100 km/h one second is 28 m, more than any jitter.
 * Pure, tested.
 */
class GpsScore {
    private class P(val t: Long, val lat: Double, val lng: Double)

    var lockS: Double? = null; private set
    private var fixes = 0
    private var lastAt = 0L
    private var driveS = 0.0
    private var gapS = 0.0
    private val track = ArrayDeque<P>()
    private val parked = ArrayList<P>()
    private var restM: Double? = null
    private val speedErr = Sample()
    private val side = Sample()
    private val road = Sample()
    private val pairs = ArrayDeque<Triple<Long, Double, Double>>() // t, GPS km/h, car km/h
    private val cars = ArrayDeque<Pair<Long, Double>>()

    /** Keeps an even spread of up to 2000 values. */
    private class Sample {
        private val v = ArrayList<Double>(); private var step = 1; private var n = 0
        fun add(x: Double) { if (n++ % step == 0) v += x; if (v.size >= 2000) { val h = v.filterIndexed { i, _ -> i % 2 == 0 }; v.clear(); v += h; step *= 2 } }
        val size get() = v.size
        fun at(q: Double) = v.sorted().let { if (it.isEmpty()) null else it[((it.size - 1) * q).toInt()] }
    }

    /** Once a second, fix or not. [carKmh]: the car's speed, corrected. */
    fun tick(t: Long, dt: Double, carKmh: Double) {
        cars.addLast(t to carKmh); while (t - cars.first().first > 400_000) cars.removeFirst()
        if (carKmh > 10) { driveS += dt; if (lastAt == 0L || t - lastAt > 3_000) gapS += dt; if (parked.isNotEmpty()) closeParked() }
    }

    /** A new fix at [t] (elapsed since power-on). [roadM] = metres beside the route, when on one. */
    fun fix(t: Long, lat: Double, lng: Double, carKmh: Double, roadM: Double?) {
        if (lockS == null) lockS = t / 1000.0
        fixes++; lastAt = t
        val p = P(t, lat, lng)
        if (carKmh < 0.5) { track.clear(); if (parked.size < 600) parked += p; return }
        track.addLast(p); if (track.size > 3) track.removeFirst()
        if (roadM != null && carKmh > 20 && roadM < 40) road.add(roadM)
        if (track.size < 2 || carKmh < 20) return
        val a = track[track.size - 2]; val dt = (t - a.t) / 1000.0
        if (dt !in 0.5..3.0) { track.clear(); track.addLast(p); return }
        val v = RouteGeo.distM(a.lat, a.lng, lat, lng) / dt * 3.6
        speedErr.add(abs(v - carKmh))
        pairs.addLast(Triple(t, v, carKmh)); if (pairs.size > 300) pairs.removeFirst()
        if (track.size == 3) side.add(beside(track[0], track[1], track[2]))
    }

    private fun xy(o: P, p: P) = Pair((p.lng - o.lng) * 111_195 * cos(Math.toRadians(o.lat)), (p.lat - o.lat) * 111_195)

    /** How far the middle one lies beside the line from the first to the last. Gentle bends add little at one fix a second. */
    private fun beside(a: P, m: P, b: P): Double {
        val (bx, by) = xy(a, b); val (mx, my) = xy(a, m); val l = hypot(bx, by)
        return if (l < 1) 0.0 else abs(bx * my - by * mx) / l
    }

    private fun closeParked() {
        // The first 10 s still settle.
        val l = parked.drop(10)
        if (l.size >= 30) { val o = P(0, l.map { it.lat }.average(), l.map { it.lng }.average()); restM = l.map { p -> xy(o, p).let { hypot(it.first, it.second) } }.sorted()[((l.size - 1) * 0.95).toInt()] }
        parked.clear()
    }

    /** The delay that makes the GPS speed fit the car's best; null without enough change of speed to tell. */
    fun lagS(): Double? {
        if (pairs.size < 60) return null
        val c = pairs.map { it.third }
        if (c.max() - c.min() < 25) return null
        fun car(t: Long) = cars.minByOrNull { abs(it.first - t) }!!.second
        return (0..8).minByOrNull { s -> pairs.sumOf { (t, v, _) -> (v - car(t - s * 500L)).let { it * it } } }!! / 2.0
    }

    fun json(): JSONObject {
        if (parked.size >= 40) { val keep = ArrayList(parked); closeParked(); parked += keep }
        fun r(x: Double?) = if (x == null) JSONObject.NULL else Math.round(x * 10) / 10.0
        return JSONObject().put("lockS", r(lockS)).put("fixes", fixes).put("gapPct", if (driveS > 60) r(gapS / driveS * 100) else JSONObject.NULL)
            .put("speed", r(speedErr.takeIf { it.size >= 60 }?.at(0.5))).put("rest", r(restM)).put("side", r(side.takeIf { it.size >= 60 }?.at(0.95)))
            .put("road", r(road.takeIf { it.size >= 60 }?.at(0.5))).put("lag", r(lagS()))
    }
}
