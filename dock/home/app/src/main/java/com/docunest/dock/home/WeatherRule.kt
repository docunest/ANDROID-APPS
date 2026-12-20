package com.docunest.dock.home

/**
 * What the status bar's weather pill shows (SPEC §2): only an icon plus a number, never words.
 *  - critical warning (thunderstorm, freezing rain, heavy snow) → warning icon + temperature range
 *  - rain likely (≥ 30 %) → rain icon, the highest chance in %, then the range
 *  - hot (≥ 25°) → sun + the highest temperature
 *  - otherwise → cloud + the range (one number when it doesn't change)
 * Pure: tested without a device.
 */
object WeatherRule {
    data class Hour(val label: String, val tempC: Double, val rainPct: Int, val code: Int)
    data class Pill(val icon: String, val short: String, val note: String)

    /** WMO weather codes that mean "don't drive into this without knowing". */
    private val WARN = mapOf(
        95 to "thunderstorm", 96 to "thunderstorm with hail", 99 to "thunderstorm with hail",
        66 to "freezing rain", 67 to "freezing rain", 56 to "freezing drizzle", 57 to "freezing drizzle",
        75 to "heavy snow", 86 to "heavy snow showers",
    )

    fun pill(hours: List<Hour>): Pill? {
        if (hours.isEmpty()) return null
        val lo = Math.round(hours.minOf { it.tempC }).toInt()
        val hi = Math.round(hours.maxOf { it.tempC }).toInt()
        val range = if (lo == hi) "$hi°" else "$lo–$hi°"
        val worst = hours.maxBy { it.rainPct }
        val warn = hours.firstOrNull { it.code in WARN }
        return when {
            warn != null -> Pill("warn", range, "Warning: ${WARN[warn.code]} at ${warn.label} · $range")
            worst.rainPct >= 30 -> Pill("rain", "${worst.rainPct}%  $range", "${worst.rainPct}% chance of rain around ${worst.label} · $range")
            hi >= 25 -> Pill("sun", "Max $hi°", "Hot: up to $hi° · $range")
            else -> Pill("cloud", range, range)
        }
    }
}
