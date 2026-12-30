package com.docunest.hike

/**
 * Which GPS fixes become part of the walked line. Standing still or a bad fix adds nothing (otherwise the distance grows
 * while resting), a car ride isn't a walk, and a jump the legs can't make is the gorge wall reflecting the signal.
 */
object TrackFilter {
    const val MAX_ACC = 35.0
    /** Between the gorge walls 35-60 m is all there is: after 20 s without a better one, a rough fix is worth more than a hole in the line. */
    const val ROUGH = 80.0; const val WAIT = 20_000L
    /**
     * Campsite: he draws by walking in circles a few metres wide, so every fix is averaged with where he was heading for
     * (a one-value Kalman filter per axis) and points are kept every 2.5 m. Standing still holds the dot still.
     */
    class Fine {
        private var at: Fix? = null; private var v = 0.0; private var bad = 0
        fun smooth(f: Fix, speed: Float?): Fix {
            val p = at; val s = if (p == null) 0.0 else (f.t - p.t) / 1000.0
            if (p == null || s <= 0 || s > 20) return start(f)
            // far from where he can be: a reflection, unless it stays there
            if (f.metresTo(p) > 12 + 3 * s + f.acc) { if (++bad < 4) return p.copy(t = f.t).also { at = it }; return start(f) }
            bad = 0; val still = speed != null && speed < 0.3f
            v += (if (still) 0.05 else 1.4) * s; val r = maxOf(f.acc, 2.0).let { it * it } * 0.5; val k = v / (v + r); v *= 1 - k
            return f.copy(lon = p.lon + (f.lon - p.lon) * k, lat = p.lat + (f.lat - p.lat) * k).also { at = it }
        }
        private fun start(f: Fix): Fix { bad = 0; v = f.acc * f.acc * 0.5; at = f; return f }
        fun keep(last: Fix?, f: Fix): Boolean {
            if (f.acc > 25) return false
            if (last == null || f.t - last.t > 600_000 || last.t - f.t > 60_000) return true
            return f.t > last.t && f.metresTo(last) >= 2.5
        }
    }
    /** Driving: 20 km/h and more for 45 s, with no walking pace (under 7) between. One fast fix is only a reflection. */
    class Car {
        private var since = 0L
        fun feed(t: Long, speed: Float?, acc: Double): Boolean {
            if (speed == null || acc > MAX_ACC) return false
            if (speed < 2f) since = 0 else if (speed > 5.5f && since == 0L) since = t
            return since > 0 && t - since >= 45_000 && speed > 5.5f
        }
    }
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
