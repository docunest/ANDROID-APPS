package com.docunest.dock.home.core

/**
 * Has the car left the line on the map? (Owner, 2026-12-23: after a detour the map kept the old way. Before, it took 700 m
 * and a minute.) Pure: [step] with every fix, about every 5 s; it answers why a new route is due, or null.
 */
class OffRoute {
    private var offSince = 0L
    private var far = 0.0
    private var lineAt = 0L
    private var askedAt = 0L

    fun asked(now: Long) { askedAt = now; offSince = 0L }

    /** [builtAt]: which line this is about; a new one starts afresh. */
    fun step(now: Long, offM: Double, alongM: Double, accuracyM: Double, speedMs: Double, toDestM: Double, builtAt: Long): String? {
        if (builtAt != lineAt) { lineAt = builtAt; far = alongM; offSince = 0L }
        // The line is simplified to 25 m and GPS has its own error; standing still says nothing, and car parks at the end aren't roads.
        if (speedMs < 2.0 || toDestM < NEAR_M) { offSince = 0L; return null }
        val off = offM > LIMIT_M + accuracyM.coerceIn(0.0, 40.0)
        if (!off) {
            offSince = 0L
            if (alongM > far) far = alongM
            if (far - alongM < BACK_M) return null
            if (now - askedAt < AGAIN_MS) return null
            val back = far - alongM; far = alongM
            return "driving back along the route (${back.toInt()} m)"
        }
        if (offSince == 0L) offSince = now
        if (now - offSince < HOLD_MS || now - askedAt < AGAIN_MS) return null
        offSince = 0L
        return "off the route by ${offM.toInt()} m"
    }

    companion object {
        const val LIMIT_M = 60.0
        const val HOLD_MS = 7_000L
        const val AGAIN_MS = 20_000L
        const val BACK_M = 300.0
        const val NEAR_M = 250.0
    }
}
