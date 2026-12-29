package com.docunest.dock.home.core.car

import com.docunest.dock.home.core.RouteGeo
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Which position the apps get when the unit's GPS is missing or worse than [GOOD_M] (owner, 2026-12-26):
 * the unit's GPS → the car's own GPS → worked out from speed and route (tunnels) → last saved one (ParkedPosition, cold start only).
 * While we give a position Android pauses the real chip, so it must get [LOOK_MS] to show itself: during an estimate every [HOLD_MS];
 * on the car's GPS, which is as good, only standing or after [CAR_HOLD_MS] (owner, 2026-12-28: no pauses in long tunnels). Pure, once a second.
 */
class BackupLogic {
    /** Chosen on the GPS page (owner, 2026-12-26): only the unit's, the order above, or the car's whenever it arrives (else the unit's). */
    enum class Source { KSW, AUTO, BMW }

    enum class State { REAL, CAR, TUNNEL, LOOKING }

    var state = State.REAL; private set
    var why = "The unit's GPS"; private set
    private var badSince = -1L
    private var since = 0L
    private var startedAt = 0L
    private var before = State.REAL
    /** Gave up: wait for one good real fix before helping again. */
    private var tired = false
    private var carSince = -1L

    /** [realAt]: when the last real fix came (same clock as [t]); [canReckon]: known start, direction and speed, moving. */
    fun tick(t: Long, realAt: Long, realAcc: Float?, carGps: Boolean, canReckon: Boolean, errorM: Double, source: Source = Source.AUTO, still: Boolean = false): State {
        if (source == Source.KSW) { if (state != State.REAL) stop("Only the unit's GPS"); why = "Only the unit's GPS"; return state }
        // The car's receiver is a separate one: no pauses to look for the unit's.
        if (source == Source.BMW) {
            if (carGps) {
                if (carSince < 0) carSince = t
                if (state != State.CAR && t - carSince >= WAIT_MS) begin(State.CAR, t, "The BMW's GPS")
                return state
            }
            // Not arriving (raw data off, link lost): as in Auto, so a tunnel still gets the estimate.
            carSince = -1
            if (state == State.CAR && fresh(t, realAt, realAcc)) stop(NO_BMW) else auto(t, realAt, realAcc, false, canReckon, errorM, still)
            if (state == State.REAL) why = NO_BMW
            return state
        }
        return auto(t, realAt, realAcc, carGps, canReckon, errorM, still)
    }

    private fun auto(t: Long, realAt: Long, realAcc: Float?, carGps: Boolean, canReckon: Boolean, errorM: Double, still: Boolean): State {
        val good = fresh(t, realAt, realAcc)
        when (state) {
            State.REAL -> {
                // The unit's fixes come every second: the car's takes over before the apps notice. Also at power-on, before the unit has any.
                if (carGps && (realAt == 0L || t - realAt > SWAP_MS)) { begin(State.CAR, t, "The car's own GPS"); return state }
                if (good) { badSince = -1; tired = false; why = "The unit's GPS"; return state }
                if (badSince < 0) badSince = t
                if (t - badSince < WAIT_MS || realAt == 0L && !carGps) return state
                if (carGps) begin(State.CAR, t, "The car's own GPS") else if (canReckon && !tired) begin(State.TUNNEL, t, "No GPS: from speed and route")
            }
            State.CAR, State.TUNNEL -> {
                if (state == State.TUNNEL && carGps) return enter(State.CAR, t, "The car's own GPS")
                if (state == State.CAR && !carGps) return if (canReckon) enter(State.TUNNEL, t, "No GPS: from speed and route") else stop("The car's GPS stopped")
                if (state == State.TUNNEL && (errorM > MAX_ERROR_M || t - startedAt > MAX_MS)) { tired = true; return stop("Too long without GPS to be sure") }
                if (state == State.TUNNEL && !canReckon) { tired = true; return stop("No speed or direction any more") }
                if (t - since >= (if (state == State.TUNNEL || still) HOLD_MS else CAR_HOLD_MS)) { before = state; enter(State.LOOKING, t, "Looking for the unit's GPS…") }
            }
            State.LOOKING -> when {
                realAt > since && (good || before == State.TUNNEL) -> stop("The unit's GPS is back")
                t - since >= LOOK_MS -> enter(before, t, if (before == State.CAR) "The car's own GPS" else "No GPS: from speed and route")
            }
        }
        return state
    }

    private fun fresh(t: Long, realAt: Long, realAcc: Float?) = realAt > 0 && t - realAt <= FRESH_MS && (realAcc ?: 999f) <= GOOD_M
    private fun begin(s: State, t: Long, w: String) { startedAt = t; enter(s, t, w) }
    private fun enter(s: State, t: Long, w: String): State { state = s; since = t; why = w; return s }
    fun stop(w: String): State { state = State.REAL; badSince = -1; why = w; return state }

    companion object {
        const val NO_BMW = "The BMW's GPS isn't arriving: using the unit's"
        const val GOOD_M = 50f
        const val FRESH_MS = 3_500L
        const val WAIT_MS = 3_000L
        const val SWAP_MS = 2_500L
        const val HOLD_MS = 20_000L
        const val CAR_HOLD_MS = 10 * 60_000L
        const val LOOK_MS = 5_000L
        const val MAX_ERROR_M = 600.0
        const val MAX_MS = 15 * 60_000L
    }
}

/** Moves on from the last good fix: along the route when the car was on it, else straight ahead (only a short way). */
class Reckon(private var lat: Double, private var lng: Double, private var bearing: Double, private val acc: Double,
             private val rLat: DoubleArray? = null, private val rLng: DoubleArray? = null, private val cum: DoubleArray? = null) {
    data class At(val lat: Double, val lng: Double, val bearing: Double, val errorM: Double)

    private var along = -1.0
    var gone = 0.0; private set
    val onRoute get() = along >= 0

    init {
        if (rLat != null && rLng != null && cum != null && rLat.size > 1) {
            val p = RouteGeo.project(rLat, rLng, cum, lat, lng)
            if (p.off < 60 && turn(course(p.along), bearing) < 60) along = p.along
        }
    }

    private fun course(m: Double): Double {
        val a = RouteGeo.pointAt(rLat!!, rLng!!, cum!!, m - 5); val b = RouteGeo.pointAt(rLat, rLng, cum, m + 15)
        return bearingOf(a.first, a.second, b.first, b.second)
    }

    fun move(m: Double): At {
        gone += m
        if (along >= 0) {
            along += m
            if (along < cum!!.last()) {
                val p = RouteGeo.pointAt(rLat!!, rLng!!, cum, along)
                lat = p.first; lng = p.second; bearing = course(along)
            }
        } else {
            val r = Math.toRadians(bearing)
            lat += m * cos(r) / 111_195
            lng += m * sin(r) / (111_195 * cos(Math.toRadians(lat)))
        }
        return now()
    }

    fun now() = At(lat, lng, bearing, acc + gone * if (along >= 0) 0.03 else 0.25)

    companion object {
        fun bearingOf(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double =
            (Math.toDegrees(kotlin.math.atan2((bLng - aLng) * cos(Math.toRadians(aLat)), bLat - aLat)) + 360) % 360
        fun turn(a: Double, b: Double): Double = abs((a - b + 540) % 360 - 180)
    }
}
