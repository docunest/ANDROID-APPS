package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import com.docunest.dock.home.core.car.NightDim

/**
 * Sets the unit's brightness from [NightDim] through KSW's own setting (controller message 6C 01). Sent when the wanted level changes, so a
 * level chosen by hand stays until the next step, and again when the headlights go on or off, because the controller dims by itself then.
 */
object ScreenLight {
    private var sent = -1
    private var ill: Boolean? = null
    private var again = LongArray(0)
    private var checkedAt = 0L

    /** The unit's body message (10): bit 0 of the second byte = headlights on. */
    @Synchronized fun lights(on: Boolean) {
        val before = ill; ill = on
        if (before == null && !on || before == on) return
        val now = SystemClock.elapsedRealtime()
        again = longArrayOf(now + 500, now + 3_000)
        DebugLog.log("APP", "headlights ${if (on) "on" else "off"}: brightness set again")
    }

    /** Every second. */
    @Synchronized fun tick(app: Context) {
        val now = SystemClock.elapsedRealtime()
        val due = again.any { it <= now }
        if (!due && now - checkedAt < 20_000) return
        if (!Switches.on("night.dim") || !Upkeep.known()) return
        checkedAt = now
        again = again.filter { it > now }.toLongArray()
        val sp = app.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
        GpsWatch.lastFix?.let { f ->
            if (Math.abs(sp.getFloat("sunLat", 0f) - f.latitude) > 0.2 || Math.abs(sp.getFloat("sunLon", 0f) - f.longitude) > 0.2)
                sp.edit().putFloat("sunLat", f.latitude.toFloat()).putFloat("sunLon", f.longitude.toFloat()).apply()
        }
        // No place yet: full brightness.
        val want = if (!sp.contains("sunLat")) 100 else NightDim.at(sp.getFloat("sunLat", 0f).toDouble(), sp.getFloat("sunLon", 0f).toDouble(), System.currentTimeMillis())
        if (want == sent && !due) return
        val was = sent; sent = want
        Thread {
            val ok = Root.run("service call wits_pms 12 s16 Brightness i32 $want")
            if (!ok) synchronized(this) { sent = -1 }
            if (want != was || !ok) DebugLog.log("APP", "brightness $want % ${if (ok) "✓" else "✗"}")
        }.start()
    }
}
