package com.docunest.dock.home

import android.app.Activity
import android.os.SystemClock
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
            view.postDelayed({ if (display === d) d.surface = view.holder.surface }, 50)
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

    /** Restart: the app was force-stopped; start it again on our display. [done] runs on the worker. */
    fun restart(p: String, done: () -> Unit) {
        hosted = false
        pkg = p
        worker.execute {
            runCatching { host(p, null) }.onFailure { fail("restart: ${it.message}") }
            done()
        }
    }

    /** After something started the app again (a destination sent to Waze): still on our display? Else move it back. */
    fun recheck() {
        val p = pkg ?: return
        if (failed != null) return
        worker.execute {
            val l = StackList.parse(DockLink.root(app, "am stack list").orEmpty())
            if (l.any { it.pkg == p && it.displayId == displayId }) return@execute
            HomeLog.add("ZONE", "$p left the map area — putting it back")
            hosted = false
            runCatching { host(p, null) }.onFailure { fail("recheck: ${it.message}") }
        }
    }

    private var gone = 0
    private val broughtBack = ArrayDeque<Long>()
    /** Every ~10 s: its app has no window anywhere any more (closed, crashed) → start it again, at most 4 times in 10 min. [onGone] runs first. */
    fun watch(onGone: () -> Unit) {
        val p = pkg ?: return
        if (failed != null || !hosted || watching) return
        watching = true
        worker.execute {
            try {
                val list = DockLink.call(app, "stacks")?.getString("out")?.let { StackList.parse(it) }.orEmpty()
                gone = if (list.isEmpty() || list.any { it.pkg == p }) 0 else gone + 1
                if (gone < 2 || !hosted) return@execute
                gone = 0; val now = SystemClock.elapsedRealtime()
                while (broughtBack.isNotEmpty() && now - broughtBack.first() > 10 * 60_000L) broughtBack.removeFirst()
                hosted = false
                if (broughtBack.size >= 4) { method = "closes by itself again and again: tap to open it"; HomeLog.add("ZONE", "$p keeps closing — left alone"); return@execute }
                broughtBack.addLast(now)
                HomeLog.add("ZONE", "$p has closed — starting it again")
                onGone()
                runCatching { host(p, null) }.onFailure { fail("watch: ${it.message}") }
            } finally { watching = false }
        }
    }
    @Volatile private var watching = false
    /** Its card was tapped: the app that kept closing gets another try. */
    fun reopen() { val p = pkg ?: return; if (!hosted && failed == null) { broughtBack.clear(); restart(p) {} } }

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
        if (old != null && old != p) stackOf(old, id)?.let {
            DockLink.root(app, "am display move-stack ${it.stackId} 0")
            // It lands full screen on top of Car home: behind it instead.
            runCatching { (activity.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(activity.taskId, 0) }
        }
        lockRotation(id)
        // Right after a start of the car Dock may not have root yet: wait for it (up to 2 min) rather than
        // giving up on the map area for good (2026-12-21: "no root?" → floating window until a restart).
        var list = DockLink.root(app, "am stack list")
        var waitedRoot = 0
        while (list == null && waitedRoot < 120_000) {
            if (waitedRoot == 0) HomeLog.add("EMBED", "no root via Dock yet — waiting for it")
            Thread.sleep(3000); waitedRoot += 3000
            list = DockLink.root(app, "am stack list")
        }
        if (list == null) return fail("Dock can't read the window list (no root?)")
        if (waitedRoot > 0) { HomeLog.add("EMBED", "root there after ${waitedRoot / 1000} s"); lockedDisplay = -1; lockRotation(id) }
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
            // On the car Android sometimes says "ok" but opens the app on the main screen (Waze's
            // launcher activity hands over to a new task there). Moving its stack works: do that.
            // A cold start (after a restart of Waze or the car) can take seconds: watch for it up to 10 s,
            // never give up just because it isn't there yet (2026-12-21: gave up after 1.2 s → floating window).
            val until = SystemClock.uptimeMillis() + 10_000
            while (SystemClock.uptimeMillis() < until) {
                Thread.sleep(500)
                val landed = StackList.parse(DockLink.root(app, "am stack list").orEmpty()).firstOrNull { it.pkg == p } ?: continue
                if (landed.displayId == id) break
                HomeLog.add("EMBED", "$p opened on display ${landed.displayId}, moving it here")
                DockLink.root(app, "am display move-stack ${landed.stackId} $id")
                break
            }
        }
        Thread.sleep(1200)
        // A window that was freeform keeps its old bounds on the new display: make it fill ours.
        if (StackList.parse(DockLink.root(app, "am stack list").orEmpty()).any { it.pkg == p && it.displayId == id && it.mode != "fullscreen" }) {
            HomeLog.add("EMBED", "fill display: ${DockLink.call(app, "fullscreen", p)?.getString("out") ?: DockLink.lastError}")
            Thread.sleep(500)
        }
        var now = DockLink.root(app, "am stack list")?.let { StackList.parse(it) }.orEmpty()
        // Last try before the floating window: wherever the app is now, move it here once more.
        now.firstOrNull { it.pkg == p && it.displayId != id }?.let { elsewhere ->
            HomeLog.add("EMBED", "$p still on display ${elsewhere.displayId}: moving it once more")
            DockLink.root(app, "am display move-stack ${elsewhere.stackId} $id")
            Thread.sleep(1200)
            if (StackList.parse(DockLink.root(app, "am stack list").orEmpty()).any { it.pkg == p && it.displayId == id && it.mode != "fullscreen" }) DockLink.call(app, "fullscreen", p)
            now = DockLink.root(app, "am stack list")?.let { StackList.parse(it) }.orEmpty()
        }
        if (now.any { it.pkg == p && it.displayId == id }) ok(if (t != null) "embedded (moved, state kept)" else "embedded (started)")
        else fail("Android didn't put $p on the embedded display")
    }

    @Volatile private var lockedDisplay = -1

    /**
     * Keep our display upright. Waze asks for landscape; on a zone taller than wide Android then turns
     * the whole virtual display 90° and Waze shows as a small letterboxed strip. Locked, Waze lays
     * itself out for the zone as it is. Once per display.
     */
    private fun lockRotation(id: Int) {
        if (lockedDisplay == id) return
        val a = DockLink.root(app, "wm set-fix-to-user-rotation -d $id enabled")
        val b = DockLink.root(app, "wm set-user-rotation lock -d $id 0")
        if (a != null && b != null) lockedDisplay = id
        else HomeLog.add("EMBED", "rotation lock refused (Dock too old?) — Waze may be letterboxed")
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
