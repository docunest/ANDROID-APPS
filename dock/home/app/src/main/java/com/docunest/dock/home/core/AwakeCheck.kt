package com.docunest.dock.home.core

import android.content.Context
import com.docunest.dock.home.core.car.CarCodes
import org.json.JSONArray
import org.json.JSONObject

/**
 * "What is keeping the car awake" (owner, 2026-12-26): records raw messages for a few seconds and lists the modules that say they're
 * awake. KSW's recorder can't be stopped cleanly: its messages keep coming for minutes, and until then the car's readings, buttons
 * and maybe the reversing camera are late. So: only by hand, only parked with the engine off ([CarFeed.notParked]), never by itself.
 */
object AwakeCheck {
    private const val RECORD_MS = 12_000L
    private const val MOST_MS = 10 * 60_000L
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
                if (!Root.run("settings put system can_bus_switch 1")) { problem = "No root right now."; return@Thread }
                Thread.sleep(RECORD_MS)
                Root.run("settings put system can_bus_switch 0")
                phase = "Reading what was recorded…"
                val t = android.os.SystemClock.elapsedRealtime()
                while (android.os.SystemClock.elapsedRealtime().let { it - CarFeed.rawAt < 6_000 && it - t < MOST_MS }) Thread.sleep(1000)
                if (frames == 0) problem = "Nothing came: the car's network is asleep, or the recorder didn't start."
                else app.getSharedPreferences("core_car", Context.MODE_PRIVATE).edit().putString("awake", result().toString()).apply()
                DebugLog.log("CARAPP", "awake check: $frames messages, modules ${counts.toSortedMap().map { "%02X".format(it.key) + "×" + it.value }}")
            } catch (e: Exception) { problem = "$e" } finally {
                Root.run("settings put system can_bus_switch 0")
                phase = ""
            }
        }, "awake").start()
        return true
    }

    private fun result() = JSONObject().put("at", System.currentTimeMillis()).put("frames", frames).put("modules", JSONArray(counts.toSortedMap().map { (m, n) ->
        JSONObject().put("name", CarCodes.moduleName(m)).put("id", "%02X".format(m)).put("n", n)
    }))

    fun json(app: Context): JSONObject = JSONObject().put("phase", phase).put("frames", frames).put("problem", problem).put("blocked", CarFeed.notParked() ?: JSONObject.NULL)
        .put("last", app.getSharedPreferences("core_car", Context.MODE_PRIVATE).getString("awake", null)?.let { JSONObject(it) } ?: JSONObject.NULL)
}
