package com.docunest.dock.home

import android.content.Context
import android.os.SystemClock
import java.io.File

/**
 * Waze from ~19 s after power-on instead of ~28 s (owner, 2026-12-26: "why can't Waze load as soon as the device boots?").
 * Car home's page needs until ~21 s to lay out the map area, and then waited for root and the window list (3–8 s) before it
 * started Waze. Now the background part, as soon as root works, makes the map area's display without a picture (its size
 * from the last time, [FILE]) and starts the app in it; the page then only gives the display its picture, and finds the app
 * already there ("embedded (already)").
 */
object EarlyZone {
    const val FILE = "zone.txt"
    private const val MARK = "zone-early.txt"

    /** Background part (worker thread), right after it started the screen host. */
    fun start(app: Context) {
        val up = SystemClock.elapsedRealtime()
        if (up > 90_000) return
        val z = runCatching { File(app.filesDir, FILE).readText().trim().split(' ') }.getOrNull()?.takeIf { it.size >= 4 } ?: return
        val w = z[0].toIntOrNull() ?: return; val h = z[1].toIntOrNull() ?: return; val dpi = z[2].toIntOrNull() ?: return; val pkg = z[3]
        val comp = app.packageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToString() ?: return
        var link: ScreenHost.Link? = null
        val until = SystemClock.elapsedRealtime() + 10_000
        while (link == null && SystemClock.elapsedRealtime() < until) { link = ScreenHost.Link.find(); if (link == null) Thread.sleep(50) }
        val l = link ?: return log("no screen host within 10 s")
        val id = if (l.displayId >= 0) l.displayId else l.screen(w, h, dpi, null)
        if (id < 0) return log("no display from the screen host")
        val ok = com.docunest.dock.home.core.Root.run("am start --display $id -n $comp >/dev/null 2>&1")
        runCatching { File(app.filesDir, MARK).writeText("${SystemClock.elapsedRealtime()}") }
        log("$pkg started on display $id (${w}×$h) ${if (ok) "✓" else "✗"} at ${BootTrace.at()}")
        // Upright, as the page would do it (Waze asks for landscape): after the start, so it doesn't wait for these.
        com.docunest.dock.home.core.Root.run("wm set-fix-to-user-rotation -d $id enabled", "wm set-user-rotation lock -d $id 0")
    }

    /** The app on the display was started early by the background part, in this power-on: the page treats it as just started. */
    fun startedEarly(c: Context): Boolean {
        val t = runCatching { File(c.filesDir, MARK).readText().trim().toLong() }.getOrNull() ?: return false
        return t <= SystemClock.elapsedRealtime() && SystemClock.elapsedRealtime() < 180_000 && File(c.filesDir, MARK).delete()
    }

    private fun log(msg: String) = com.docunest.dock.home.core.DebugLog.log("BOOT", "early map app: $msg")
}
