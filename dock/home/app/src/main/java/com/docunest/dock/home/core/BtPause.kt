package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock

/**
 * Bluetooth off for a few minutes, then back by itself (owner, 2026-12-23). The module can't be powered down from here, so:
 * stop its automatic reconnecting (AT#MH), drop the phone (AT#CD), drop it again if it comes back, and at the end allow
 * reconnecting (AT#MG) and connect the phone (AT#CC). A call goes on, on the phone itself. Wi-Fi isn't touched.
 */
object BtPause {
    val CHOICES = listOf(3, 5)
    private const val DROP_AGAIN_MS = 4_000L

    /** Pure: tested. Times are since power-on. */
    enum class Do { END, DROP, WAIT }
    fun next(now: Long, until: Long, phoneConnected: Boolean, droppedAt: Long): Do = when {
        now >= until -> Do.END
        phoneConnected && now - droppedAt >= DROP_AGAIN_MS -> Do.DROP
        else -> Do.WAIT
    }
    /** A pause found at start: null = it belongs to an earlier power-on (or is over), so only put things right. */
    fun resume(now: Long, until: Long): Long? = until.takeIf { it > now && it - now <= CHOICES.max() * 60_000L }

    @Volatile private var until = 0L
    @Volatile private var running = false
    val on: Boolean get() = running
    fun leftS(): Int = if (!running) 0 else ((until - SystemClock.elapsedRealtime()).coerceAtLeast(0) / 1000).toInt()

    private fun sp(c: Context) = c.getSharedPreferences("btPause", Context.MODE_PRIVATE)

    fun start(c: Context, minutes: Int) {
        if (!GocBt.present() || minutes !in CHOICES) return
        DebugLog.log("BT", "owner: Bluetooth off for $minutes min")
        go(c.applicationContext, SystemClock.elapsedRealtime() + minutes * 60_000L)
    }

    fun end() { if (running) { DebugLog.log("BT", "owner: Bluetooth on now"); until = 0 } }

    /** Our process or the unit started again during a pause. */
    fun atStart(c: Context) {
        if (!GocBt.present()) return
        val was = sp(c).getLong("until", 0L)
        if (was != 0L) go(c.applicationContext, resume(SystemClock.elapsedRealtime(), was) ?: 0L)
    }

    @Synchronized private fun go(c: Context, end: Long) {
        until = end
        sp(c).edit().putLong("until", end).commit()
        if (running) return
        running = true
        Thread({
            try {
                val mac = GocBt.phoneMac()
                if (until != 0L) GocBt.send("MH")
                var droppedAt = -DROP_AGAIN_MS; var first = true
                while (true) {
                    val now = SystemClock.elapsedRealtime()
                    when (next(now, until, first || GocBt.state.phoneConnected, droppedAt)) {
                        Do.END -> break
                        Do.DROP -> { GocBt.send("CD"); droppedAt = now; first = false }
                        Do.WAIT -> {}
                    }
                    SystemClock.sleep(500)
                }
                // At power-on the module or our root may need a moment.
                for (i in 0 until 12) { if (GocBt.send("MG")) break; SystemClock.sleep(5_000) }
                sp(c).edit().remove("until").commit()
                running = false
                (mac ?: GocBt.phoneMac())?.let { GocBt.connect(it) }
                DebugLog.log("BT", "Bluetooth pause over: connecting the phone")
            } finally { running = false }
        }, "bt-pause").start()
    }
}
