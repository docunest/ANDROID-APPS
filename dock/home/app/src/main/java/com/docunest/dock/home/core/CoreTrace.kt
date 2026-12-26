package com.docunest.dock.home.core

import android.os.SystemClock
import com.docunest.dock.home.BootTrace

/**
 * The background part's side of [BootTrace]: root commands that take over 200 ms in the first 5 minutes after power-on
 * (tag WAIT), and once per power-on Android's own boot milestones (tag BOOT), all in seconds since power-on.
 */
object CoreTrace {
    @Volatile private var told = 0

    inline fun <T> wait(what: String, block: () -> T): T {
        val t = SystemClock.uptimeMillis()
        try { return block() } finally { slow(what, SystemClock.uptimeMillis() - t) }
    }
    fun slow(what: String, ms: Long) {
        if (ms <= BootTrace.SLOW_MS || SystemClock.elapsedRealtime() > BootTrace.WINDOW_MS || told >= 120) return
        told++
        DebugLog.log("WAIT", "${what.take(160)} took $ms ms (ended at ${BootTrace.at()})")
    }

    /** At the background part's start: when it began; a minute later, Android's milestones of this power-on. */
    fun started() {
        if (SystemClock.elapsedRealtime() > BootTrace.WINDOW_MS) return
        DebugLog.log("BOOT", "Car home's background part started at ${BootTrace.at()}")
        Thread {
            Thread.sleep((60_000 - SystemClock.elapsedRealtime()).coerceIn(0, 60_000))
            val ev = Root.output("logcat -b events -d -t 20000 | grep -E 'boot_progress|sf_stop_bootanim|wm_boot_animation_done'; true").orEmpty()
            val init = Root.output("getprop ro.boottime.init")?.trim()?.toLongOrNull()
            DebugLog.log("BOOT", "Android: " + BootTrace.android(ev, init))
        }.start()
    }
}
