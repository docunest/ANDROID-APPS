package com.docunest.dock.home

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.InputEvent
import android.view.InputDevice
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import java.util.concurrent.Executors

/**
 * True embedding of the primary app (SPEC §5, first choice) — what Android's hidden ActivityView
 * does, built from its parts so each step can fall back:
 *
 *  - Car home owns a virtual display that draws into a SurfaceView exactly over the primary zone.
 *  - Dock (root) moves the app's running task onto that display (`am display move-stack`, the
 *    route stays) or starts it there (`am start --display`). Root may launch on any display, so no
 *    ACTIVITY_EMBEDDING grant is needed.
 *  - Touches on the SurfaceView go to that display: InputManager's input forwarder (allowed for
 *    the display's owner; a hidden API, so hidden_api_policy=1 is set through Dock first), else
 *    `input -d <display> tap/swipe` as root.
 *  - The display is made without DESTROY_CONTENT_ON_REMOVAL: if Car home closes or crashes,
 *    Android moves the app back to the main screen instead of killing it.
 *
 * Anything failing → [onFail], and the caller falls back to a freeform window ([Zone]).
 */
class Embed(private val activity: Activity, parent: FrameLayout, private val onFail: (String) -> Unit) : SurfaceHolder.Callback {
    private val app = activity.applicationContext
    private val worker = Executors.newSingleThreadExecutor()
    val view = SurfaceView(activity)
    private var display: VirtualDisplay? = null
    private var forwarder: Any? = null
    private var forward: java.lang.reflect.Method? = null
    @Volatile var pkg: String? = null
        private set
    @Volatile var method = "off"
        private set
    @Volatile var failed: String? = null
        private set
    @Volatile private var hosted = false
    private var rect = Rect()

    init {
        view.holder.addCallback(this)
        view.visibility = View.GONE
        parent.addView(view, FrameLayout.LayoutParams(1, 1))
        view.setOnTouchListener { _, e -> touch(e); true }
    }

    val displayId: Int get() = display?.display?.displayId ?: -1
    val active: Boolean get() = hosted && failed == null

    /** Show the zone at [r] (screen px) with [newPkg] inside. */
    fun place(r: Rect, newPkg: String) {
        if (failed != null) return onFail(failed!!)
        val moved = r != rect
        rect = Rect(r)
        val lp = view.layoutParams as FrameLayout.LayoutParams
        if (moved || view.visibility != View.VISIBLE) {
            lp.leftMargin = r.left; lp.topMargin = r.top; lp.width = r.width(); lp.height = r.height()
            view.layoutParams = lp
            view.visibility = View.VISIBLE
            // While the zone is being dragged the picture stretches; the app re-lays itself out once it settles.
            view.removeCallbacks(settle)
            view.postDelayed(settle, 400)
        }
        if (newPkg != pkg || !hosted) {
            val old = pkg
            pkg = newPkg
            worker.execute { runCatching { host(newPkg, old) }.onFailure { fail("embed error: ${it.message}") } }
        }
    }

    /** The display takes the zone's size once it stops changing; meanwhile Android scales its picture into the view. */
    private val settle = Runnable {
        val d = display
        if (d != null && rect.width() > 0 && rect.height() > 0) {
            // Detach, resize, attach: Android then rebuilds the display's output at the new size
            // (resizing while attached kept drawing into the old width, squeezed).
            d.surface = null
            d.resize(rect.width(), rect.height(), activity.resources.displayMetrics.densityDpi)
            view.postDelayed({ if (display === d && view.holder.surface.isValid) d.surface = view.holder.surface }, 50)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (display != null) { display?.surface = holder.surface; return }
        runCatching {
            val dm = app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val w = maxOf(1, view.width); val h = maxOf(1, view.height)
            // PUBLIC | OWN_CONTENT_ONLY, as ActivityView. No DESTROY_CONTENT_ON_REMOVAL: the app survives us.
            display = dm.createVirtualDisplay("CarHomePrimary", w, h, activity.resources.displayMetrics.densityDpi, holder.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
            HomeLog.add("EMBED", "virtual display ${display?.display?.displayId} ${w}×$h")
            forwarder = runCatching {
                val im = Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!!
                im.javaClass.getMethod("createInputForwarder", Int::class.javaPrimitiveType).invoke(im, displayId)
            }.onFailure { HomeLog.add("EMBED", "no input forwarder (${it.cause?.javaClass?.simpleName ?: it.javaClass.simpleName}) — taps go through root") }.getOrNull()
            forward = forwarder?.javaClass?.methods?.firstOrNull { it.name == "forwardEvent" }
            pkg?.let { p -> if (!hosted) worker.execute { runCatching { host(p, null) }.onFailure { fail("embed error: ${it.message}") } } }
        }.onFailure { fail("no virtual display: ${it.message}") }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        display?.surface = holder.surface
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        display?.surface = null // keep the display (and the app on it) while Car home is in the background
    }

    /** Android can't put apps on our display in this power-on: go straight to the window fallback. */
    fun markUnavailable(why: String) {
        failed = why
        method = "embedding not available"
        HomeLog.add("ZONE", "embedding not available: $why")
    }

    /**
     * The health check's question (every 15 s while Car home is in front): is the app still on our
     * display? Null when it can't tell (no root right now). Android can drop it after a system restart.
     */
    fun stillHosted(): Boolean? {
        if (!active) return null
        val p = pkg ?: return null
        val id = displayId
        if (id < 0) return null
        val list = DockLink.root(app, "am stack list") ?: return null
        return StackList.parse(list).any { it.pkg == p && it.displayId == id }
    }

    /** The app left our display: bring it back (moved, so a running route stays). */
    fun rehost() {
        val p = pkg ?: return
        hosted = false
        worker.execute { runCatching { host(p, null) }.onFailure { fail("rehost: ${it.message}") } }
    }

    /** A failure that may pass by itself (Dock or its root not ready yet after a restart), not Android saying no. */
    fun failedTransiently(): Boolean {
        val f = failed ?: return false
        return !needsRestart && !f.startsWith("Android doesn't allow") && !f.contains("not installed")
    }

    /** Settings' "Try again": forget a failed embedding and host again at the next [place]. */
    fun reset() {
        failed = null
        hosted = false
        method = "trying again"
    }

    /** Restart: the app was force-stopped; start it again on our display. [done] runs on the worker. */
    fun restart(p: String, done: () -> Unit) {
        hosted = false
        pkg = p
        worker.execute {
            runCatching { host(p, null) }.onFailure { fail("restart: ${it.message}") }
            done()
        }
    }

    /** Car home really closes: the app goes back to the main screen by itself (no DESTROY flag). */
    fun release() {
        runCatching { display?.release() }
        display = null
        hosted = false
    }

    /** Give the primary zone back: the app returns to the main screen, full screen. */
    fun handBack() {
        val p = pkg ?: return
        val id = displayId
        worker.execute {
            stackOf(p, id)?.let { DockLink.root(app, "am display move-stack ${it.stackId} 0") }
            hosted = false
        }
    }

    private fun host(p: String, old: String?) {
        var waited = 0
        while (display == null && waited < 5000) { Thread.sleep(100); waited += 100 }
        val id = displayId
        if (id < 0) return fail("virtual display not ready")
        // The previous app goes back to the main screen.
        if (old != null && old != p) stackOf(old, id)?.let { DockLink.root(app, "am display move-stack ${it.stackId} 0") }
        // Probe first (once per start): Android refuses apps on other displays until "force resizable
        // activities" is active, and then throws the app full screen over Car home. Our own invisible
        // activity finds out without risking Waze.
        if (!probed) {
            val ok = probe(id)
            if (ok == false) {
                needsRestart = true
                freeformOk = probeFreeform()
                return fail("Android doesn't allow apps on other displays here" + if (freeformOk) " — using a window instead" else " (window mode needs one restart)")
            }
            if (ok == true) probed = true
        }
        val list = DockLink.root(app, "am stack list") ?: return fail("Dock can't read the window list (no root?)")
        val onUs = StackList.parse(list).firstOrNull { it.pkg == p && it.displayId == id }
        if (onUs != null) {
            if (onUs.mode != "fullscreen") DockLink.call(app, "fullscreen", p)
            return ok("embedded (already)")
        }
        val t = StackList.parse(list).firstOrNull { it.pkg == p }
        if (t != null) {
            DockLink.root(app, "am display move-stack ${t.stackId} $id")
        } else {
            val comp = app.packageManager.getLaunchIntentForPackage(p)?.component?.flattenToString() ?: return fail("$p not installed")
            DockLink.root(app, "am start --display $id -n $comp")
        }
        Thread.sleep(1200)
        // A window that was freeform keeps its old bounds on the new display: make it fill ours.
        if (StackList.parse(DockLink.root(app, "am stack list").orEmpty()).any { it.pkg == p && it.displayId == id && it.mode != "fullscreen" }) {
            HomeLog.add("EMBED", "fill display: ${DockLink.call(app, "fullscreen", p)?.getString("out") ?: DockLink.lastError}")
            Thread.sleep(500)
        }
        val now = DockLink.root(app, "am stack list")?.let { StackList.parse(it) }.orEmpty()
        if (now.any { it.pkg == p && it.displayId == id }) ok(if (t != null) "embedded (moved, state kept)" else "embedded (started)")
        else fail("Android didn't put $p on the embedded display")
    }

    @Volatile private var probed = false
    /** Android said no to other displays this power-on: show the restart card, leave the app alone. */
    @Volatile var needsRestart = false
        private set

    /** After a refused display probe: does Android give apps freeform windows in this start? */
    @Volatile var freeformOk = false
        private set

    private fun probeFreeform(): Boolean {
        if (debug("carhome_debug_nofreeform")) { HomeLog.add("EMBED", "window probe: none (debug)"); return false }
        val comp = "${app.packageName}/${ProbeActivity::class.java.name}"
        DockLink.root(app, "am start --windowingMode 5 -n $comp") ?: return false
        Thread.sleep(900)
        val ok = DockLink.root(app, "am stack list")?.let { StackList.parse(it) }.orEmpty().any { it.pkg == app.packageName && it.mode == "freeform" }
        HomeLog.add("EMBED", "window probe: ${if (ok) "freeform windows work" else "no freeform windows this start"}")
        return ok
    }

    /** True: our probe landed on display [id]; false: Android put it elsewhere; null: couldn't tell. */
    /** Test builds only: act like the car's unit (`settings put global carhome_debug_refuse 1`, `…_nofreeform 1`). */
    private fun debug(k: String) = BuildConfig.DEBUG && android.provider.Settings.Global.getString(app.contentResolver, k) == "1"

    private fun probe(id: Int): Boolean? {
        if (debug("carhome_debug_refuse")) { HomeLog.add("EMBED", "probe: refused (debug)"); return false }
        if (app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)) return true
        val comp = "${app.packageName}/${ProbeActivity::class.java.name}"
        DockLink.root(app, "am start --display $id -n $comp") ?: return null
        Thread.sleep(900)
        val tasks = DockLink.root(app, "am stack list")?.let { StackList.parse(it) } ?: return null
        val onUs = tasks.any { it.pkg == app.packageName && it.displayId == id }
        HomeLog.add("EMBED", "probe on display $id: ${if (onUs) "allowed" else "refused (Android put it on the main screen)"}")
        return onUs
    }

    private fun stackOf(p: String, displayId: Int) =
        DockLink.root(app, "am stack list")?.let { l -> StackList.parse(l).firstOrNull { it.pkg == p && it.displayId == displayId } }

    /** The app was started fresh on our display (not moved): e.g. right after the car was switched on. */
    @Volatile var onStarted: (() -> Unit)? = null

    private fun ok(how: String) {
        hosted = true
        method = how
        if (how.contains("started")) onStarted?.invoke()
        HomeLog.add("ZONE", "$pkg: $how on display $displayId")
    }

    private fun fail(why: String) {
        failed = why
        method = "embedding failed"
        HomeLog.add("ZONE", "embedding failed: $why — falling back to a freeform window")
        activity.runOnUiThread {
            view.visibility = View.GONE
            release()
            onFail(why)
        }
    }

    // ---- Touch → the embedded display ----
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    private fun touch(e: MotionEvent) {
        val f = forwarder
        val m = forward
        if (f != null && m != null) {
            val copy = MotionEvent.obtain(e)
            copy.source = InputDevice.SOURCE_TOUCHSCREEN
            val ok = runCatching { m.invoke(f, copy as InputEvent) }.isSuccess
            copy.recycle()
            if (ok) return
        }
        // Root fallback: a tap or a swipe when the finger lifts.
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; downAt = e.eventTime }
            MotionEvent.ACTION_UP -> {
                val id = displayId
                val dx = e.x - downX; val dy = e.y - downY
                val cmd = if (dx * dx + dy * dy < 400) "input -d $id tap ${e.x.toInt()} ${e.y.toInt()}"
                else "input -d $id swipe ${downX.toInt()} ${downY.toInt()} ${e.x.toInt()} ${e.y.toInt()} ${(e.eventTime - downAt).coerceIn(50, 2000)}"
                worker.execute { DockLink.root(app, cmd) }
            }
        }
    }
}
