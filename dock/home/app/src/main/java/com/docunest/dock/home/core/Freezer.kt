package com.docunest.dock.home.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import org.json.JSONArray

/**
 * Frozen apps (owner, 2026-12-22: "Spotify is dead to me for now, but it boots"): switched off in Android, so they can't
 * start by themselves, but still in Car home's Apps. Opening one there switches it on; it freezes again once it isn't used
 * any more, and at the next start of the unit at the latest.
 */
object Freezer {
    private fun sp(c: Context) = c.getSharedPreferences("core_freezer", Context.MODE_PRIVATE)
    fun all(c: Context): Set<String> = sp(c).getStringSet("apps", emptySet()).orEmpty().toSet()
    fun json(c: Context) = JSONArray(all(c).filter { runCatching { c.packageManager.getApplicationInfo(it, 0) }.isSuccess }).toString()

    /** Only what may be stopped and has an icon to open it again (Google's services, web view, keyboards don't), never the HOME screen. */
    fun mayFreeze(c: Context, pkg: String): Boolean = Tasks.mayStop(c, pkg) && c.packageManager.getLaunchIntentForPackage(pkg) != null &&
        pkg != HomeScreen.current(c)?.substringBefore('/') && pkg != runCatching { android.webkit.WebView.getCurrentWebViewPackage()?.packageName }.getOrNull() && pkg != OwnApps.RESTART

    private fun enabled(c: Context, pkg: String) = runCatching { c.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).enabled }.getOrDefault(false)
    private fun off(pkg: String) = Root.run("am force-stop $pkg", "pm disable-user --user 0 $pkg")

    @Synchronized fun freeze(c: Context, pkg: String): Boolean {
        if (!mayFreeze(c, pkg)) return false
        val ok = off(pkg) && !enabled(c, pkg)
        if (ok) sp(c).edit().putStringSet("apps", all(c) + pkg).apply()
        DebugLog.log("HOME", "freeze $pkg → ${if (ok) "frozen" else "failed"}")
        return ok
    }

    /** [forGood]: not frozen any more. Else only for now: it freezes again by itself ([tick]). */
    @Synchronized fun thaw(c: Context, pkg: String, forGood: Boolean): Boolean {
        if (pkg !in all(c)) return false
        val ok = enabled(c, pkg) || Root.run("pm enable $pkg")
        if (ok) sp(c).edit().putLong("at $pkg", System.currentTimeMillis()).also { if (forGood) it.putStringSet("apps", all(c) - pkg).remove("at $pkg") }.apply()
        DebugLog.log("HOME", "${if (forGood) "unfreeze" else "open frozen"} $pkg → $ok")
        return ok
    }

    /**
     * Freeze again? [adj] = Android's importance number of its processes (0 on screen, 200 playing, 900+ only kept in case),
     * empty = not running. Pure: tested.
     */
    fun again(adj: List<Int>, openedMsAgo: Long, unitUpMs: Long): Boolean = when {
        openedMsAgo > unitUpMs -> adj.none { it <= 0 }     // opened before this start of the unit: whatever it does now, it started by itself
        openedMsAgo < 3 * 60_000L -> false
        else -> adj.all { it >= 900 }
    }

    /** Every few minutes. Costs nothing unless a frozen app was opened. */
    @Synchronized fun tick(c: Context) {
        for (pkg in all(c)) {
            if (!enabled(c, pkg)) continue
            val out = Root.output("for p in \$(pidof $pkg); do cat /proc/\$p/oom_score_adj; done; true") ?: return
            if (again(out.lines().mapNotNull { it.trim().toIntOrNull() }, System.currentTimeMillis() - sp(c).getLong("at $pkg", 0), SystemClock.elapsedRealtime()))
                DebugLog.log("HOME", "$pkg isn't used any more → ${if (off(pkg)) "frozen again" else "couldn't freeze"}")
        }
    }
}
