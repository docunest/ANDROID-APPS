package com.docunest.dock.home.core.car

/**
 * Towing the caravan, the BMW's reversing camera only shows the caravan's nose, and the unit switches to it at every shift into reverse
 * (owner, 2026-12-28). Opening the DVR means "the caravan is on": for 20 min after it, the picture that was on screen is asked back as
 * soon as the unit says the camera came on. The unit may ignore that in reverse; then the camera simply stays, as before. Pure, tested.
 */
class CaravanCam {
    enum class Back { ANDROID, DVR }

    /** When the DVR was opened (time since power-on, ms); -1 = not this session. */
    var dvrAt = -1L; private set
    /** The DVR's picture is probably on screen. */
    var dvrShown = false; private set
    private var bmwShown = false
    /** The camera is on, since then. */
    var cameraAt = -1L; private set
    private val asked = ArrayDeque<Long>()

    fun restore(at: Long, now: Long) { if (at in 0..now) dvrAt = at }
    fun dvr(now: Long) { dvrAt = now; dvrShown = true; bmwShown = false }
    fun off() { dvrAt = -1; dvrShown = false; cameraAt = -1 }
    fun armed(now: Long) = dvrAt >= 0 && now - dvrAt in 0..KEEP_MS

    /** A message from the unit's controller; what to ask back at once, or null. */
    fun message(type: String, data: String, now: Long): Back? {
        val b = data.split('-').mapNotNull { it.toIntOrNull(16) }
        if (b.size < 2) return null
        if (type == "A1" && b[0] == 0x1A) {
            // Android's or the BMW's picture is on screen. Just after the DVR button it may still be about the picture before.
            if (now - dvrAt > SETTLE_MS || dvrAt < 0) { bmwShown = b[1] == 2; if (b[1] == 1) dvrShown = false }
            return null
        }
        if (type != "11" || b[0] !in 1..3) return null
        if (b[1] == 0) { cameraAt = -1; return null }
        if (cameraAt < 0) cameraAt = now
        return back(now)
    }

    /** Asked again a little later when the camera is still on. */
    fun again(now: Long): Back? = if (cameraAt >= 0) back(now) else null

    private fun back(now: Long): Back? {
        // The driver has the BMW's own screen open: leave it.
        if (!armed(now) || bmwShown && !dvrShown) return null
        while (asked.isNotEmpty() && now - asked.first() > 10_000) asked.removeFirst()
        // The unit insists: no blinking back and forth.
        if (asked.size >= MAX_IN_10_S) return null
        asked.addLast(now)
        return if (dvrShown) Back.DVR else Back.ANDROID
    }

    companion object {
        const val KEEP_MS = 20 * 60_000L
        const val SETTLE_MS = 3_000L
        const val MAX_IN_10_S = 4
    }
}
