package com.docunest.dock.home.core.car

/**
 * The parked test "Reversing camera with raw data" (owner, 2026-12-29): counts shifts into reverse where the camera came and went while
 * the raw data ran. A shift counts only when raw was arriving just before it. Times in ms since power-on. Pure: tested.
 */
class ReverseCount(private val need: Int = 10) {
    var good = 0; private set
    /** Not counted: raw wasn't running when the camera came on. */
    var skipped = 0; private set
    var stuckAt = -1L; private set
    /** Raw messages that still came after the camera was on: the longest, ms. */
    var worstStop = 0L; private set
    private var onAt = -1L
    private var counts = false
    private var lastRaw = -1L
    val passed get() = good >= need && stuckAt < 0
    val over get() = passed || stuckAt >= 0

    fun ready(now: Long) = lastRaw >= 0 && now - lastRaw < 1_000 && onAt < 0

    fun raw(now: Long) { lastRaw = now; if (onAt >= 0) worstStop = maxOf(worstStop, now - onAt) }

    fun message(type: String, data: String, now: Long) {
        if (type != "11" || over) return
        val b = data.split('-').mapNotNull { it.toIntOrNull(16) }
        if (b.size < 2 || b[0] !in 1..3) return
        if (b[1] == 1) { if (onAt < 0) { counts = ready(now); onAt = now } }
        else if (b[1] == 0 && onAt >= 0) { onAt = -1; if (counts) good++ else skipped++ }
    }

    fun tick(now: Long) { if (!over && onAt >= 0 && now - onAt > STUCK_MS) stuckAt = now }

    fun say(now: Long): String = when {
        passed -> "PASSED: the camera went away $good of $need times"
        stuckAt >= 0 -> "FAILED after $good good ones: the camera stayed on. The raw data is off again. If the BMW's picture stays, restart the unit"
        onAt >= 0 -> "Camera on. Back to P after about 5 seconds"
        ready(now) -> "$good of $need done. Ready: shift into R"
        lastRaw < 0 -> "Starting the raw data…"
        else -> "$good of $need done. Wait in P…"
    }

    companion object { const val STUCK_MS = 30_000L }
}
