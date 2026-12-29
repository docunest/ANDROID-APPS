package com.docunest.dock.home.core.car

/** The car's doors and locks in one message (raw 2FC): byte 0 = locks, byte 1 = open doors. Pure. */
object Locks {
    data class State(val lock: String?, val open: List<String>)
    fun read(d: IntArray): State? = if (d.size < 2) null else State(
        when (d[0]) { 0x81 -> "unlocked"; 0x82 -> "locked"; 0x83, 0x84, 0x11, 0x13 -> "partly"; else -> null },
        listOf(0x01 to "front door", 0x04 to "front door", 0x10 to "rear door", 0x40 to "rear door").filter { d[1] and it.first != 0 }.map { it.second }.let { l -> if (l.size > l.toSet().size) l.groupBy { it }.map { (k, v) -> if (v.size > 1) "both ${k}s" else k } else l })
}

/**
 * When the phone's "where is the car" page needs news: the engine has gone off, then every change of locks and doors while the unit still
 * lives, and once when it drives again. Pure, tested.
 */
class ParkedRule {
    enum class Send { PARKED, DRIVING }
    private var ran = false; private var offAt = -1L
    private var told: Locks.State? = null; private var seen: Locks.State? = null; private var seenAt = 0L
    private var parked = false; private var movingTold = false

    fun step(t: Long, engine: Boolean, kmh: Double, locks: Locks.State?): Send? {
        if (locks != seen) { seen = locks; seenAt = t }
        if (engine) {
            ran = true; offAt = -1; parked = false
            if (kmh > 5 && !movingTold) { movingTold = true; return Send.DRIVING }
            return null
        }
        if (!ran || kmh > 1) return null
        if (offAt < 0) offAt = t
        // The page has "on the move" at every new parking, also after the unit alone was restarted.
        if (!parked) { if (t - offAt < 3_000) return null; parked = true; movingTold = false; told = locks; return Send.PARKED }
        if (locks != null && locks != told && t - seenAt >= 1_500) { told = locks; return Send.PARKED }
        return null
    }
}
