package com.docunest.dock.home

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The journey as Car home sees it: driven path, km driven, speed, and the average speed over the
 * last 15 minutes (distance covered in that window ÷ the window, so a short stop doesn't drop it to
 * zero). Pure: fed GPS fixes, tested without a device.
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

    /** km/h over the last 15 min (or since the trip started, if shorter). */
    fun avg15Kmh(now: Long): Double {
        if (path.size < 2) return 0.0
        val from = now - WINDOW_MS
        var m = 0.0
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            if (b.t <= from) continue
            // Only the part of a step inside the window counts. A long step (Car home was restarted and
            // its saved path ended far back, or the fix stream paused) would otherwise put kilometres
            // driven earlier into the last 15 minutes: 111 km/h towing at 90 (owner, 2026-12-20).
            val share = if (a.t >= from || b.t <= a.t) 1.0 else (b.t - from).toDouble() / (b.t - a.t)
            m += distanceM(a.lat, a.lon, b.lat, b.lon) * share
        }
        val span = min(WINDOW_MS, now - startedAt).coerceAtLeast(60_000L)
        return m / (span / 1000.0) * 3.6
    }

    /** km/h over the whole trip: km driven ÷ time since it started (stops included, like a car's trip computer). */
    fun avgKmh(now: Long): Double {
        if (startedAt == 0L || path.size < 2) return 0.0
        val secs = maxOf(60.0, (now - startedAt) / 1000.0)
        return drivenM / secs * 3.6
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
