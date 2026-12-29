package com.docunest.dock.home.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * On/off switches for Car home's experiments and probes (owner, 2026-12-26: "move all tools, even the option to enable / disable
 * boot logging, so we don't lose some ends"). Shown on the Tests page; every change is logged (tag TEST). Read at the moment a
 * feature starts, so a change works from the next power-on for boot features and at once for the rest.
 */
object Switches {
    class Switch(val key: String, val name: String, val about: String, val default: Boolean)

    val ALL = listOf(
        Switch("boot.report", "Boot report", "15 s after Waze's map shows: Android's, the kernel's and Car home's start steps into the log (toast while it runs)", true),
        Switch("boot.waits", "Slow waits at boot", "Every root command over 200 ms in the first 5 minutes (tag WAIT)", true),
        Switch("boot.timeline", "Boot timeline", "Who uses the CPU every 3 s for the first 2 minutes", true),
        Switch("boot.chart", "Android bootchart", "Android's own boot chart and a 4 MB log buffer at the next power-on (slows the boot a little)", false),
        Switch("load.watch", "CPU and memory alerts", "Logs which app is busy when the CPU is over 80 % or memory falls fast (tag LOAD)", true),
        Switch("waze.autostart", "Waze auto start", "A place sent in the last 12 h and not seen yet starts a drive at power-on; one sent while driving with no route starts at once. Waze's start buttons are pressed", true),
        Switch("early.waze", "Early Waze start", "Waze starts on the map area before Car home's screen is up", true),
        Switch("drive.recorder", "Drive recorder", "Everything the car tells the unit, and the GPS positions, into a file on the unit. Only listens. About 3 MB an hour", true),
        Switch("raw.relay", "Raw car data", "Off since 2026-12-29: with it on, the BMW's reversing camera probably stayed on screen until the next power-on. It now pauses in reverse: run the test \"Reversing camera with raw data\" first and switch this on only when it passed. The car's own messages without KSW's delay for the whole drive: real temperatures, the BMW's GPS, the gear. Starts once per power-on, standing with the handbrake on; the wheel buttons may pause for some seconds then. Off gives everything back to KSW at once", false),
        Switch("raw.early", "Raw car data at once", "Needs \"Raw car data\". Trial: starts the raw data right after power-on instead of waiting a minute and for the handbrake. The wheel buttons may pause for some seconds just then. Times: GPS page, Compare. Off = the careful way", false),
        Switch("caravan.camera", "Caravan: no reversing camera", "Off until tested again. For 20 min after you open the DVR, shifting into reverse gives the picture back that was on screen (map or DVR). Trial: if the unit refuses, the BMW's camera stays as before. Ends when the car is switched on again", false),
        Switch("claude.resident", "Claude stays open", "Claude on the unit starts 1 min after power-on, so answers come in seconds", true),
    )

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
    @Volatile private var app: Context? = null
    fun init(c: Context) { app = c.applicationContext }

    fun on(key: String): Boolean {
        val d = ALL.firstOrNull { it.key == key }?.default ?: true
        val c = app ?: return d
        return sp(c).getBoolean("sw.$key", d)
    }
    fun set(c: Context, key: String, value: Boolean): Boolean {
        if (ALL.none { it.key == key }) return false
        sp(c).edit().putBoolean("sw.$key", value).apply()
        DebugLog.log("TEST", "switch $key ${if (value) "on" else "off"}")
        if (key == "raw.relay" && !value) Thread { Relay.stop() }.start()
        if (key == "boot.chart") Root.run(if (value) "mkdir -p /data/bootchart; touch /data/bootchart/enabled; setprop persist.logd.size 4M" else "rm -f /data/bootchart/enabled")
        return true
    }
    fun json(): JSONArray = JSONArray().apply {
        ALL.forEach { put(JSONObject().put("key", it.key).put("name", it.name).put("about", it.about).put("on", on(it.key))) }
    }
}
