package com.docunest.dock.home

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sun height over the horizon (NOAA's simple formulas, ±1 min for our use) and sunrise/sunset
 * where the car is, for the clock's sunrise and sunset page. Pure, offline.
 */
object Sun {
    /** Degrees above the horizon at [epochMs]. */
    fun elevation(lat: Double, lon: Double, epochMs: Long): Double {
        val jd = epochMs / 86_400_000.0 + 2440587.5
        val n = jd - 2451545.0
        val l = Math.toRadians((280.460 + 0.9856474 * n).mod(360.0))
        val g = Math.toRadians((357.528 + 0.9856003 * n).mod(360.0))
        val lambda = l + Math.toRadians(1.915) * sin(g) + Math.toRadians(0.020) * sin(2 * g)
        val eps = Math.toRadians(23.439 - 0.0000004 * n)
        val dec = asin(sin(eps) * sin(lambda))
        val ra = kotlin.math.atan2(cos(eps) * sin(lambda), cos(lambda))
        val gmst = (18.697374558 + 24.06570982441908 * n).mod(24.0)
        val ha = Math.toRadians(gmst * 15 + lon) - ra
        val phi = Math.toRadians(lat)
        return Math.toDegrees(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(ha)))
    }

    data class Day(val riseMs: Long?, val setMs: Long?, val polar: String?)

    /**
     * Sunrise and sunset (sun's top edge at the horizon, -0.833°) during the local day that starts at
     * [dayStartMs] (local midnight). Found by scanning in 2-min steps, then halving to the second.
     */
    fun day(lat: Double, lon: Double, dayStartMs: Long): Day {
        val h = -0.833
        var rise: Long? = null
        var set: Long? = null
        val step = 120_000L
        var t = dayStartMs
        var prev = elevation(lat, lon, t) - h
        val end = dayStartMs + 86_400_000L
        while (t < end) {
            val nt = t + step
            val cur = elevation(lat, lon, nt) - h
            if (prev < 0 && cur >= 0 && rise == null) rise = refine(lat, lon, t, nt, h)
            if (prev >= 0 && cur < 0 && set == null) set = refine(lat, lon, t, nt, h)
            prev = cur
            t = nt
        }
        val polar = if (rise == null && set == null) (if (elevation(lat, lon, dayStartMs + 43_200_000L) > h) "day" else "night") else null
        return Day(rise, set, polar)
    }

    private fun refine(lat: Double, lon: Double, a0: Long, b0: Long, h: Double): Long {
        var a = a0
        var b = b0
        val up = elevation(lat, lon, a) < h
        while (b - a > 1000) {
            val m = (a + b) / 2
            if ((elevation(lat, lon, m) < h) == up) a = m else b = m
        }
        return (a + b) / 2
    }
}
