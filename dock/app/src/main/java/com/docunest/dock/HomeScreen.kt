package com.docunest.dock

import android.content.Context
import android.content.Intent

/**
 * Car home (v2) as the head unit's HOME screen, with a way back. Switching remembers the launcher
 * that was HOME before. Safety net ([watch]): if Car home is HOME but hasn't shown up within 3
 * minutes of Dock starting (it crashed at boot, or was removed), Dock puts the old launcher back,
 * so the car never ends up with a broken home screen and no buttons to fix it.
 */
object HomeScreen {
    private const val COMPONENT = "${HomeLink.HOME_PACKAGE}/.HomeActivity"
    private fun sp(c: Context) = c.getSharedPreferences("home_screen", Context.MODE_PRIVATE)

    fun before(c: Context): String = sp(c).getString("before", "").orEmpty()

    /** The HOME activity Android uses now, as "package/class". */
    fun current(c: Context): String? = runCatching {
        val ri = c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        ri?.activityInfo?.let { "${it.packageName}/${it.name}" }
    }.getOrNull()

    fun isCarHome(c: Context) = current(c)?.startsWith("${HomeLink.HOME_PACKAGE}/") == true

    fun set(c: Context, on: Boolean): Boolean {
        val target = if (on) {
            current(c)?.takeIf { !it.startsWith("${HomeLink.HOME_PACKAGE}/") && !it.startsWith("android/") }?.let { sp(c).edit().putString("before", it).apply() }
            COMPONENT
        } else before(c).ifEmpty { return false }
        val r = Root.output("cmd package set-home-activity $target")
        DebugLog.log("HOME", "HOME screen → $target: ${r?.trim()?.ifEmpty { "ok" } ?: "root refused"} (now ${current(c)})")
        return r != null
    }

    /** Called once, 3 min after Dock starts (the car was switched on). */
    fun watch(c: Context) {
        if (!isCarHome(c)) return
        if (HomeLink.Now.homeSeenAt > 0) return
        DebugLog.log("HOME", "Car home is HOME but didn't start within 3 min: the old launcher goes back")
        set(c, false)
    }
}
