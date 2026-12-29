package com.docunest.dock.home.core.car

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * The caravan pushing the car left and right (owner, 2026-12-29). From the car's own turning rate (raw 1A0): four swings in a row, each
 * [SWING] °/s or more from side to side, half a swing taking 0.3 to 1.8 s. A lane change is two, a bend is one. The limits are estimates
 * until a towing drive has been recorded; [most] is kept for that. Pure.
 */
class Sway {
    private var peak = Double.NaN; private var peakAt = 0L; private var up = true
    private var last = Double.NaN; private var lastAt = 0L
    private var row = 0; private var alertAt = -1L
    /** The largest swing in a row of three or more, °/s from side to side. */
    var most = 0.0; private set

    fun feed(t: Long, yaw: Double, kmh: Double) {
        if (kmh < 60 || t - lastSample > 1_000) { peak = yaw; peakAt = t; last = Double.NaN; row = 0; lastSample = t; return }
        lastSample = t
        if (peak.isNaN()) { peak = yaw; peakAt = t }
        if (up && yaw > peak || !up && yaw < peak) { peak = yaw; peakAt = t; return }
        if (abs(yaw - peak) < SWING / 3) return
        // Turned round: [peak] was one end of a swing.
        if (!last.isNaN()) {
            val size = abs(peak - last); val took = peakAt - lastAt
            if (size >= SWING && took in 300..1_800) { row++; if (row >= 3) most = maxOf(most, size); if (row >= 4) alertAt = t } else row = 0
        }
        last = peak; lastAt = peakAt; up = !up; peak = yaw; peakAt = t
    }
    private var lastSample = 0L

    fun alert(t: Long) = alertAt >= 0 && t - alertAt < 6_000

    companion object { const val SWING = 3.0 }
}

/**
 * A wheel turning faster or slower than the one before or behind it on the same side (raw 254, km/h). Sides are compared, so bends don't
 * count. Wheels 1 and 3, 2 and 4 ran together in bends on the recorded drives. Pure.
 */
class Slip {
    private var since = -1L; private var at = -1L
    var count = 0; private set
    var most = 0.0; private set

    fun feed(t: Long, w: List<Double>) {
        if (w.size < 4 || w.any { abs(it) > 300 }) return
        val d = maxOf(abs(w[0] - w[2]), abs(w[1] - w[3])); val v = w.sorted().let { (it[1] + it[2]) / 2 }
        if (d > 3 && d > v * 0.08) {
            if (since < 0) since = t
            if (t - since >= 150) { if (at < 0 || t - at > 5_000) count++; at = t; most = maxOf(most, d) }
        } else since = -1
    }
    fun now(t: Long) = at >= 0 && t - at < 3_000
}

/**
 * Is the caravan on? Litres by the car's own counter against what the car alone would need on the same road, over the last minutes at
 * 60 to 110 km/h: with it about 2.3 times as much. Null = not enough driven yet, or in between. Pure.
 */
class TowDetect {
    private var real = 0.0; private var solo = 0.0; private var s = 0.0
    val ratio get() = if (s < NEED_S || solo <= 0) null else real / solo
    val towing get() = ratio?.let { if (it > 1.7) true else if (it < 1.3) false else null }

    fun step(dt: Double, kmh: Double, realLph: Double, soloLph: Double) {
        if (kmh < 60 || kmh > 110) return
        val k = Math.exp(-dt / 400)
        real = real * k + realLph * dt; solo = solo * k + soloLph * dt; s = s * k + dt
    }
    fun clear() { real = 0.0; solo = 0.0; s = 0.0 }

    /** Weight from pulling away: what the engine gave against how fast it got faster. The middle of many. */
    private val kg = ArrayDeque<Double>()
    val massKg get() = if (kg.size < 40) null else kg.sorted()[kg.size / 2]
    fun pull(kmh: Double, accel: Double, grade: Double, kwAtWheels: Double) {
        if (kmh !in 25.0..75.0 || accel < 0.35 || kwAtWheels < 8) return
        val v = kmh / 3.6
        val m = (kwAtWheels * 1000 / v - 0.6 * 1.2 * v * v) / (1.05 * accel + EngineModel.G * (grade + 0.011))
        if (m in 1000.0..9000.0) { kg.addLast(m); if (kg.size > 300) kg.removeFirst() }
    }

    companion object { const val NEED_S = 200.0 }
}

/** Oil and coolant over the last 4 minutes: how fast they climb and when they'd be too hot. Measured values only. Pure. */
class HeatTrend {
    private val l = ArrayDeque<Triple<Long, Double, Double>>()
    fun feed(t: Long, coolant: Double, oil: Double) {
        if (l.isNotEmpty() && t - l.last().first < 5_000) return
        if (l.isNotEmpty() && t - l.last().first > 60_000) l.clear()
        l.addLast(Triple(t, coolant, oil)); while (t - l.first().first > 240_000) l.removeFirst()
    }
    private fun perMin(f: (Triple<Long, Double, Double>) -> Double): Double {
        if (l.size < 12 || l.last().first - l.first().first < 90_000) return 0.0
        val q = l.size / 4; val a = l.take(q); val b = l.takeLast(q)
        return (b.map(f).average() - a.map(f).average()) / ((b.map { it.first }.average() - a.map { it.first }.average()) / 60_000)
    }
    val coolantPerMin get() = perMin { it.second }
    val oilPerMin get() = perMin { it.third }

    /** "Coolant" or "Oil" and the minutes until it's too hot, when that's under 6 and it's already well above normal. */
    fun soon(): Pair<String, Int>? {
        val z = l.lastOrNull() ?: return null
        fun min(now: Double, from: Double, limit: Double, rate: Double) = if (now >= from && rate > 0.4) ((limit - now) / rate).takeIf { it < 6 }?.let { maxOf(1, it.toInt()) } else null
        val c = min(z.second, 100.0, 112.0, coolantPerMin)?.let { "Coolant" to it }; val o = min(z.third, 115.0, 132.0, oilPerMin)?.let { "Oil" to it }
        return listOfNotNull(c, o).minByOrNull { it.second }
    }
}

/** 0-50, 0-100, 80-120 and the braking distance from 100, by the car's own speed, measured by themselves. Times in s, distance in m. Pure. */
class Sprint(saved: String? = null) {
    val best = HashMap<String, Double>(); val last = HashMap<String, Double>()
    init { runCatching { JSONObject(saved ?: "{}").let { o -> o.keys().forEach { best[it] = o.getDouble(it) } } } }
    private var t0 = -1.0; private var t80 = -1.0; private var top = 0.0
    private var brakeM = -1.0; private var low = 0.0
    private var pt = 0L; private var pv = -1.0

    /** Returns true when a new best came. */
    fun feed(t: Long, v: Double): Boolean {
        val dt = (t - pt) / 1000.0
        if (pv < 0 || dt > 1.5) { pt = t; pv = v; t0 = -1.0; t80 = -1.0; brakeM = -1.0; top = v; return false }
        if (dt <= 0) return false
        fun cross(x: Double) = pt / 1000.0 + dt * (x - pv) / (v - pv)
        var new = false
        fun got(k: String, x: Double, r: ClosedFloatingPointRange<Double>) { if (x !in r) return; last[k] = x; if (x < (best[k] ?: 1e9)) { best[k] = x; new = true } }
        if (pv < 1 && v >= 1) { t0 = pt / 1000.0; top = v }
        if (v > top) top = v
        if (v < top - 3) { t0 = -1.0; t80 = -1.0; top = v }
        if (t0 >= 0 && pv < 50 && v >= 50) got("0-50", cross(50.0) - t0, 1.5..30.0)
        if (t0 >= 0 && pv < 100 && v >= 100) { got("0-100", cross(100.0) - t0, 3.0..60.0); t0 = -1.0 }
        if (pv < 80 && v >= 80) t80 = cross(80.0)
        if (t80 >= 0 && pv < 120 && v >= 120) { got("80-120", cross(120.0) - t80, 2.0..40.0); t80 = -1.0 }
        if (pv >= 100 && v < 100) { brakeM = v / 3.6 * dt * (100 - v) / (pv - v); low = v }
        else if (brakeM >= 0) {
            if (v > low + 2) brakeM = -1.0 else { low = minOf(low, v); brakeM += (pv + v) / 7.2 * dt; if (v < 1) { got("100-0", brakeM, 25.0..90.0); brakeM = -1.0 } }
        }
        pt = t; pv = v
        return new
    }
    fun saved() = JSONObject(best as Map<*, *>).toString()
    fun json() = JSONArray(listOf("0-50", "0-100", "80-120", "100-0").map { JSONObject().put("k", it).put("last", last[it] ?: JSONObject.NULL).put("best", best[it] ?: JSONObject.NULL) })
}

/** The dashboard's own messages (raw 5C0): number, on (29) or off (28). Names only where proven or listed by others ("?"). Pure. */
object DashWarning {
    data class W(val code: Int, val on: Boolean)
    fun read(d: IntArray): W? = if (d.size < 4 || d[0] != 0x40) null else when (d[3]) { 0x29 -> W(d[1] or (d[2] shl 8), true); 0x28 -> W(d[1] or (d[2] shl 8), false); else -> null }
    /** Doors are proven here; the rest is from a public list for this BMW generation. */
    fun name(code: Int) = when (code) {
        0x0E, 0x0F, 0x10, 0x11 -> "Door open"; 34 -> "Check engine?"; 35, 215 -> "Stability control (DSC)?"; 36 -> "DSC off?"; 24, 71 -> "Parking brake?"; 77 -> "Seat belt?"
        else -> "BMW message $code"
    }
}
