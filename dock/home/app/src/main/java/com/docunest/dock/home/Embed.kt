package com.docunest.dock.home

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import java.util.concurrent.Executors

/**
 * The primary app (Waze) inside Car home (SPEC §5, first choice):
 *
 *  - A display of its own that draws into a SurfaceView exactly over the primary zone. Android's system user owns it
 *    ([ScreenHost], started by Dock), else Android refuses every screen Waze opens by itself and throws it full screen.
 *  - Dock (root) moves the app's running task onto it (`am display move-stack`, the route stays) or starts it there.
 *  - Touches go to that display as they are, several fingers too.
 *  - Its size follows the zone in one way only: zone → the view (at once, the picture stretches) → when the finger rests the
 *    view's buffer → [surfaceChanged] → the display. Never the display before the buffer, and never without a surface in
 *    between: both left Waze at an old size, and one crashed it (2026-12-22).
 *
 * Anything failing → [onFail], the caller falls back to a freeform window ([Zone]); tried again after some minutes.
 */
class Embed(private val activity: Activity, parent: FrameLayout, private val onFail: (String) -> Unit) : SurfaceHolder.Callback {
    private val app = activity.applicationContext
    private val worker = Executors.newSingleThreadExecutor() // moves the app; may take many seconds
    private val pen = Executors.newSingleThreadExecutor()    // the display's size and surface; never waits for the worker
    val view = SurfaceView(activity)
    @Volatile private var link: ScreenHost.Link? = null
    @Volatile var pkg: String? = null
        private set
    @Volatile var method = "off"
        private set
    @Volatile var failed: String? = null
        private set
    @Volatile private var hosted = false
    private var rect = Rect()
    /** What the display draws into now, and its size. */
    @Volatile private var surface: Surface? = null
    @Volatile private var bufW = 0
    @Volatile private var bufH = 0
    /** Over the map area until the app is there: it used to be a black hole for up to 20 s after switching the car on (owner, 2026-12-22). */
    private val coverText = android.widget.TextView(activity).apply { setTextColor(0xFFB6C1CE.toInt()); textSize = 20f; gravity = android.view.Gravity.CENTER }
    /** What is going on, in plain words with times ([StartSteps]): only after a tap on the small ⓘ, so passengers just see "Waze is starting…". */
    val steps = StartSteps { SystemClock.elapsedRealtime() }
    private val stepText = android.widget.TextView(activity).apply { setTextColor(0xFF8D9AAB.toInt()); textSize = 15f; setLineSpacing(0f, 1.25f); gravity = android.view.Gravity.START; visibility = View.GONE }
    private val info = android.widget.TextView(activity).apply { text = "ⓘ"; setTextColor(0xFF56616F.toInt()); textSize = 20f; gravity = android.view.Gravity.CENTER; contentDescription = "What is happening" }
    private val cover = FrameLayout(activity).apply {
        setBackgroundColor(0xFF0A0F16.toInt()); visibility = View.GONE; isClickable = true
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT; val d = activity.resources.displayMetrics.density
        addView(android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(coverText)
            addView(stepText, android.widget.LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = (14 * d).toInt() })
        }, FrameLayout.LayoutParams(wrap, wrap, android.view.Gravity.CENTER))
        addView(info, FrameLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt(), android.view.Gravity.BOTTOM or android.view.Gravity.END))
    }
    private val showSteps = object : Runnable {
        override fun run() {
            if (cover.visibility != View.VISIBLE || stepText.visibility != View.VISIBLE) return
            stepText.text = steps.lines().joinToString("\n")
            view.postDelayed(this, 300)
        }
    }
    private val label get() = runCatching { app.packageManager.run { getApplicationLabel(getApplicationInfo(pkg.orEmpty(), 0)) } }.getOrNull()?.toString() ?: "Map"
    private val dpi get() = activity.resources.displayMetrics.densityDpi

    init {
        view.holder.addCallback(this)
        view.visibility = View.GONE
        parent.addView(view, FrameLayout.LayoutParams(1, 1))
        view.setOnTouchListener { _, e -> touch(e); true }
        parent.addView(cover, FrameLayout.LayoutParams(1, 1))
        info.setOnClickListener { stepText.visibility = if (stepText.visibility == View.VISIBLE) View.GONE else View.VISIBLE; view.removeCallbacks(showSteps); showSteps.run() }
    }

    private fun covered(on: Boolean) = activity.runOnUiThread {
        if (on) { coverText.text = "$label is starting…"; stepText.visibility = View.GONE }
        cover.visibility = if (on) View.VISIBLE else View.GONE
    }

    val displayId: Int get() = link?.takeIf { it.alive }?.displayId ?: -1
    val active: Boolean get() = hosted && failed == null

    /** Show the zone at [r] (screen px) with [newPkg] inside. */
    fun place(r: Rect, newPkg: String) {
        if (failed != null) return onFail(failed!!)
        val first = view.visibility != View.VISIBLE
        if (r != rect || first) {
            rect = Rect(r)
            val lp = view.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = r.left; lp.topMargin = r.top; lp.width = r.width(); lp.height = r.height()
            view.layoutParams = lp
            cover.layoutParams = FrameLayout.LayoutParams(lp.width, lp.height).also { it.leftMargin = lp.leftMargin; it.topMargin = lp.topMargin }
            view.visibility = View.VISIBLE
            view.removeCallbacks(settle)
            if (first) settle.run() else view.postDelayed(settle, SETTLE_MS)
        }
        if (newPkg != pkg || !hosted) {
            val old = pkg
            pkg = newPkg
            steps.start(SystemClock.elapsedRealtime().takeIf { old == null && it < 3 * 60_000L }); BootTrace.watching = true
            covered(true)
            worker.execute { runCatching { host(newPkg, old) }.onFailure { fail("embed error: ${it.message}") } }
        }
    }

    /** The zone rests: the buffer gets its size, the display follows in [surfaceChanged]. */
    private val settle = Runnable { if (rect.width() > 0 && rect.height() > 0) view.holder.setFixedSize(rect.width(), rect.height()) }

    override fun surfaceCreated(holder: SurfaceHolder) {} // surfaceChanged always follows
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surface = holder.surface; bufW = width; bufH = height
        pen.execute { if (connect()) draw() }
        nudges.forEach { (r, ms) -> view.removeCallbacks(r); view.postDelayed(r, ms) }
    }
    /** Waze often keeps painting its map for the old size after it grew (4 of 12 times, black beside it): a tiny change once it's calm makes it look again; once more later, as one missed 1 in 28. */
    private val nudges = listOf(700L to 2, 2500L to 4).map { (ms, less) ->
        Runnable { val w = bufW; val h = bufH; pen.execute { if (surface != null && w == bufW && h == bufH && h > 100) link?.screen(w, h - less, dpi, surface) } } to ms
    }
    /** Keep the display (and the app on it) while Car home is in the background. */
    override fun surfaceDestroyed(holder: SurfaceHolder) { surface = null; pen.execute { link?.screen(0, 0, 0, null) } }

    private fun draw() {
        val s = surface ?: return; val w = bufW; val h = bufH; val l = link ?: return
        val had = l.displayId
        if (l.screen(w, h, dpi, s) < 0) HomeLog.add("EMBED", "no display from the screen host")
        else {
            if (had != l.displayId) HomeLog.add("EMBED", "display ${l.displayId} ${w}×$h (system's)")
            // For the next power-on: the background part makes the display and starts the app in it right away (EarlyZone).
            pkg?.let { p -> runCatching { val f = java.io.File(app.filesDir, EarlyZone.FILE); val t = "$w $h $dpi $p"; if (!f.exists() || f.readText() != t) f.writeText(t) } }
        }
    }

    /** The screen host: the running one if it's this version's, else a fresh one through Dock. Waits for Dock's root after a start. Blocking. */
    @Synchronized private fun connect(): Boolean {
        link?.let { if (it.alive) return true }
        link = null
        val until = SystemClock.uptimeMillis() + 120_000; var told = false; val from = SystemClock.uptimeMillis()
        try {
        while (SystemClock.uptimeMillis() < until) {
            val l = ScreenHost.Link.find()
            if (l != null && l.version == ScreenHost.VERSION) { link = l; l.onDeath { view.postDelayed({ check(true) {} }, 300) }; if (l.displayId >= 0) HomeLog.add("EMBED", "display ${l.displayId} still there"); return true }
            if (l != null) { HomeLog.add("EMBED", "screen host ${l.version} → ${ScreenHost.VERSION}"); l.quit(); Thread.sleep(700) }
            if (DockLink.call(app, "screenHost")?.getBoolean("ok") == true) for (i in 0 until 160) {
                Thread.sleep(50)
                if (ScreenHost.Link.find()?.let { it.version == ScreenHost.VERSION } == true) break
            } else { if (!told) { told = true; HomeLog.add("EMBED", "no root via Dock yet — waiting for it") }; Thread.sleep(300) }
        }
        return false
        } finally { BootTrace.slow("waiting for the screen host (root)", SystemClock.uptimeMillis() - from) }
    }

    /** Connected and with a display to put the app on. Blocking. */
    private fun ready(): Int {
        steps.step("Waiting for the unit to give Dock control")
        if (!connect()) return -1
        steps.step("Making room for the map")
        val from = SystemClock.uptimeMillis()
        for (i in 0 until 125) {
            if (displayId >= 0) { BootTrace.slow("waiting for the map area's display ($i × 40 ms)", SystemClock.uptimeMillis() - from); return displayId }
            if (surface != null) pen.execute { draw() }
            else if (i % 38 == 8) front() // covered by the app itself: nothing to draw into until Car home shows again
            Thread.sleep(40)
        }
        return displayId
    }

    /** Restart: the app was force-stopped; start it again on our display. [done] runs on the worker. */
    fun restart(p: String, done: () -> Unit) {
        hosted = false
        pkg = p
        steps.start(); BootTrace.watching = true
        covered(true)
        worker.execute {
            runCatching { host(p, null) }.onFailure { fail("restart: ${it.message}") }
            done()
        }
    }

    /** Android's window list: from the screen host (milliseconds, no root); through root only if this host can't. */
    private fun stacks(): List<StackList.Task> = link?.takeIf { it.alive }?.apps()
        ?: DockLink.call(app, "stacks")?.getString("out")?.let { StackList.parse(it) }.orEmpty()

    /** The screen host says when the app on top of the display changes (owner, 2026-12-26: "never wait for Waze, listen"). */
    private val topEvent = Object()
    @Volatile private var top = ""
    init { ScreenHost.Link.onTop = { t -> top = t; synchronized(topEvent) { topEvent.notifyAll() } } }
    /** Up to [ms], woken early by the screen host's news. */
    private fun listen(ms: Long) { synchronized(topEvent) { topEvent.wait(ms) } }
    private fun front() { runCatching { (activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).moveTaskToFront(activity.taskId, 0) } }

    private var gone = 0
    private val broughtBack = ArrayDeque<Long>()
    @Volatile private var checking = false

    /**
     * Is the app still where it belongs? Every ~10 s ([quick] = false), after a destination was sent to it, and when Car home
     * was covered by it. Elsewhere → moved back, no window any more (closed, crashed) → started again, at most 4 times in 10
     * minutes. [onGone] runs before a new start.
     */
    fun check(quick: Boolean, onGone: () -> Unit) {
        val p = pkg ?: return
        if (failed != null || !hosted || checking) return
        checking = true
        worker.execute {
            try {
                if (link?.alive != true) { HomeLog.add("EMBED", "the screen host is gone"); if (!connect()) return@execute; pen.execute { draw() } }
                val list = stacks(); if (list.isEmpty() || !hosted) return@execute
                val mine = list.filter { it.pkg == p }; val id = displayId
                if (mine.any { it.displayId == id } && mine.none { it.displayId == 0 && it.visible }) { gone = 0; return@execute }
                if (mine.isEmpty() && !quick && ++gone < 2) return@execute // it may only be changing screens
                if (mine.isEmpty() && quick) return@execute
                gone = 0
                val now = SystemClock.elapsedRealtime()
                while (broughtBack.isNotEmpty() && now - broughtBack.first() > 10 * 60_000L) broughtBack.removeFirst()
                hosted = false
                if (broughtBack.size >= 4 && mine.isEmpty()) { method = "closes by itself again and again: tap to open it"; HomeLog.add("ZONE", "$p keeps closing — left alone"); return@execute }
                if (mine.isEmpty()) { broughtBack.addLast(now); HomeLog.add("ZONE", "$p has closed — starting it again"); onGone() }
                else HomeLog.add("ZONE", "$p left the map area (display ${mine.first().displayId}) — putting it back")
                runCatching { host(p, null) }.onFailure { fail("check: ${it.message}") }
                front()
            } finally { checking = false }
        }
    }
    /**
     * A destination was sent: Waze asks before it drives off, sometimes twice ("change destination?", then the trip with its blue
     * "Go now"). Press Waze's blue button each time it holds still, at most twice, while the destination is fresh: 45 s, plus 20 s
     * after each press. Android 10 shows accessibility services nothing on the map area's own display, so the button is found in a
     * picture ([GoButton]) and pressed with a touch, as before; it no longer waits for a "TripOverview" screen, which Waze never
     * named on the car (owner, 2026-12-26: "make sure you check both popups"). Each press keeps its picture (files/wazetap/).
     */
    fun startDrive() {
        val run = ++drive
        // After power-on the unit's sound source is "car" and Waze's voice stays silent (owner, 2026-12-30: "why no sound?").
        // "Source = music" hands Android's sound to the car, as the radio does; harmless when it's already so.
        Thread { HomeLog.add("SOUND", if (DockLink.root(app, MUSIC_COMMAND) != null) "drive starts: told the unit source = music" else "drive starts: couldn't tell the unit the source") }.start()
        Thread {
            var last: GoButton.Box? = null; var until = SystemClock.uptimeMillis() + 45_000
            var presses = 0; var pressedAt = 0L; var pressed: GoButton.Box? = null; var tops = ""
            HomeLog.add("ZONE", "waiting for Waze's start button")
            while (run == drive && presses < 2 && SystemClock.uptimeMillis() < until) {
                Thread.sleep(300)
                val here = stacks().firstOrNull { it.pkg == pkg && it.displayId == displayId }
                if (here == null) { last = null; continue }
                if (here.top !in tops) tops += " " + here.top
                val w = bufW; val h = bufH; val b = if (w > 0 && surface != null) picture(w, h) else null
                val box = b?.let { p -> GoButton.find(p, w, h, dpi / 160f) }
                val was = last; last = box
                val now = SystemClock.uptimeMillis()
                if (!GoButton.pressNow(was, box, pressed, now - pressedAt)) continue
                box!!
                keep(b, w, h, "press${presses + 1}")
                val t = SystemClock.uptimeMillis()
                for ((a, dt) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 60L)) {
                    if (dt > 0) Thread.sleep(dt)
                    val e = MotionEvent.obtain(t, t + dt, a, box.x.toFloat(), box.y.toFloat(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                    link?.touch(e); e.recycle()
                }
                presses++; pressed = box; pressedAt = SystemClock.uptimeMillis(); last = null
                until = maxOf(until, pressedAt + 20_000)
                HomeLog.add("ZONE", "Waze's blue button pressed (${presses}) at ${box.x},${box.y} of ${w}x$h · screen ${here.top}")
                Thread.sleep(1200) // the next page slides in
            }
            if (run == drive && presses == 0) {
                val w = bufW; val h = bufH; (if (w > 0 && surface != null) picture(w, h) else null)?.let { keep(it, w, h, "none") }
                HomeLog.add("ZONE", "no blue button in Waze to press (screens:${tops.ifEmpty { " none" }})")
            }
        }.start()
    }
    /** The picture at a press, for checking what was pressed; the last 12 kept. */
    private fun keep(px: IntArray, w: Int, h: Int, what: String) = runCatching {
        val dir = java.io.File(app.filesDir, "wazetap").apply { mkdirs() }
        dir.listFiles()?.sortedBy { it.name }?.dropLast(11)?.forEach { it.delete() }
        val bmp = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        java.io.File(dir, "${System.currentTimeMillis()}-$what.jpg").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, it) }
        bmp.recycle()
    }
    @Volatile private var drive = 0
    private fun picture(w: Int, h: Int): IntArray? {
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888); val done = java.util.concurrent.CountDownLatch(1); var ok = false
        runCatching { android.view.PixelCopy.request(view, bmp, { ok = it == android.view.PixelCopy.SUCCESS; done.countDown() }, view.handler ?: return null) }.onFailure { return null }
        done.await(2, java.util.concurrent.TimeUnit.SECONDS)
        return if (ok) IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) } else null
    }

    /** Its card was tapped: the app that kept closing gets another try. */
    fun reopen() { val p = pkg ?: return; if (!hosted && failed == null) { broughtBack.clear(); restart(p) {} } }

    private fun host(p: String, old: String?) {
        var id = ready()
        if (id < 0) return fail("no display for it (Dock too old, or no root?)")
        // Just after power-on these two commands took 5 s (car, 2026-12-22). They only matter for a zone taller than wide,
        // where Waze would come up turned; otherwise Waze doesn't wait for them.
        if (bufH > bufW) lockRotation(id) else Thread { lockRotation(id) }.start()
        // Started on this display by the background part a moment ago (EarlyZone): no need to read the window list through root
        // (it took 2–4 s at power-on, the root queue being busy then).
        if (p == pkg && EarlyZone.peek(app) && link?.displayId == id) { HomeLog.add("ZONE", "$label already started on display $id at power-on"); ok("embedded (already)"); return }
        steps.step("Checking whether $label is already open")
        var list = stacks(); val listFrom = SystemClock.uptimeMillis(); var tries = 0
        for (i in 0 until 25) { if (list.isNotEmpty()) break; listen(200); tries++; list = stacks() }
        if (tries > 0) BootTrace.slow("reading the window list ($tries retries × 200 ms)", SystemClock.uptimeMillis() - listFrom)
        if (list.isEmpty()) return fail("Dock can't read the window list (no root?)")
        // The previous app goes back to the main screen; it lands on top of Car home: behind it instead.
        if (old != null && old != p) list.firstOrNull { it.pkg == old && it.displayId == id }?.let { DockLink.root(app, "am display move-stack ${it.stackId} 0"); front() }
        val here = list.firstOrNull { it.pkg == p && it.displayId == id }
        var how = "embedded (already)"
        if (here == null) {
            val t = list.firstOrNull { it.pkg == p }
            steps.step(if (t != null) "Moving $label into place" else "Opening $label")
            if (t != null) { how = "embedded (moved, state kept)"; DockLink.root(app, "am display move-stack ${t.stackId} $id") }
            else {
                how = "embedded (started)"
                val comp = app.packageManager.getLaunchIntentForPackage(p)?.component?.flattenToString() ?: return fail("$p not installed")
                DockLink.root(app, "am start --display $id -n $comp")
            }
        }
        // A cold start (after a restart of Waze or the car) can take seconds; one that lands elsewhere is moved, at most 3 times.
        val until = SystemClock.uptimeMillis() + 15_000; var moves = 0; var calm = 0; val coldFrom = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() < until && calm < 2) {
            if (here == null) listen(1_000) // woken when the app shows up on the display
            if (displayId != id) { id = ready(); if (id < 0) break; lockRotation(id); moves = 0; calm = 0 } // the display was made anew meanwhile
            val now = stacks().firstOrNull { it.pkg == p }
            when {
                now == null -> calm = 0
                now.displayId != id -> { calm = 0; if (moves++ >= 3) break; HomeLog.add("EMBED", "$p is on display ${now.displayId}, moving it here"); DockLink.root(app, "am display move-stack ${now.stackId} $id"); front(); Thread.sleep(400) }
                // A window that was freeform keeps its old bounds on the new display: make it fill ours.
                now.mode != "fullscreen" -> { calm = 0; HomeLog.add("EMBED", "fill display: ${DockLink.call(app, "fullscreen", p)?.getString("out") ?: DockLink.lastError}") }
                else -> {
                    calm += if (here != null) 2 else 1
                }
            }
        }
        BootTrace.slow("waiting for $label's window on the map area", SystemClock.uptimeMillis() - coldFrom)
        if (calm > 0) ok(how) else fail("Android didn't put $p on the embedded display")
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

    /** The app was started fresh on our display (not moved): e.g. right after the car was switched on. */
    @Volatile var onStarted: (() -> Unit)? = null

    private fun ok(how: String) {
        hosted = true; tries = 0
        uncover()
        method = how
        steps.step("$label is loading its map")
        if (how.contains("started") || EarlyZone.startedEarly(app)) onStarted?.invoke()
        HomeLog.add("ZONE", "$pkg: $how on display $displayId")
    }

    /** The card goes when the app has really drawn something: its window is there earlier, and black (owner, 2026-12-22). */
    private fun uncover() {
        val p = pkg
        Thread {
            val from = SystemClock.uptimeMillis(); var good = 0
            while (SystemClock.uptimeMillis() - from < 12_000 && p == pkg && hosted) {
                val w = bufW; val h = bufH
                // Waze shows its logo, then black, the logo again, then the map (pictures on the emulator, 2026-12-23):
                // the map has to stay for a moment.
                good = if (surface != null && w > 0 && h > 0 && picture(w, h)?.let { GoButton.drawn(it, w, h) } == true) good + 1 else 0
                if (good >= 4) break
                Thread.sleep(120)
            }
            if (p == pkg && hosted) {
                covered(false)
                if (steps.running) { steps.end(); HomeLog.add("ZONE", "start took ${steps.summary()} · map shown at ${BootTrace.at()} after power-on") }
                BootTrace.watching = false
                HomeLog.add("ZONE", "$p shows after ${SystemClock.uptimeMillis() - from} ms") }
        }.start()
    }

    private var tries = 0
    private fun fail(why: String) {
        failed = why; hosted = false
        if (steps.running) { steps.end(); HomeLog.add("ZONE", "start failed after ${steps.summary()}") }
        BootTrace.watching = false
        covered(false)
        method = "embedding failed"
        val again = listOf(10, 30, 60, 300).getOrElse(tries++) { 900 }
        HomeLog.add("ZONE", "embedding failed: $why — a freeform window for now, next try in $again s")
        activity.runOnUiThread {
            view.visibility = View.GONE
            onFail(why)
            view.postDelayed({ if (failed != null && !activity.isDestroyed) { failed = null; pkg?.let { p -> val r = Rect(rect); rect = Rect(); place(r, p) } } }, again * 1000L)
        }
    }

    // ---- Touch → the display, all fingers. New events with the view's own coordinates, in the display's pixels. ----
    private fun touch(e: MotionEvent) {
        val l = link ?: return; if (view.width == 0 || view.height == 0 || bufW == 0) return
        val kx = bufW.toFloat() / view.width; val ky = bufH.toFloat() / view.height; val n = e.pointerCount
        val props = Array(n) { MotionEvent.PointerProperties().also { p -> e.getPointerProperties(it, p) } }
        val at = Array(n) { MotionEvent.PointerCoords().also { c -> e.getPointerCoords(it, c); c.x *= kx; c.y *= ky } }
        val copy = MotionEvent.obtain(e.downTime, e.eventTime, e.action, n, props, at, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        l.touch(copy); copy.recycle()
    }

    private companion object { const val SETTLE_MS = 220L }
}
