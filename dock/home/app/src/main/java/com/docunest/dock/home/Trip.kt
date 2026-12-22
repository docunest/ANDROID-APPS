package com.docunest.dock.home

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The journey as Car home sees it: driven path, km driven, speed, and the average speeds. Pure: fed GPS fixes, tested without a device.
 *
 * A new trip starts when the last fix is more than [NEW_TRIP_MS] old (the car was off).
 */
class Trip {
    data class Fix(val t: Long, val lat: Double, val lon: Double, val speedMs: Float?, val accM: Float?)

    val path = ArrayList<Fix>()
    var drivenM = 0.0
        private set
    var startedAt = 0L
        private set
    var speedKmh = 0.0
        private set
    private var lastAt = 0L

    fun add(f: Fix) {
        if (f.accM != null && f.accM > MAX_ACC_M) return
        if (lastAt > 0 && f.t - lastAt > NEW_TRIP_MS) reset()
        if (startedAt == 0L) startedAt = f.t
        val prev = path.lastOrNull()
        if (prev != null) {
            val d = distanceM(prev.lat, prev.lon, f.lat, f.lon)
            val dt = (f.t - prev.t) / 1000.0
            if (dt <= 0) return
            if (d / dt > MAX_SPEED_MS) return // a position leap, not driving
            if (d < MIN_STEP_M) { // parked or crawling: keep the path short, still update speed
                speedKmh = (f.speedMs?.toDouble() ?: 0.0) * 3.6
                lastAt = f.t
                return
            }
            drivenM += d
        }
        speedKmh = (f.speedMs?.toDouble() ?: prev?.let { distanceM(it.lat, it.lon, f.lat, f.lon) / ((f.t - it.t) / 1000.0) } ?: 0.0) * 3.6
        path += f
        lastAt = f.t
        if (path.size > MAX_POINTS) thin()
    }

    /**
     * How the averages are counted (owner 2026-12-22: "1–2 km/h while I drive 25"): the page offers all three.
     * DRIVE: without stops of over 2 minutes and without the first slow minutes (garage, gate). ROLL: only while the
     * wheels turn. ALL: everything since the start, stops included.
     */
    enum class Count { DRIVE, ROLL, ALL }

    /** [whole trip, last 15 min] in km/h; NaN = nothing to count yet. For DRIVE and ROLL the 15 minutes are counted ones too. */
    fun averages(now: Long, how: Count): Pair<Double, Double> {
        if (startedAt == 0L || path.isEmpty()) return Double.NaN to Double.NaN
        val n = path.size; val m = DoubleArray(n + 1); val t = DoubleArray(n + 1) // steps; the last one = standing since the last point
        for (i in 1 until n) { m[i] = distanceM(path[i - 1].lat, path[i - 1].lon, path[i].lat, path[i].lon); t[i] = (path[i].t - path[i - 1].t) / 1000.0 }
        t[n] = ((now - path[n - 1].t) / 1000.0).coerceAtLeast(0.0)
        if (how != Count.ALL) {
            var i = 1
            // Out of the garage: counting starts with the first real driving, after 5 minutes in any case.
            while (i <= n && (if (i < n) path[i].t else now) - startedAt < SLOW_START_MS && (t[i] <= 0 || m[i] / t[i] < REAL_MS)) { m[i] = 0.0; t[i] = 0.0; i++ }
            // Standing: slow steps in a row belong together (a parked car's position wanders).
            while (i <= n) {
                if (t[i] <= 0 || m[i] / t[i] >= SLOW_MS) { i++; continue }
                var k = i; var secs = 0.0
                while (k <= n && (t[k] <= 0 || m[k] / t[k] < SLOW_MS)) secs += t[k++]
                if (secs > (if (how == Count.ROLL) 10.0 else LONG_STOP_S)) for (j in i until k) { m[j] = 0.0; t[j] = 0.0 }
                i = k
            }
        }
        var left = WINDOW_MS / 1000.0; var m15 = 0.0; var t15 = 0.0
        for (i in n downTo 1) { if (left <= 0) break; if (t[i] <= 0) continue; val part = minOf(1.0, left / t[i]); m15 += m[i] * part; t15 += t[i] * part; left -= t[i] }
        val kmh = { d: Double, s: Double -> if (s < 20) Double.NaN else d / s * 3.6 }
        return kmh(m.sum(), t.sum()) to kmh(m15, t15)
    }

    fun reset() {
        path.clear()
        drivenM = 0.0
        startedAt = 0L
        speedKmh = 0.0
    }

    /** Every other point of the older half: the map line stays light on a long day. */
    private fun thin() {
        val half = path.size / 2
        val kept = path.subList(0, half).filterIndexed { i, _ -> i % 2 == 0 } + path.subList(half, path.size)
        path.clear()
        path.addAll(kept)
    }

    companion object {
        const val WINDOW_MS = 15 * 60_000L
        const val NEW_TRIP_MS = 2 * 60 * 60_000L
        const val MAX_ACC_M = 50f
        const val MAX_SPEED_MS = 70.0 // 252 km/h
        const val MIN_STEP_M = 15.0
        const val SLOW_MS = 1.1 // 4 km/h
        const val REAL_MS = 4.2 // 15 km/h
        const val LONG_STOP_S = 120.0
        const val SLOW_START_MS = 5 * 60_000L
        const val MAX_POINTS = 4000

        fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = p2 - p1
            val dl = Math.toRadians(lon2 - lon1)
            val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}
