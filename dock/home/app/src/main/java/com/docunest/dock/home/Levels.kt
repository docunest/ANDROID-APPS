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
    /**
     * The Wi-Fi icon (owner, 2026-12-26): three states that can't be mixed up, and why when it's down.
     * ok = green, issues = amber (internet works, but the link is poor), down = red, off = grey. [why] for "down":
     * phone = connected to the phone but it has no internet · joining = hotspot visible, connecting · fixing = Bluetooth kick
     * running · you = the phone isn't on Bluetooth (or didn't come back after a kick): only the owner can switch its hotspot on
     * · paused = Bluetooth paused by the owner · searching = nothing visible, waiting for the next kick.
     */
    class WifiState(val state: String, val why: String, val text: String)
    fun wifiState(level: String?, btModule: Boolean, btPhone: Boolean, kicking: Boolean, kickNotBack: Boolean, paused: Boolean, downS: Long, cell: Boolean? = null): WifiState = when (level) {
        null -> WifiState("unknown", "", "Not known: the background part isn't answering")
        "ONLINE" -> WifiState("ok", "", "Internet works")
        "POOR" -> WifiState("issues", "", "Internet works, but the link is poor")
        "OFF" -> WifiState("off", "", "Wi-Fi is switched off")
        "NO_INTERNET" -> WifiState("down", "phone", if (cell == false) "Dead spot: no mobile network here, the phone has no internet either"
            else "Connected to the phone, but the phone has no internet")
        "JOINING" -> WifiState("down", "joining", "The hotspot is visible, connecting")
        else -> when {
            kicking || level == "KICKED" && !kickNotBack -> WifiState("down", "fixing", "Waking the phone's hotspot over Bluetooth")
            // The unit's own 4G hears no network: the iPhone can't have data here either, nothing to touch (2026-12-28).
            cell == false && !kickNotBack -> WifiState("down", "searching", "Dead spot: no mobile network here, waiting")
            paused -> WifiState("down", "paused", "Bluetooth is paused, so the hotspot can't be woken")
            btModule && (kickNotBack || !btPhone && downS >= 20) -> WifiState("down", "you",
                if (kickNotBack) "The phone didn't come back on Bluetooth after the kick: switch its Bluetooth or hotspot on"
                else "The phone isn't on the car's Bluetooth: switch its Bluetooth or hotspot on")
            else -> WifiState("down", "searching", "No hotspot in range, waiting to try again")
        }
    }

    fun word(bars: Int, known: Boolean): String = when {
        !known -> "Unknown"
        bars >= 3 -> "Good"
        bars == 2 -> "Fair"
        bars == 1 -> "Weak"
        else -> "None"
    }
}
