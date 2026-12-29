package com.docunest.dock.home.core.car

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Drives a road on paper, second by second, with [EngineModel]: what a way of driving costs in litres and minutes (owner, 2026-12-29:
 * "80 vs 90", "up at 80 and down at 100", "how much I lose by accelerating and braking"). Weight counts on hills and when speeding up, air
 * at speed, engine braking burns nothing. An estimate: differences between two ways are surer than the litres themselves. Pure.
 */
class RoadSim(private val massKg: Double, private val towing: Boolean, private val factor: Double = 1.0) {
    /** [limit] = the fastest the road allows; [grade] as a fraction, + = up. */
    data class Piece(val km: Double, val limit: Double, val grade: Double = 0.0)
    data class Out(val min: Double, val litres: Double, val km: Double) { val kmh get() = if (min > 0) km / min * 60 else 0.0 }

    private val engine = EngineModel()

    /** 8 gears: about 1700 rpm at 100 in the last one, never under 1250. */
    private fun rpm(kmh: Double) = maxOf(1250.0, kmh * 17.2)

    /** [want]: the speed the driver would like on each piece. [gentle]: lets it roll before a slower piece instead of braking late. */
    fun drive(road: List<Piece>, gentle: Boolean = false, want: (Piece) -> Double): Out {
        val r = road.filter { it.km > 0.001 }
        if (r.isEmpty()) return Out(0.0, 0.0, 0.0)
        val goal = r.map { min(want(it), it.limit).coerceAtLeast(10.0) / 3.6 }
        val end = DoubleArray(r.size); var s = 0.0
        r.forEachIndexed { i, p -> s += p.km * 1000; end[i] = s }
        val brake = if (gentle) 0.35 else 1.2; val up = if (towing) 0.35 else 0.7
        var x = 0.0; var v = goal[0]; var t = 0.0; var l = 0.0; var i = 0
        while (x < s && t < 48 * 3600) {
            while (i < r.size - 1 && x >= end[i]) i++
            var most = goal[i]
            var j = i + 1
            while (j < r.size && end[j - 1] - x < 1_500) { if (goal[j] < most) most = min(most, sqrt(goal[j] * goal[j] + 2 * brake * (end[j - 1] - x))); j++ }
            var a = ((most - v) / DT).coerceIn(-brake * 1.5, up)
            // A loaded car can't hold every speed uphill.
            if (a > -0.01) {
                val spare = MOST_KW * 1000 * 0.9 / maxOf(v, 3.0) - massKg * EngineModel.G * (r[i].grade + 0.011) - 0.6 * (if (towing) 2.6 else 0.65) * v * v
                a = min(a, spare / massKg)
            }
            val kmh = v * 3.6
            l += engine.step(kmh, rpm(kmh), a, r[i].grade, massKg, towing).lph * DT / 3600
            val v2 = (v + a * DT).coerceAtLeast(2.0)
            x += (v + v2) / 2 * DT; v = v2; t += DT
        }
        return Out(t / 60, l * factor, s / 1000)
    }

    companion object {
        private const val DT = 1.0
        /** What the driver really asks for: not full throttle at high revs. */
        private const val MOST_KW = 110.0

        /** The router expects 10-20 % under what's allowed on open roads; in towns its speed already counts lights and bends. */
        fun allowed(routerKmh: Double) = if (routerKmh >= 70) routerKmh * 1.22 else routerKmh

        /** The road from [fromKm] on: speeds [km, router's km/h] with the heights [km, m] laid over them. */
        fun road(speeds: List<Pair<Double, Double>>, heights: List<Pair<Double, Double>>, fromKm: Double): List<Piece> {
            val out = ArrayList<Piece>(); var a = 0.0
            for ((km, v) in speeds) {
                val b = a + km; var p = maxOf(a, fromKm)
                while (p < b - 1e-6) {
                    val h = heights.indexOfLast { it.first <= p + 1e-6 }
                    val next = heights.getOrNull(h + 1)
                    val q = if (h >= 0 && next != null) min(b, next.first) else b
                    val g = if (h >= 0 && next != null && next.first - heights[h].first > 0.05) (next.second - heights[h].second) / (next.first - heights[h].first) / 1000 else 0.0
                    out += Piece(q - p, allowed(v), g.coerceIn(-0.09, 0.09)); p = q
                }
                a = b
            }
            return out
        }
    }
}

/** Which speed is worth it. [marginMin] = minutes left before closing (or before the time asked for) on arrival; null = no such time; < 0 = too late. */
object SpeedChoice {
    data class Row(val kmh: Int, val min: Double, val litres: Double, val marginMin: Double?)

    /** The slowest speed that still leaves [needMin]; else the one that arrives earliest while it's open; else (closed anyway) the cheapest. Null = no deadline: the owner decides. */
    fun pick(rows: List<Row>, needMin: Double = 30.0): Row? {
        if (rows.isEmpty() || rows.all { it.marginMin == null }) return null
        return rows.filter { (it.marginMin ?: -1.0) >= needMin }.minByOrNull { it.kmh }
            ?: rows.filter { (it.marginMin ?: -1.0) >= 0 }.maxByOrNull { it.marginMin!! }
            ?: rows.minByOrNull { it.litres }
    }

    /** What an hour saved costs in litres, against the row before. Null when nothing is saved. */
    fun litresPerHour(slow: Row, fast: Row): Double? = (slow.min - fast.min).takeIf { it > 0.5 }?.let { (fast.litres - slow.litres) / it * 60 }
}
