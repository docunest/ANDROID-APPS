package com.docunest.dock.home

import android.os.SystemClock

/**
 * Where the time goes after the car is switched on (owner, 2026-12-26: "report the last boot with every step and the time it
 * took; mention every wait of our scripts over 200 ms"). Times are seconds since power-on (the unit's clock is wrong until
 * the network fixes it, so log times between can't be trusted, these can). Only in the first [WINDOW_MS] after power-on, or
 * while Waze is starting ([watching]); at most [MAX] wait lines per run.
 */
object BootTrace {
    const val WINDOW_MS = 5 * 60_000L
    const val SLOW_MS = 200L
    private const val MAX = 80
    @Volatile var watching = false
    @Volatile private var told = 0

    fun since() = SystemClock.elapsedRealtime()
    fun on() = watching || since() < WINDOW_MS
    fun at(ms: Long = since()) = "%.1f s".format(java.util.Locale.US, ms / 1000.0)

    /** A moment of the start, with its time since power-on. */
    fun mark(what: String) { if (on()) HomeLog.add("BOOT", "$what at ${at()}") }

    /** [block], and a WAIT line if it took longer than [SLOW_MS] during the start. */
    inline fun <T> wait(what: String, block: () -> T): T {
        val t = SystemClock.uptimeMillis()
        try { return block() } finally { slow(what, SystemClock.uptimeMillis() - t) }
    }
    fun slow(what: String, ms: Long) {
        if (ms <= SLOW_MS || !on() || told >= MAX) return
        told++
        HomeLog.add("WAIT", "$what took $ms ms (ended at ${at()})")
    }

    /** Android's own boot milestones from its events log ("boot_progress_start: 6123" = ms since power-on), in plain words. */
    fun android(events: String, initNs: Long?): String {
        val names = linkedMapOf(
            "boot_progress_start" to "Android's core starts", "boot_progress_preload_end" to "classes loaded",
            "boot_progress_system_run" to "system starts", "boot_progress_pms_ready" to "apps scanned",
            "boot_progress_ams_ready" to "system ready", "boot_progress_enable_screen" to "screen on",
            "sf_stop_bootanim" to "boot animation off", "wm_boot_animation_done" to "boot animation done",
        )
        val got = HashMap<String, Long>()
        Regex("""(boot_progress_\w+|sf_stop_bootanim|wm_boot_animation_done): \[?(\d+)""").findAll(events).forEach { m ->
            got.putIfAbsent(m.groupValues[1], m.groupValues[2].toLong())
        }
        val parts = ArrayList<String>()
        initNs?.let { parts += "kernel ready ${at(it / 1_000_000)}" }
        names.forEach { (k, label) -> got[k]?.let { parts += "$label ${at(it)}" } }
        return parts.joinToString(" · ").ifEmpty { "no boot milestones in Android's events log" }
    }
}
