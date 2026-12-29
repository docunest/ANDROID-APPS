package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import com.docunest.dock.home.core.car.Locks
import com.docunest.dock.home.core.car.ParkedRule
import org.json.JSONArray
import org.json.JSONObject

/**
 * Where and how the car was left, for the phones (owner, 2026-12-29: "Parked car on phone"): MapPal's /parked page, only with a login. The
 * hotspot leaves with the driver, so it's sent within seconds of switching off, again when the car is locked, and tried until it's through
 * or the unit goes to sleep. Never from an emulator: its made-up car would take the real one's place.
 */
object ParkedCar {
    private val rule = ParkedRule()
    private val emulator = android.os.Build.HARDWARE.let { it == "ranchu" || it == "goldfish" }
    @Volatile private var next: JSONObject? = null
    @Volatile private var busy = false
    private var tryAt = 0L

    /** Every second from the car page's worker. */
    fun step(app: Context, engine: Boolean, kmh: Double, locks: Locks.State?, more: () -> JSONObject) {
        val now = SystemClock.elapsedRealtime()
        if (emulator) return
        rule.step(now, engine, kmh, locks)?.let { s ->
            val o = more()
            if (s == ParkedRule.Send.DRIVING) o.put("driving", true)
            else {
                Trip.here(app)?.let { o.put("lat", it.latitude).put("lng", it.longitude); if (it.hasAccuracy()) o.put("accuracyM", it.accuracy.toDouble()) }
                locks?.let { l -> l.lock?.let { o.put("lock", it) }; o.put("open", JSONArray(l.open)) }
            }
            next = o; tryAt = 0
        }
        val o = next ?: return
        if (busy || now - tryAt < 8_000 || !Upkeep.known()) return
        tryAt = now; busy = true
        if (!o.has("at")) o.put("at", System.currentTimeMillis())
        Thread {
            try {
                Api(app).call("PUT", "/api/dock/parked", o, readTimeoutMs = 8_000)
                if (next === o) next = null
                DebugLog.log("CARAPP", if (o.optBoolean("driving")) "phones: on the move" else "phones: parked, ${o.optString("lock", "locks not known")}")
            } catch (e: Exception) { DebugLog.change("CARAPP", "parked car not sent", e.javaClass.simpleName) } finally { busy = false }
        }.start()
    }
}
