package com.docunest.hike

/**
 * Which GPS fixes become part of the walked line. Standing still or a bad fix adds nothing (otherwise the distance grows
 * while resting), a car ride isn't a walk, and a jump the legs can't make is the gorge wall reflecting the signal.
 */
object TrackFilter {
    const val MAX_ACC = 35.0
    /** Between the gorge walls 35-60 m is all there is: after 20 s without a better one, a rough fix is worth more than a hole in the line. */
    const val ROUGH = 80.0; const val WAIT = 20_000L
    fun keep(last: Fix?, f: Fix, speed: Float?): Boolean {
        if ((speed ?: 0f) > 5f) return false
        if (f.acc > (if (last != null && f.t - last.t in WAIT..600_000) ROUGH else MAX_ACC)) return false
        // a long break, or a clock that was set back while the phone was off: start again
        if (last == null || f.t - last.t > 600_000 || last.t - f.t > 60_000) return true
        val d = f.metresTo(last); val s = (f.t - last.t) / 1000.0
        if (s <= 0 || d / s > 6) return false
        return d >= maxOf(5.0, f.acc * 0.6)
    }
}
