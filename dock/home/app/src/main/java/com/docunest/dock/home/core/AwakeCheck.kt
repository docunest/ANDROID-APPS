package com.docunest.dock.home.core

import android.content.Context
import com.docunest.dock.home.core.car.CarCodes
import org.json.JSONArray
import org.json.JSONObject

/**
 * "What is keeping the car awake" (owner, 2026-12-26): listens to raw messages for a few seconds and lists the modules that say they're
 * awake. Through [Relay] (2026-12-27); KSW's own recorder held up the car's readings for minutes. Only by hand, parked, engine off.
 */
object AwakeCheck {
    private const val RECORD_MS = 12_000L
    private val counts = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    @Volatile private var frames = 0
    @Volatile var phase = ""; private set
    @Volatile private var problem = ""

    fun seen(id: Int) {
        if (phase.isEmpty()) return
        frames++
        CarCodes.awakeModule(id)?.let { counts.merge(it, 1, Int::plus) }
    }

    fun start(app: Context): Boolean {
        CarFeed.notParked()?.let { problem = it; return false }
        synchronized(this) { if (phase.isNotEmpty()) return false; phase = "Recording…" }
        counts.clear(); frames = 0; problem = ""
        Thread({
            try {
                // Runs for the drive already, or only for this.
                if (!Relay.on) {
                    val r = Relay.start(app, 25)
                    if (r != "started" && !Relay.on) { problem = "The raw data is $r"; return@Thread }
                    for (i in 1..20) if (!Relay.on) Thread.sleep(500)
                }
                Thread.sleep(RECORD_MS)
                if (frames == 0) problem = "Nothing came: the car's network is asleep."
                else app.getSharedPreferences("core_car", Context.MODE_PRIVATE).edit().putString("awake", result().toString()).apply()
                DebugLog.log("CARAPP", "awake check: $frames messages, modules ${counts.toSortedMap().map { "%02X".format(it.key) + "×" + it.value }}")
            } catch (e: Exception) { problem = "$e" } finally { phase = "" }
        }, "awake").start()
        return true
    }

    private fun result() = JSONObject().put("at", System.currentTimeMillis()).put("frames", frames).put("modules", JSONArray(counts.toSortedMap().map { (m, n) ->
        JSONObject().put("name", CarCodes.moduleName(m)).put("id", "%02X".format(m)).put("n", n)
    }))

    fun json(app: Context): JSONObject = JSONObject().put("phase", phase).put("frames", frames).put("problem", problem).put("blocked", CarFeed.notParked() ?: JSONObject.NULL)
        .put("last", app.getSharedPreferences("core_car", Context.MODE_PRIVATE).getString("awake", null)?.let { JSONObject(it) } ?: JSONObject.NULL)
}
