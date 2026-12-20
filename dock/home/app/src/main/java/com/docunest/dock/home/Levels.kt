package com.docunest.dock.home

/**
 * Dock's Wi-Fi and GPS levels (its WifiDot / GpsDot names, read through HomeLink) as the status
 * bar's lit arcs (SPEC §12): 3 = good, 2 = fair, 1 = weak, 0 = none. Pure, tested.
 */
object Levels {
    fun wifiBars(level: String?, rssi: Int): Int {
        val bySignal = when {
            rssi == 0 -> 3 // unknown strength: trust the level
            rssi >= -67 -> 3
            rssi >= -75 -> 2
            else -> 1
        }
        return when (level) {
            "ONLINE" -> bySignal
            "POOR" -> 1 // pings getting slow or lost: may drop soon
            "NO_INTERNET" -> 1
            else -> 0 // joining, kicked, lost, off, Dock not running
        }
    }

    fun gpsBars(level: String?): Int = when (level) {
        "GREAT" -> 3
        "GOOD" -> 2
        "WEAK", "EMULATED" -> 1
        else -> 0
    }

    /** Short word for the Wi-Fi/GPS pages: no long sentences while driving. */
    fun word(bars: Int, known: Boolean): String = when {
        !known -> "Unknown"
        bars >= 3 -> "Good"
        bars == 2 -> "Fair"
        bars == 1 -> "Weak"
        else -> "None"
    }
}
