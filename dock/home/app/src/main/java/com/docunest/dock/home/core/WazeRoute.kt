package com.docunest.dock.home.core

/**
 * What Waze's own log says about its route: which one it is and how long. It doesn't write the line itself, so the map's line
 * comes from our router, which picks the way that's as long as Waze's. A new route id = Waze has chosen another way.
 */
object WazeRoute {
    private val ID = Regex("""alternativeRouteUuid='([0-9a-fA-F-]{8,})'""")
    private val LENGTH = Regex("""totalLengthMeters=(\d+)""")
    @Volatile private var id = ""
    @Volatile private var length = 0
    @Volatile private var at = 0L

    /** Waze is guiding a route: it writes "distance_to_next_turn" every few seconds while it has one, also without internet. */
    @Volatile private var guidingAt = 0L
    fun guiding(now: Long = System.currentTimeMillis()) = guidingAt > 0 && now - guidingAt in 0..60_000

    /** Every line of Waze's log (Police reads it, every 2 s). */
    fun line(l: String, now: Long = System.currentTimeMillis()) {
        if (l.contains("distance_to_next_turn=")) { guidingAt = now; return }
        if (!l.contains("OnlineRoute(route=Route(")) return
        val i = ID.find(l)?.groupValues?.get(1) ?: return
        val m = LENGTH.find(l)?.groupValues?.get(1)?.toIntOrNull() ?: return
        if (i == id) return // the same route said again, later on the way: not its length from here
        id = i; length = m; at = now
        runCatching { DebugLog.log("TRIP", "Waze's route: $m m") }
    }

    /** Its length, while it's fresh enough to be the length from here. */
    fun lengthM(now: Long): Int? = length.takeIf { at > 0 && now - at in 0..60_000 && it > 0 }

    fun changedSince(builtAt: Long, now: Long): String? = "Waze chose another way".takeIf { at > builtAt + 3_000 && now - at < 60_000 }
}
