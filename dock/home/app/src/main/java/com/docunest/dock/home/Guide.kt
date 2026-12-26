package com.docunest.dock.home

import kotlin.math.abs
import kotlin.math.max

/**
 * Turn by turn along a route worked out on the unit: where on it the car is, the next turn, when to say it, when the
 * car has left it, when it's there. Pure, tested.
 */
class Guide(val route: Route) {
    class Turn(val index: Int, val cmd: Int, val exit: Int)
    class Route(val lat: DoubleArray, val lng: DoubleArray, val seconds: Double, turns: List<Turn>, val risks: List<Risk> = emptyList()) {
        val way = ExploreRule.Way(lat, lng)
        val lengthM get() = way.lengthM
        val turns = turns.filter { it.cmd != 1 && it.cmd != 100 && it.index in lat.indices } // 1 = straight on, 100 = the end
    }
    class Now(val lat: Double, val lng: Double, val bearing: Double?, val alongM: Double, val leftM: Double, val leftS: Double, val turn: Turn?, val turnM: Double, val then: Turn?, val off: Boolean, val arrived: Boolean, val say: String?)

    private var along = 0.0
    private var offSince = 0L
    private var said = HashSet<String>()
    private var arrived = false

    fun fix(lat: Double, lng: Double, accM: Double, speedKmh: Double, bearing: Double?, at: Long): Now {
        // Near where it was last: a town's loops pass the same spot twice.
        val p = near(lat, lng, along - 60, along + max(250.0, speedKmh * 8), bearing).takeIf { it != null && it.offM < 60 } ?: near(lat, lng, 0.0, Double.MAX_VALUE, bearing)
        val offM = p?.offM ?: Double.MAX_VALUE; val wide = max(45.0, accM * 1.5)
        val onIt = offM <= wide
        if (onIt) { along = p!!.alongM; offSince = 0L } else if (offSince == 0L) offSince = at
        val off = !onIt && at - offSince >= 5_000 && speedKmh > 8
        val left = max(0.0, route.lengthM - along)
        val end = Trip.distanceM(lat, lng, route.lat.last(), route.lng.last())
        if (left < 40 || (left < 150 && end < 35)) arrived = true
        val i = route.turns.indexOfFirst { route.way.cum[it.index] > along + 3 }
        val turn = route.turns.getOrNull(i); val turnM = turn?.let { route.way.cum[it.index] - along } ?: left
        val then = route.turns.getOrNull(i + 1)?.takeIf { turn != null && route.way.cum[it.index] - route.way.cum[turn.index] < 250 }
        val on = if (onIt) route.way.at(along) else null
        return Now(on?.first ?: lat, on?.second ?: lng, if (onIt && speedKmh < 8 || bearing == null) p?.bearing ?: bearing else bearing, along, left,
            route.seconds * left / max(1.0, route.lengthM), turn, turnM, then, off, arrived, say(turn, turnM, then, speedKmh, onIt))
    }

    private fun near(lat: Double, lng: Double, fromM: Double, toM: Double, bearing: Double?): ExploreRule.Way.On? {
        val w = route.way; var best: ExploreRule.Way.On? = null; var cost = Double.MAX_VALUE
        for (i in 0 until w.size - 1) {
            if (w.cum[i + 1] < fromM) continue; if (w.cum[i] > toM) break
            val o = w.segment(i, lat, lng) ?: continue
            // The other carriageway is as near, but points the other way.
            val c = o.offM + (if (bearing != null && ExploreRule.turn(bearing, o.bearing) > 100) 40 else 0)
            if (c < cost) { cost = c; best = o }
        }
        return best
    }

    /** Twice per turn: early enough to change lanes, and right before it. */
    private fun say(t: Turn?, m: Double, then: Turn?, kmh: Double, onIt: Boolean): String? {
        if (arrived) return if (said.add("end")) "You have arrived" else null
        if (t == null || !onIt) return null
        val near = max(35.0, kmh / 3.6 * 5); val early = if (kmh > 80) 1_000.0 else if (kmh > 45) 500.0 else 200.0
        val what = words(t) + (then?.let { ", then ${words(it).replaceFirstChar(Char::lowercase)}" } ?: "")
        if (m <= near) return if (said.add("n${t.index}")) { said.add("e${t.index}"); what } else null
        if (m <= early && m > near * 1.6 && said.add("e${t.index}")) return "In ${spoken(m)}, ${words(t).replaceFirstChar(Char::lowercase)}"
        return null
    }

    companion object {
        /** BRouter's commands (VoiceHint). */
        fun words(t: Turn) = when (t.cmd) {
            2 -> "Turn left"; 3 -> "Turn slightly left"; 4 -> "Turn sharp left"; 5 -> "Turn right"; 6 -> "Turn slightly right"; 7 -> "Turn sharp right"
            8 -> "Keep left"; 9 -> "Keep right"; 10, 11, 15 -> "Make a U-turn"
            13, 14 -> "At the roundabout take the ${nth(abs(t.exit))} exit"
            17 -> "Take the exit on the left"; 18 -> "Take the exit on the right"; else -> "Continue"
        }
        private fun nth(n: Int) = when (n) { 0, 1 -> "first"; 2 -> "second"; 3 -> "third"; 4 -> "fourth"; 5 -> "fifth"; else -> "${n}th" }
        fun spoken(m: Double) = if (m >= 950) "one kilometre".takeIf { m < 1_250 } ?: "%.0f kilometres".format(java.util.Locale.US, m / 1000) else "${Math.round(m / 50).coerceAtLeast(1) * 50} metres"
    }
}

/** Which way the car moves, from where it was: for when the GPS gives no heading. Pure, tested. */
class Course {
    private var from: Pair<Double, Double>? = null
    private var course: Double? = null
    fun fix(lat: Double, lng: Double): Double? {
        val f = from ?: run { from = lat to lng; return course }
        val m = Trip.distanceM(f.first, f.second, lat, lng)
        if (m < 8) return course
        val dx = (lng - f.second) * Math.cos(Math.toRadians(lat)); val dy = lat - f.first
        course = if (m > 300) null else (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360 // a GPS jump says nothing
        from = lat to lng
        return course
    }
}

/** Backup navigation or Waze: when to offer which (owner, 2026-12-22: only ever a question). Pure, tested. */
class BackupOffer {
    private var askedAt = 0L; private var asked = ""; private var refused = ""
    private var onlineSince = 0L; private var wasOffline = false; private var stay = false

    /** A place was chosen: the question "Waze has no internet, navigate without it?" is due if there's none within a minute. */
    fun chosen(key: String, at: Long) { asked = key; askedAt = at; refused = "" }
    fun refuse() { refused = asked }
    fun started() { stay = false; wasOffline = false; onlineSince = 0L; asked = "" }
    fun stay() { stay = true }

    enum class Ask { NONE, BACKUP, WAZE }
    /** [wazeGuiding]: Waze already has a route (its own, kept without internet): never offer the backup then (owner, 2026-12-26). */
    fun tick(online: Boolean, navigating: Boolean, at: Long, wazeGuiding: Boolean = false): Ask {
        if (!online) { onlineSince = 0L; wasOffline = true; stay = false } else if (onlineSince == 0L) onlineSince = at
        if (navigating) return if (online && !stay && at - onlineSince >= 20_000) Ask.WAZE else Ask.NONE
        if (wazeGuiding) return Ask.NONE
        return if (!online && asked.isNotEmpty() && asked != refused && at - askedAt < 10 * 60_000L) Ask.BACKUP else Ask.NONE
    }
}
