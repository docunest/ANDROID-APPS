package com.docunest.dock.home

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Puts the primary app (Waze by default) into the primary zone. Phase 1: a freeform window with
 * the zone's bounds (SPEC §5 fallback), checked against the real window list, never assumed:
 *
 *  1. not running → start it with launch bounds (public ActivityOptions.setLaunchBounds)
 *  2. already freeform → move/resize it to the zone (`am task resize`)
 *  3. running full screen → Android's task API makes that task freeform, route and all
 *     (Dock's RootSplit `freeform`, as root)
 *  4. last resort: full screen, as a normal app
 *
 * Which one worked goes to the log (and Dock's debug log). Embedding (ActivityView) is phase 2.
 */
class Zone(context: Context, private val raise: Boolean = false) {
    private val app = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger()
    @Volatile var pkg: String = WAZE
        private set
    @Volatile var method = "not placed yet"
        private set
    @Volatile private var rect: Rect? = null
    @Volatile private var taskId = -1
    private var freeformAsked = false
    /** A specific intent to open (Google Maps at a place); else the app's launcher entry. */
    @Volatile private var launchOverride: Intent? = null

    /** Zone moved or resized (slider, drag, first layout). Only the newest request runs. */
    fun place(r: Rect, newPkg: String = pkg, intent: Intent? = null) {
        val changedApp = newPkg != pkg
        launchOverride = intent
        if (!changedApp && intent == null && r == rect && method.startsWith("freeform")) return
        pkg = newPkg
        rect = Rect(r)
        val gen = generation.incrementAndGet()
        worker.execute { if (gen == generation.get()) runCatching { placeNow(changedApp) }.onFailure { HomeLog.add("ZONE", "error ${it.message}") } }
    }

    /** Tap on the zone while Car home is in front: bring the zone's app forward. */
    fun bringToFront() {
        val id = taskId
        if (id > 0) runCatching {
            (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).moveTaskToFront(id, 0)
            return
        }
        worker.execute { runCatching { placeNow(false) } }
    }

    private fun placeNow(changedApp: Boolean) {
        val r = rect ?: return
        val launch = launchOverride ?: app.packageManager.getLaunchIntentForPackage(pkg)
        if (launch == null) {
            method = "not installed: $pkg"
            HomeLog.add("ZONE", method)
            return
        }
        if (!freeformAsked) {
            freeformAsked = true
            // (Freeform windows stay off: see HomeActivity.checkWindowing. Without them the app opens full screen.)
            DockLink.root(app, "settings put global force_resizable_activities 1")
        }
        val bounds = "${r.left} ${r.top} ${r.right} ${r.bottom}"
        fun task() = DockLink.root(app, "am stack list")?.let { StackList.find(it, pkg) }
        fun ok(t: StackList.Task?) = t != null && t.mode == "freeform" && near(t, r)
        fun done(how: String, t: StackList.Task?) {
            taskId = t?.id ?: -1
            // The window beside the map (Google Maps, Chrome, a video app) must be on top of Car home.
            if (raise && taskId > 0) runCatching { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).moveTaskToFront(taskId, 0) }
            method = how
            HomeLog.add("ZONE", "$pkg: $how (task ${t?.id} ${t?.mode} [${t?.l},${t?.t}][${t?.r},${t?.b}], zone [$bounds])")
        }

        var t = task()
        // Running, with something new to show (a place in Google Maps): deliver it first.
        if (t != null && launchOverride != null) {
            runCatching { app.startActivity(Intent(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            Thread.sleep(600)
            t = task()
        }
        // Not running: start it (asking for the zone's bounds), then take its task.
        if (t == null) {
            runCatching {
                val opts = ActivityOptions.makeBasic().setLaunchBounds(Rect(r))
                app.startActivity(Intent(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts.toBundle())
            }.onFailure { HomeLog.add("ZONE", "launch: ${it.message}") }
            Thread.sleep(2000)
            t = task()
            if (ok(t)) return done("freeform (launch bounds)", t)
        }
        // Already a window: move/resize it.
        if (t != null && t.mode == "freeform") {
            if (near(t, r)) return done("freeform", t)
            DockLink.root(app, "am task resize ${t.id} $bounds")
            Thread.sleep(400)
            t = task()
            if (ok(t)) return done("freeform (resized)", t)
        }
        // Running full screen (maybe with a route): Android's own task API turns that task into a
        // window, keeping its state (Dock's RootSplit helper, as root).
        if (t != null) {
            val res = DockLink.call(app, "freeform", "$pkg $bounds")
            HomeLog.add("ZONE", "task to freeform: ${res?.getString("out") ?: DockLink.lastError}")
            Thread.sleep(800)
            t = task()
            if (t != null && t.mode == "freeform" && !near(t, r)) { DockLink.root(app, "am task resize ${t.id} $bounds"); Thread.sleep(400); t = task() }
            if (ok(t)) return done("freeform (task moved)", t)
        }

        // 5. Last resort: full screen.
        done(if (DockLink.lastError != null) "full screen (Dock not reachable: ${DockLink.lastError})" else "full screen (freeform refused)", t)
        if (changedApp) runCatching { app.startActivity(Intent(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Within a few px: Android rounds bounds and adds the caption differently per version. */
    private fun near(t: StackList.Task, r: Rect) =
        kotlin.math.abs(t.l - r.left) <= 8 && kotlin.math.abs(t.t - r.top) <= 8 && kotlin.math.abs(t.r - r.right) <= 8 && kotlin.math.abs(t.b - r.bottom) <= 8

    companion object {
        const val WAZE = "com.waze"
        /** Navigation apps: opening one from Apps puts it in the primary zone (SPEC §4). */
        val NAV_APPS = setOf(WAZE, "com.google.android.apps.maps", "net.osmand", "net.osmand.plus", "app.organicmaps", "com.here.app.maps", "com.sygic.aura")
    }
}
