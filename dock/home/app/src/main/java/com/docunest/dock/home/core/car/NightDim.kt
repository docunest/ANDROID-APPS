package com.docunest.dock.home.core.car

import com.docunest.dock.home.Sun

/**
 * How bright the unit's screen should be (owner, 2026-12-29: "by default 100 %, unless it's pitch dark … dim it by 10 %, and then slightly
 * more"). From the sun's height where the car is, never from the headlights: those are also on in tunnels, at dawn and when towing. Pure.
 */
object NightDim {
    /** Still some light in the sky (end of civil twilight, about 30 min after sunset). */
    private const val LIGHT = -6.0
    private const val ALMOST = -9.0
    /** The horizon is gone: pitch dark, about 1 h after sunset. */
    private const val DARK = -12.0

    /** Percent: 100 until the light goes, 90 when it's almost dark, 80 when it's dark; in steps of 2, so nobody sees it change. */
    fun percent(sunDeg: Double): Int {
        val p = when {
            sunDeg >= LIGHT -> 100.0
            sunDeg >= ALMOST -> 100 - 10 * (LIGHT - sunDeg) / (LIGHT - ALMOST)
            sunDeg >= DARK -> 90 - 10 * (ALMOST - sunDeg) / (ALMOST - DARK)
            else -> 80.0
        }
        return Math.round(p / 2).toInt() * 2
    }

    fun at(lat: Double, lon: Double, ms: Long) = percent(Sun.elevation(lat, lon, ms))
}
