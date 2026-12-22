package com.docunest.dock.home

/** When to give a freshly started Waze its destination back after the car was switched on. */
object Restore {
    enum class Step { WAIT, SEND, DROP }
    private const val OLD_MS = 6 * 3_600_000L
    private const val GIVE_UP_MS = 20 * 60_000L
    /** Switched on again this close to it: we've been there (parked at the shop, not on its point). */
    const val THERE_M = 1_000.0

    /**
     * [now] the unit's clock, which can still be years behind; [at] when the destination was set; [gps] a real fix;
     * [leftM] straight line to it, null = position unknown; [waitedMs] since Waze started.
     */
    fun step(now: Long, at: Long, online: Boolean, gps: Boolean, leftM: Double?, waitedMs: Long): Step = when {
        waitedMs > GIVE_UP_MS -> Step.DROP
        leftM != null && leftM < THERE_M -> Step.DROP
        now < at - 60_000 -> Step.WAIT // clock not set yet
        now - at > OLD_MS -> Step.DROP
        online && gps -> Step.SEND
        else -> Step.WAIT
    }
}
