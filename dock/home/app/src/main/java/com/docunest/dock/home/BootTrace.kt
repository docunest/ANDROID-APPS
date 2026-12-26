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

    /** "Command 'x' action=y took 1234ms" from the kernel log (init): the slowest, "x 1.2 s". */
    fun slowInit(dmesg: String, n: Int = 8): List<String> =
        Regex("""Command '([^']+)'[^\n]*?took (\d+)ms""").findAll(plain(dmesg)).map { it.groupValues[1].take(90) to it.groupValues[2].toLong() }
            .filter { it.second >= SLOW_MS }.sortedByDescending { it.second }.take(n).map { "${it.first} ${at(it.second)}" }.toList()

    /** "SystemServerTiming: StartX took to complete: 1234ms" (Android's system services): the slowest. */
    fun slowServices(log: String, n: Int = 10): List<String> =
        Regex("""SystemServerTiming(?:Async)?: (\S+) took to complete: (\d+)ms""").findAll(log).map { it.groupValues[1] to it.groupValues[2].toLong() }
            .filter { it.second >= SLOW_MS }.sortedByDescending { it.second }.take(n).map { "${it.first} ${at(it.second)}" }.toList()

    /** Apps Android started before [untilS] (events log with -v uptime: "  12.345 … am_proc_start: [0,pid,uid,name,type,comp]"). */
    fun appsStarted(events: String, untilS: Double): List<String> =
        Regex("""^\s*(\d+\.\d+)\s.*?am_proc_start: \[\d+,\d+,\d+,([^,\]]+),([^,\]]+)""", RegexOption.MULTILINE).findAll(events)
            .map { Triple(it.groupValues[1].toDouble(), it.groupValues[2], it.groupValues[3]) }
            .filter { it.first <= untilS }.map { "${it.second} (${it.third}) %.1f s".format(java.util.Locale.US, it.first) }.toList()

    /** "[ro.boottime.name]: [ns]": the services init started, in order. */
    fun services(props: String): List<Pair<String, Long>> =
        Regex("""\[ro\.boottime\.([^\]]+)\]: \[(\d+)\]""").findAll(props).map { it.groupValues[1] to it.groupValues[2].toLong() / 1_000_000 }
            .sortedBy { it.second }.toList()

    /** When the boot animation ended, from the events log with -v uptime. */
    fun animationDone(events: String): Double? =
        Regex("""^\s*(\d+\.\d+)\s.*?(?:wm_boot_animation_done|sf_stop_bootanim)""", RegexOption.MULTILINE).find(events)?.groupValues?.get(1)?.toDouble()

    /** The kernel's longest silences: between two lines of its log "[   12.345678] …", "4.1 s before: <line>". */
    /** The kernel log without its colour codes (this unit prints them). */
    fun plain(s: String) = s.replace(Regex("\u001B?\\[[0-9;]*m"), "")

    fun gaps(dmesg: String, n: Int = 8): List<String> {
        val rx = Regex("""^\[\s*(\d+\.\d+)\]\s?(.*)$""")
        var prev: Double? = null
        val out = ArrayList<Pair<Double, String>>()
        for (l in plain(dmesg).lineSequence()) {
            if (l.contains("audit") || l.contains("avc:")) continue // security-warning noise, not the boot
            val m = rx.find(l) ?: continue
            val t = m.groupValues[1].toDouble()
            prev?.let { if (t - it >= 0.2) out += (t - it) to "%.1f s: %s".format(java.util.Locale.US, t, m.groupValues[2].take(110)) }
            prev = t
        }
        return out.sortedByDescending { it.first }.take(n).map { "%.1f s before %s".format(java.util.Locale.US, it.first, it.second) }
    }

    /**
     * Android's bootchart (init samples /proc every 200 ms while booting when /data/bootchart/enabled exists): the processes that
     * used the most CPU by the end, "name 3.2 s CPU (started 6.1 s)". [hz]: the kernel's ticks per second.
     */
    fun cpuHogs(procPs: String, hz: Int = 100, n: Int = 12): List<String> {
        val last = procPs.trim().split(Regex("""\n\s*\n""")).lastOrNull() ?: return emptyList()
        return last.lines().drop(1).mapNotNull { l ->
            val close = l.lastIndexOf(')'); val open = l.indexOf('(')
            if (open < 0 || close < open) return@mapNotNull null
            val f = l.substring(close + 2).split(' ')
            if (f.size < 20) return@mapNotNull null
            val cpu = (f[11].toLongOrNull() ?: 0) + (f[12].toLongOrNull() ?: 0) // utime, stime
            val start = f[19].toLongOrNull() ?: 0
            Triple(l.substring(open + 1, close), cpu, start)
        }.sortedByDescending { it.second }.take(n).filter { it.second > 0 }
            .map { "%s %.1f s CPU (started %.1f s)".format(java.util.Locale.US, it.first, it.second.toDouble() / hz, it.third.toDouble() / hz) }
    }

    /**
     * Android's `top -b -d 3 … -o PID,%CPU,NAME` frames (started at the background part's start, [endS] = when read): one line
     * per 3 s, "top at ~24 s: system_server 180 %, com.waze 95 %…" (% of one core; 8 cores = 800 %).
     */
    fun topFrames(top: String, endS: Double, n: Int = 4): List<String> {
        val frames = ArrayList<List<Pair<String, Double>>>(); var cur: ArrayList<Pair<String, Double>>? = null
        for (l in top.lineSequence()) {
            val t = l.trim()
            if (t.startsWith("Tasks:")) { cur?.let { frames += it }; cur = ArrayList(); continue }
            val f = t.split(Regex("\\s+"))
            if (cur != null && f.size >= 3 && f[0].toIntOrNull() != null) f[1].toDoubleOrNull()?.let { cur!!.add(f.drop(2).joinToString(" ").substringAfterLast('/') to it) }
        }
        cur?.let { frames += it }
        if (frames.isEmpty()) return emptyList()
        // The first frame counts since the process started: skip it. Times from the end backwards, 3 s apart.
        val use = frames.drop(1); val first = endS - 3.0 * (frames.size - 1)
        return use.mapIndexed { i, fr ->
            "top at ~%.0f s: ".format(java.util.Locale.US, first + 3.0 * (i + 1)) + fr.filter { it.second >= 5 }.sortedByDescending { it.second }.take(n)
                .joinToString(", ") { "${it.first} %.0f %%".format(java.util.Locale.US, it.second) }.ifEmpty { "nothing over 5 %" }
        }
    }
}
