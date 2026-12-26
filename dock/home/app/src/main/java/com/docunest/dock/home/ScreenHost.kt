package com.docunest.dock.home

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.view.InputEvent
import android.view.MotionEvent
import android.view.Surface

/**
 * Owns the display Waze runs on. A process of its own, started by Dock as Android's system user (uid 1000).
 *
 * Why: Android 10/11 lets an app open its next screen on somebody else's virtual display only when the system owns that
 * display. On Car home's own one every screen Waze opened by itself was refused ("App does not support launch on secondary
 * displays") and Waze landed full screen on the unit (read in the car's log, 2026-12-22). It also outlives Car home: after
 * a restart or an update Waze is still there, untouched. And it can hand touches over as they are (drags, pinches).
 *
 * Only Car home's own user may talk to it. When Car home is gone for [ALONE_MS] it ends; Waze then moves to the main screen.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
object ScreenHost {
    const val NAME = "docunest.screen"
    const val ATTACH = 1; const val SCREEN = 2; const val TOUCH = 3; const val QUIT = 4; const val START = 5
    private const val ALONE_MS = 60_000L
    /** Raise it when this file changes: only then is a running one replaced (Waze jumps to the main screen for a moment). */
    const val VERSION = 1

    /** args: Car home's uid. */
    @JvmStatic fun main(args: Array<String>) {
        Looper.prepareMainLooper()
        val at = Class.forName("android.app.ActivityThread")
        val context = at.getMethod("getSystemContext").invoke(at.getMethod("systemMain").invoke(null)) as Context
        Class.forName("android.os.ServiceManager").getMethod("addService", String::class.java, IBinder::class.java).invoke(null, NAME, Host(context, args[0].toInt()))
        println("ok")
        Looper.loop()
    }

    private class Host(private val context: Context, private val owner: Int) : Binder() {
        private val main = Handler(Looper.getMainLooper())
        private var display: VirtualDisplay? = null
        private var client: IBinder? = null
        private val end = Runnable { quit() }
        private val input = Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!!
        private val inject = input.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        private val onDisplay = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)

        init { main.postDelayed(end, ALONE_MS) }
        private fun quit() { display?.release(); Runtime.getRuntime().exit(0) }
        private fun id() = display?.display?.displayId ?: -1

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code < ATTACH || code > START) return super.onTransact(code, data, reply, flags)
            if (getCallingUid() != owner) throw SecurityException("not Car home")
            val me = clearCallingIdentity() // from here on the system user acts, not Car home
            try {
                synchronized(this) {
                    when (code) {
                        ATTACH -> {
                            val c = data.readStrongBinder(); client = c; main.removeCallbacks(end)
                            runCatching { c.linkToDeath({ gone(c) }, 0) }.onFailure { gone(c) }
                            reply?.writeInt(VERSION); reply?.writeInt(id())
                        }
                        SCREEN -> {
                            val w = data.readInt(); val h = data.readInt(); val dpi = data.readInt()
                            val s = if (data.readInt() == 1) Surface.CREATOR.createFromParcel(data) else null
                            val d = display
                            if (d == null) {
                                if (s != null || w > 0) display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).createVirtualDisplay("CarHomePrimary", w, h, dpi, s,
                                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
                            } else { if (w > 0) d.resize(w, h, dpi); d.surface = s }
                            reply?.writeInt(id())
                        }
                        TOUCH -> { val e = MotionEvent.CREATOR.createFromParcel(data); onDisplay.invoke(e, id()); inject.invoke(input, e, 0); e.recycle() }
                        QUIT -> main.post { quit() }
                        // Start an app on this display, as the system (owner, 2026-12-26): no root queue to wait in at power-on.
                        START -> {
                            val comp = android.content.ComponentName.unflattenFromString(data.readString().orEmpty())
                            val ok = comp != null && id() >= 0 && runCatching {
                                val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                                    .setComponent(comp).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(i, android.app.ActivityOptions.makeBasic().setLaunchDisplayId(id()).toBundle())
                            }.isSuccess
                            reply?.writeInt(if (ok) 1 else 0)
                        }
                    }
                }
            } finally { restoreCallingIdentity(me) }
            return true
        }

        /** Car home closed or crashed: nothing to draw into, but Waze stays for its return. */
        private fun gone(c: IBinder) = synchronized(this) { if (client === c) { client = null; display?.surface = null; main.postDelayed(end, ALONE_MS) } }
    }

    // ---- Car home's side ----
    class Link private constructor(private val b: IBinder, val version: Int, var displayId: Int) {
        val alive get() = b.isBinderAlive
        fun onDeath(run: () -> Unit) { runCatching { b.linkToDeath({ run() }, 0) }.onFailure { run() } }

        /** The picture's size and where it's drawn ([w] = 0: only the latter); returns the display's number, -1 when it failed. */
        fun screen(w: Int, h: Int, dpi: Int, s: Surface?): Int = call(b, SCREEN, 0, { p ->
            p.writeInt(w); p.writeInt(h); p.writeInt(dpi)
            if (s != null && s.isValid) { p.writeInt(1); s.writeToParcel(p, 0) } else p.writeInt(0)
        }) { it.readInt() }?.also { displayId = it } ?: -1
        /** Starts [component] ("pkg/.Activity") on the display, as the system. False when this screen host is older or it failed. */
        fun start(component: String): Boolean = call(b, START, 0, { it.writeString(component) }) { it.readInt() == 1 } == true
        fun touch(e: MotionEvent): Boolean = call(b, TOUCH, IBinder.FLAG_ONEWAY, { e.writeToParcel(it, 0) }) { true } == true
        fun quit() { call(b, QUIT, IBinder.FLAG_ONEWAY, {}) { } }

        companion object {
            private val me = Binder()
            /** The running one, or null. */
            fun find(): Link? {
                val b = runCatching { Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, NAME) as IBinder? }.getOrNull() ?: return null
                return call(b, ATTACH, 0, { it.writeStrongBinder(me) }) { Link(b, it.readInt(), it.readInt()) }
            }
            private fun <T> call(b: IBinder, code: Int, flags: Int, put: (Parcel) -> Unit, get: (Parcel) -> T): T? {
                val d = Parcel.obtain(); val r = if (flags == 0) Parcel.obtain() else null
                return try { put(d); if (b.transact(code, d, r, flags)) get(r ?: d) else null } catch (e: Exception) { null } finally { d.recycle(); r?.recycle() }
            }
        }
    }
}
