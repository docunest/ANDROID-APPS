package com.docunest.dock.home.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which app is the head unit's HOME screen, chosen on Car home's Updates page (owner, 2026-12-22). Car home's own HOME
 * entry (an activity alias) is off until it's chosen: a second launcher appearing by itself makes Android ask at a start.
 * Safety net ([watch]): Car home is HOME but didn't show up within 3 minutes of the unit starting → the one before goes back.
 */
object HomeScreen {
    private const val CAR_HOME = "${CoreLink.HOME_PACKAGE}/${CoreLink.HOME_PACKAGE}.Launcher"
    private val COMPONENT = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")
    private fun sp(c: Context) = c.getSharedPreferences("core_home_screen", Context.MODE_PRIVATE)
    private val HOME = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    /** The HOME activity Android uses now, as "package/class"; null when it would ask. */
    fun current(c: Context): String? = c.packageManager.resolveActivity(HOME, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        ?.takeIf { it.packageName != "android" }?.let { "${it.packageName}/${it.name}" }

    private fun all(c: Context): List<Pair<String, String>> {
        val pm = c.packageManager
        val l = pm.queryIntentActivities(HOME, 0).map { it.activityInfo }
            .filter { it.packageName != CoreLink.HOME_PACKAGE && it.packageName != "com.android.settings" } // Settings' is only for before the unlock
            .map { "${it.packageName}/${it.name}" to it.applicationInfo.loadLabel(pm).toString() }
        val here = runCatching { pm.getActivityInfo(android.content.ComponentName(CoreLink.HOME_PACKAGE, "${CoreLink.HOME_PACKAGE}.Launcher"), PackageManager.MATCH_DISABLED_COMPONENTS) }.isSuccess
        return if (here) listOf(CAR_HOME to "Car home") + l else l
    }

    fun json(c: Context): JSONArray {
        val now = current(c)
        return JSONArray(all(c).map { (comp, name) -> JSONObject().put("comp", comp).put("name", name).put("on", comp == now) })
    }

    fun set(c: Context, comp: String): Boolean {
        if (!COMPONENT.matches(comp) || all(c).none { it.first == comp }) return false
        val was = current(c)
        if (comp == CAR_HOME) {
            if (was != null && was != CAR_HOME) sp(c).edit().putString("before", was).apply()
            Root.run("pm enable '$CAR_HOME'")
        }
        Root.output("cmd package set-home-activity '$comp'")
        val ok = current(c) == comp
        if (comp != CAR_HOME && ok) Root.run("pm disable '$CAR_HOME'")
        DebugLog.log("HOME", "HOME screen: $was → $comp: ${if (ok) "ok" else "Android kept ${current(c)}"}")
        // Android closes Car home when its HOME entry is switched on or off: back on screen.
        if (comp == CAR_HOME || was == CAR_HOME) { Thread.sleep(1200); OwnApps.startHome() }
        return ok
    }

    /** Called once, 3 min after Dock starts. Only right after a start of the unit: later Car home may just be in the background. */
    fun watch(c: Context) {
        if (SystemClock.elapsedRealtime() > 10 * 60_000L || CoreLink.Now.homeSeenAt > 0 || current(c) != CAR_HOME) return
        val before = sp(c).getString("before", "").orEmpty().ifEmpty { return }
        DebugLog.log("HOME", "Car home is HOME but didn't show up within 3 min: $before goes back")
        set(c, before)
    }
}
