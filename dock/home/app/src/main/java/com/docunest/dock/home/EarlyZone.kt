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
        // Through the screen host (it's the system): no waiting behind other root commands at power-on. Root only if it can't.
        val how = if (l.start(comp)) "screen host" else if (com.docunest.dock.home.core.Root.run("am start --display $id -n $comp >/dev/null 2>&1")) "root" else null
        val ok = how != null
        runCatching { File(app.filesDir, MARK).writeText("${SystemClock.elapsedRealtime()}") }
        log("$pkg started on display $id (${w}×$h) ${if (ok) "✓ via $how" else "✗"} at ${BootTrace.at()}")
        if (ok) Thread { firstPlace(pkg) }.start()
        // Upright, as the page would do it (Waze asks for landscape): after the start, so it doesn't wait for these.
        com.docunest.dock.home.core.Root.run("wm set-fix-to-user-rotation -d $id enabled", "wm set-user-rotation lock -d $id 0")
    }

    /**
     * The map app first at the CPU for the first minute (owner, 2026-12-26): at 20–45 s Google Play services takes 2+ cores
     * while Waze loads. Waze gets a higher priority, Play services a lower one; both back to normal at 60 s. Same work, Waze first.
     */
    private fun firstPlace(pkg: String) {
        val root = com.docunest.dock.home.core.Root
        var waze: String? = null
        for (i in 0 until 40) { waze = root.output("pidof $pkg")?.trim()?.takeIf { it.isNotEmpty() }; if (waze != null) break; Thread.sleep(250) }
        val gms = root.output("pidof com.google.android.gms com.google.android.gms.unstable com.google.process.gapps; true")?.trim().orEmpty()
        root.run(nice(waze.orEmpty(), -8) + nice(gms, 12))
        log("CPU priority for the start: $pkg higher (${waze ?: "not found"}), Google Play services lower (${gms.ifEmpty { "not running yet" }})")
        Thread.sleep((60_000 - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        val gms2 = root.output("pidof com.google.android.gms com.google.android.gms.unstable com.google.process.gapps; true")?.trim().orEmpty()
        root.run(nice(waze.orEmpty(), 8) + nice(gms2.split(' ').filter { it in gms.split(' ') }.joinToString(" "), -12))
        log("CPU priority back to normal at ${BootTrace.at()}")
    }

    /** Shell for "add [by] to the priority of every thread of [pids]" (Linux priority is per thread; toybox renice adds). */
    private fun nice(pids: String, by: Int) = "for p in $pids; do for t in /proc/\$p/task/*; do renice -n $by -p \${t##*/} >/dev/null 2>&1; done; done; "

    /** Started early in this power-on, without using up the mark (the page then skips its window-list check). */
    fun peek(c: Context): Boolean {
        val t = runCatching { File(c.filesDir, MARK).readText().trim().toLong() }.getOrNull() ?: return false
        return t <= SystemClock.elapsedRealtime() && SystemClock.elapsedRealtime() < 180_000
    }

    /** The app on the display was started early by the background part, in this power-on: the page treats it as just started. */
    fun startedEarly(c: Context): Boolean {
        val t = runCatching { File(c.filesDir, MARK).readText().trim().toLong() }.getOrNull() ?: return false
        return t <= SystemClock.elapsedRealtime() && SystemClock.elapsedRealtime() < 180_000 && File(c.filesDir, MARK).delete()
    }

    private fun log(msg: String) = com.docunest.dock.home.core.DebugLog.log("BOOT", "early map app: $msg")
}
