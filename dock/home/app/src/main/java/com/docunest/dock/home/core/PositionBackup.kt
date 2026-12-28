package com.docunest.dock.home.core

import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.docunest.dock.home.core.car.BackupLogic
import com.docunest.dock.home.core.car.Reckon

/**
 * A position for Waze and the others when the unit's GPS is gone or worse than 50 m: the car's own GPS, else worked out from the
 * car's speed along the route (tunnels). Rules: [BackupLogic]. The last saved position ([ParkedPosition]) stays below both.
 * Ticked once a second by [CarFeed] on its own thread.
 */
object PositionBackup {
    private val logic = BackupLogic()
    private var good: Location? = null
    private var last: Location? = null
    private var from: Location? = null
    private var reckon: Reckon? = null
    private var carFrom: Pair<Double, Double>? = null
    private var carBearing: Float? = null
    private var tickAt = 0L
    @Volatile var mocking = false; private set
    @Volatile var state = BackupLogic.State.REAL; private set
    @Volatile var why = "The unit's GPS"; private set
    @Volatile var problem = ""; private set
    @Volatile private var stopFor: String? = null
    @Volatile private var grantTried = false
    val holdsGps get() = state != BackupLogic.State.REAL

    private fun prefs(c: Context) = c.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
    /** "posBackup" was the on/off switch before the three choices. */
    fun source(c: Context): BackupLogic.Source = prefs(c).getString("gpsSource", null)?.let { s -> BackupLogic.Source.entries.find { it.name == s } }
        ?: if (prefs(c).getBoolean("posBackup", true)) BackupLogic.Source.AUTO else BackupLogic.Source.KSW
    fun setSource(c: Context, name: String): Boolean {
        val s = BackupLogic.Source.entries.find { it.name == name } ?: return false
        prefs(c).edit().putString("gpsSource", s.name).apply()
        DebugLog.log("BACKUP", "GPS chosen: $s")
        if (s == BackupLogic.Source.KSW) endParked("Only the unit's GPS")
        return true
    }
    private fun endParked(why: String) { if (ParkedPosition.holdsGps) Handler(Looper.getMainLooper()).post { ParkedPosition.stop(why) } }

    /** From any thread; done at the next tick. */
    fun stop(reason: String) { if (holdsGps) stopFor = reason }

    /** [speedKmh] null = the car's speed isn't known right now. */
    fun tick(app: Context, speedKmh: Double?) {
        val now = SystemClock.elapsedRealtime()
        val dt = if (tickAt == 0L) 0.0 else ((now - tickAt) / 1000.0).coerceIn(0.0, 3.0)
        tickAt = now
        GpsWatch.lastFix?.let { learn(it) }
        val asked = stopFor
        val source = source(app)
        val car = CarFeed.carGps()
        if (source != BackupLogic.Source.KSW && car != null) endParked("The BMW's GPS")
        if (asked != null || ParkedPosition.holdsGps || GpsDoctor.running || CarFeed.recording) { // recording: only what the units really say
            stopFor = null
            if (logic.state != BackupLogic.State.REAL) { logic.stop(asked ?: "The unit's GPS"); settle(app) }
            return
        }
        val g = good
        val goodAge = if (g == null) Long.MAX_VALUE else now - g.elapsedRealtimeNanos / 1_000_000
        // Starting needs a fresh fix with a direction, a moving car and no real fix at all (a rough one is still better than a guess).
        val can = speedKmh != null && (reckon != null || goodAge < 20_000 && speedKmh >= 10 && now - GpsWatch.lastFixAt > BackupLogic.FRESH_MS)
        reckon?.move((speedKmh ?: 0.0) / 3.6 * dt)
        logic.tick(now, GpsWatch.lastFixAt, GpsWatch.lastAccuracy, car != null, can, reckon?.now()?.errorM ?: 0.0, source, speedKmh != null && speedKmh < 1)
        if (logic.state == BackupLogic.State.TUNNEL && reckon == null && g != null) {
            val r = Trip.route?.takeIf { !it.straight }
            reckon = Reckon(g.latitude, g.longitude, g.bearing.toDouble(), g.accuracy.toDouble(), r?.lat, r?.lng, r?.cum).also { it.move((speedKmh ?: 0.0) / 3.6 * goodAge / 1000) }
        }
        settle(app)
        if (!mocking) return
        val at = reckon?.now()
        val bad = if (logic.state == BackupLogic.State.CAR && car != null) {
            // Its direction: from its own last 8 m or more; standing still keeps the last one.
            val a = carFrom
            if (a == null) { carFrom = car; carBearing = g?.takeIf { goodAge < 20_000 }?.bearing }
            else if (RouteGeo.distM(a.first, a.second, car.first, car.second) >= 8) { carBearing = Reckon.bearingOf(a.first, a.second, car.first, car.second).toFloat(); carFrom = car }
            MockGps.push(app, car.first, car.second, 20f, g?.altitude, carBearing, ((speedKmh ?: 0.0) / 3.6).toFloat())
        } else if (at != null) MockGps.push(app, at.lat, at.lng, at.errorM.toFloat().coerceAtLeast(10f), good?.altitude, at.bearing.toFloat(), ((speedKmh ?: 0.0) / 3.6).toFloat()) else null
        problem = if (bad == null) "" else "Android didn't take the position (${bad.javaClass.simpleName})"
        DebugLog.change("BACKUP", "position", if (bad == null) "taken" else "$bad")
    }

    /** The last good fix with a direction: the chip's own, or from the last fixes when it gives none. */
    private fun learn(f: Location) {
        if (!f.hasAccuracy() || f.accuracy > BackupLogic.GOOD_M || f === last) return
        last = f
        if (f.hasBearing() && f.hasSpeed() && f.speed > 2.5f) { good = f; from = f; return }
        val a = from
        if (a == null || f.elapsedRealtimeNanos - a.elapsedRealtimeNanos > 20_000_000_000L) { from = f; return }
        if (RouteGeo.distM(a.latitude, a.longitude, f.latitude, f.longitude) < 25) return
        good = Location(f).apply { bearing = Reckon.bearingOf(a.latitude, a.longitude, f.latitude, f.longitude).toFloat() }
        from = f
    }

    /** Mock on or off as the state says, and the log. */
    private fun settle(app: Context) {
        val s = logic.state
        val give = s == BackupLogic.State.CAR || s == BackupLogic.State.TUNNEL
        if (s == BackupLogic.State.REAL && reckon != null) {
            DebugLog.log("BACKUP", "ended: ${logic.why} · went on ${reckon!!.gone.toInt()} m ${if (reckon!!.onRoute) "along the route" else "straight on"}" +
                (GpsWatch.lastFix?.let { f -> reckon!!.now().let { " · ${RouteGeo.distM(it.lat, it.lng, f.latitude, f.longitude).toInt()} m from the last real fix" } } ?: ""))
            reckon = null
        }
        state = s; why = logic.why
        if (s == BackupLogic.State.REAL) { carFrom = null; carBearing = null }
        DebugLog.change("BACKUP", "state", s.name, logic.why)
        if (give && !mocking) {
            val e = MockGps.on(app)
            if (e == null) { mocking = true; problem = "" }
            else {
                MockGps.off(app)
                problem = "Android doesn't let Car home set the position (${e.javaClass.simpleName})"
                DebugLog.change("BACKUP", "refused", "$e")
                if (e is SecurityException && !grantTried) { grantTried = true; Thread { MockGps.grant(app) }.start() }
            }
        } else if (!give && mocking) { MockGps.off(app); mocking = false }
    }
}
