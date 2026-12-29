package com.docunest.hike

/**
 * Which GPS fixes become part of the walked line. Standing still or a bad fix adds nothing (otherwise the distance grows
 * while resting), a car ride isn't a walk, and a jump the legs can't make is the gorge wall reflecting the signal.
 */
object TrackFilter {
    const val MAX_ACC = 35.0
    fun keep(last: Fix?, f: Fix, speed: Float?): Boolean {
        if (f.acc > MAX_ACC || (speed ?: 0f) > 5f) return false
        // a long break, or a clock that was set back while the phone was off: start again
        if (last == null || f.t - last.t > 600_000 || last.t - f.t > 60_000) return true
        val d = f.metresTo(last); val s = (f.t - last.t) / 1000.0
        if (s <= 0 || d / s > 6) return false
        return d >= maxOf(5.0, f.acc * 0.6)
    }
}
