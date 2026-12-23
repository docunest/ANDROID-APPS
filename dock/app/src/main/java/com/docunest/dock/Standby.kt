package com.docunest.dock

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock

/**
 * Car home does Dock's work itself since 2026-12-23 (its background part, com.docunest.dock.home.core). Dock hands over its
 * root key once ([key]), then does nothing but ask every 5 s "are you there?". No answer for 3 minutes (a broken update, say):
 * Dock works again, and with it the updates that can repair Car home. As soon as Car home answers, Dock steps back.
 */
object Standby {
    private const val LOST_MS = 3 * 60_000L
    private val core by lazy { Uri.parse("content://com.docunest.dock.home.core") }
    private val worker by lazy { Handler(HandlerThread("standby").apply { start() }.looper) }
    private val callPage = android.content.ComponentName("com.wits.ksw.bt", "com.wits.ksw.bt.Bt6CallActivity")
    /** Dock's own service does the work. */
    @Volatile var working = false
    @Volatile private var lastOk = 0L
    @Volatile private var takenOver = false
    private var watching = false

    private fun sp(c: Context) = c.getSharedPreferences("standby", Context.MODE_PRIVATE)

    /** Dock keeps still. */
    fun on(c: Context) = sp(c).getBoolean("on", false) && !takenOver

    /** Pure: tested. */
    enum class Do { NOTHING, STEP_BACK, TAKE_OVER }
    fun next(answers: Boolean, working: Boolean, silentMs: Long): Do = when {
        answers && working -> Do.STEP_BACK
        !answers && !working && silentMs >= LOST_MS -> Do.TAKE_OVER
        else -> Do.NOTHING
    }

    private fun ping(c: Context): Boolean = runCatching {
        c.contentResolver.acquireUnstableContentProviderClient(core)?.use { it.call("ping", null, null)?.getBoolean("ready") }
    }.getOrNull() == true

    @Volatile private var askedAt = 0L
    /** Asks on a thread of its own: a stuck Car home can hold a call for ever, and the clock in [watch] must go on. */
    private fun ask(c: Context) {
        val now = SystemClock.elapsedRealtime()
        if (askedAt != 0L && now - askedAt < 60_000L) return // still waiting for the last one
        askedAt = now
        Thread({
            val ok = ping(c)
            if (askedAt == now) { askedAt = 0; answered = ok; if (ok) lastOk = SystemClock.elapsedRealtime() }
        }, "standby-ask").start()
    }
    @Volatile private var answered = false

    /** For the handover test and the log. */
    fun state() = "watching $watching working $working silent ${(SystemClock.elapsedRealtime() - lastOk) / 1000} s"

    /** Someone called ([HomeLink]) while our service isn't there: without it nobody would watch. */
    fun ensure(c: Context) { if (!watching && Prefs(c).startOnBoot) Handler(c.mainLooper).post { runCatching { DockService.start(c) } } }

    fun watch(c: Context) {
        if (watching) return
        watching = true
        lastOk = SystemClock.elapsedRealtime()
        val app = c.applicationContext
        worker.post(object : Runnable {
            override fun run() {
                ask(app)
                val now = SystemClock.elapsedRealtime()
                when (next(answered && now - lastOk < 15_000L, working, now - lastOk)) {
                    Do.STEP_BACK -> {
                        sp(app).edit().putBoolean("on", true).commit()
                        DebugLog.log("APP", "Car home does the work now: Dock goes to standby")
                        runCatching { DebugLog.uploadNow(app) }
                        // The surest way to stop every loop and window: Android starts the service again, and it keeps still.
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                    Do.TAKE_OVER -> {
                        takenOver = true
                        android.util.Log.i("DockStandby", "Car home doesn't answer: Dock works again")
                        // Car home's call card is gone with it: the unit's own call page back (this restarts its Bluetooth app if it was off).
                        Thread { runCatching { if (app.packageManager.getComponentEnabledSetting(callPage) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) Root.run("pm enable ${callPage.flattenToShortString()}", "sleep 2", "am startservice com.wits.ksw.bt/.BTService") } }.start()
                        Handler(app.mainLooper).post { DockService.start(app); PowerOn.onIgnition(app, "Car home doesn't answer") }
                    }
                    Do.NOTHING -> {}
                }
                worker.postDelayed(this, 5_000)
            }
        })
    }

    /** The adb key the unit already trusts, for Car home. */
    fun key(c: Context): Pair<ByteArray, ByteArray>? {
        val d = java.io.File(c.filesDir, "adb")
        return runCatching { java.io.File(d, "adbkey").readBytes() to java.io.File(d, "adbkey.x509").readBytes() }.getOrNull()
    }
}
