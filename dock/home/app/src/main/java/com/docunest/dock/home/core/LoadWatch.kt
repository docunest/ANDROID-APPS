package com.docunest.dock.home.core

import android.os.SystemClock
import java.io.File

/**
 * CPU and memory incidents (owner, 2026-12-26: "log when the CPU goes over 80 % and specially 100 %, or memory jumps: which app
 * misbehaves or works at the wrong time"). Every 3 s the unit's own counters (/proc/stat, /proc/meminfo; readable without root on
 * this unit, root otherwise). An incident:
 *  - CPU: ≥ [HIGH] % for two samples in a row; "full" when ≥ [FULL] %. Ends after two samples under [CALM] %. Logged at the end:
 *    how long, peak and average, the apps that used the CPU during it, what was on the screen, temperature and CPU clock.
 *  - Memory: free memory falls by ≥ [JUMP_MB] within a minute, or under [LOW_MB]: the apps that grew, and Android's kills.
 * Tag LOAD, at most [MAX_PER_HOUR] lines an hour. The deciding is pure ([Judge]), tested.
 */
object LoadWatch {
    const val HIGH = 80; const val FULL = 98; const val CALM = 60
    const val JUMP_MB = 250; const val LOW_MB = 250
    private const val MAX_PER_HOUR = 30
    private const val EVERY_MS = 3_000L

    /** The pure part: fed one sample at a time, says when an incident starts and ends. */
    class Judge {
        var on = false; private set
        private var hi = 0; private var lo = 0
        var peak = 0; private set
        private var sum = 0L; private var n = 0
        var fullS = 0L; private set
        var startedAt = 0L; private set
        enum class Event { NONE, START, END }
        fun cpu(pct: Int, now: Long, stepMs: Long = EVERY_MS): Event {
            if (!on) {
                hi = if (pct >= HIGH) hi + 1 else 0
                if (hi >= 2) { on = true; lo = 0; peak = pct; sum = pct.toLong(); n = 1; fullS = if (pct >= FULL) stepMs else 0; startedAt = now - stepMs; return Event.START }
                return Event.NONE
            }
            peak = maxOf(peak, pct); sum += pct; n++; if (pct >= FULL) fullS += stepMs
            lo = if (pct < CALM) lo + 1 else 0
            if (lo >= 2) { on = false; hi = 0; return Event.END }
            return Event.NONE
        }
        fun avg() = if (n == 0) 0 else (sum / n).toInt()

        /** Free memory (MB) once a sample; a minute's history. Returns the fall in MB when it's an incident, else null. */
        private val mem = ArrayDeque<Pair<Long, Int>>()
        private var memToldAt = -10 * 60_000L
        fun memory(availMb: Int, now: Long): Int? {
            mem.addLast(now to availMb); while (mem.isNotEmpty() && now - mem.first().first > 60_000) mem.removeFirst()
            val most = mem.maxOf { it.second }; val fall = most - availMb
            if ((fall >= JUMP_MB || availMb < LOW_MB) && now - memToldAt > 120_000) { memToldAt = now; return fall }
            return null
        }
    }

    private val judge = Judge()
    private var last: Tasks.Cpu? = null
    @Volatile private var started = false
    private var during = HashMap<Int, Long>()   // pid → CPU ticks at the start of the incident
    private var front = ""
    private var told = 0; private var hour = 0L
    private var rssBefore = HashMap<Int, Long>(); private var rssAt = 0L

    fun start() {
        if (started) return
        started = true
        Thread({
            while (true) {
                runCatching { step() }.onFailure { tell("watch: ${it.javaClass.simpleName} ${it.message}") }
                Thread.sleep(EVERY_MS)
            }
        }, "load-watch").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private fun read(path: String): String? = runCatching { File(path).readText() }.getOrNull()

    private fun step() {
        val now = SystemClock.elapsedRealtime()
        val stat = read("/proc/stat") ?: Root.output("head -n 1 /proc/stat") ?: return
        val c = Tasks.cpu(stat) ?: return
        val p = last; last = c
        val meminfo = read("/proc/meminfo") ?: ""
        val avail = Regex("""MemAvailable:\s+(\d+)""").find(meminfo)?.groupValues?.get(1)?.toLong()?.div(1024)?.toInt()
        // Memory: who grew since about a minute ago.
        if (now - rssAt > 60_000) { rssBefore = rss(); rssAt = now }
        avail?.let { a -> judge.memory(a, now)?.let { fall -> memoryIncident(a, fall) } }
        if (p == null || c.total <= p.total) return
        val pct = (100 - 100 * (c.idle - p.idle) / (c.total - p.total)).toInt().coerceIn(0, 100)
        when (judge.cpu(pct, now)) {
            Judge.Event.START -> { during = ticks(); front = screen() }
            Judge.Event.END -> cpuIncident(now)
            Judge.Event.NONE -> {}
        }
    }

    private fun cpuIncident(now: Long) {
        val after = ticks(); val hz = 100.0; namesNow()
        val top = after.mapNotNull { (pid, t) -> during[pid]?.let { pid to t - it } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(6)
            .joinToString(", ") { (pid, t) -> "${name(pid)} %.1f s".format(java.util.Locale.US, t / hz) }
        val secs = (now - judge.startedAt) / 1000
        tell("CPU ${if (judge.fullS > 0) "FULL (100 % for ${judge.fullS / 1000} s)" else "high"}: ${secs} s, peak ${judge.peak} %, average ${judge.avg()} % · " +
            "used by: ${top.ifEmpty { "?" }} · on screen: ${front.ifEmpty { "?" }} · ${thermal()} · ${since()}")
    }

    private fun memoryIncident(avail: Int, fall: Int) {
        val now = rss(); namesNow()
        val grew = now.mapNotNull { (pid, kb) -> rssBefore[pid]?.let { pid to kb - it } ?: (pid to kb).takeIf { kb > 50_000 } }
            .filter { it.second > 20_000 }.sortedByDescending { it.second }.take(6).joinToString(", ") { (pid, kb) -> "${name(pid)} +${kb / 1024} MB" }
        val kills = Root.output("logcat -b events -d -t 300 | grep -E 'am_kill|am_low_memory|lowmemorykiller' | tail -5 | cut -c1-140; true")
            ?.lines()?.filter { it.isNotBlank() }?.joinToString(" | ")?.take(600).orEmpty()
        tell("memory ${if (avail < LOW_MB) "LOW" else "falling"}: $avail MB free, −$fall MB within a minute · grew: ${grew.ifEmpty { "?" }}" +
            (if (kills.isNotEmpty()) " · Android's kills: $kills" else "") + " · on screen: ${screen()} · ${since()}")
    }

    /** pid → CPU ticks of every process (user + system). */
    private fun ticks(): HashMap<Int, Long> {
        val out = HashMap<Int, Long>()
        File("/proc").list()?.forEach { d ->
            val pid = d.toIntOrNull() ?: return@forEach
            val s = read("/proc/$pid/stat") ?: return@forEach
            val f = s.substringAfterLast(") ", "").split(' ')
            if (f.size > 12) out[pid] = (f[11].toLongOrNull() ?: 0) + (f[12].toLongOrNull() ?: 0)
        }
        // Other apps' counters hidden from an app: as root (the task manager's way).
        if (out.size < 20) Root.output("cat /proc/[0-9]*/stat 2>/dev/null; true")?.lineSequence()?.forEach { l ->
            val pid = l.substringBefore(' ').toIntOrNull() ?: return@forEach
            val f = l.substringAfterLast(") ", "").split(' ')
            if (f.size > 12) out[pid] = (f[11].toLongOrNull() ?: 0) + (f[12].toLongOrNull() ?: 0)
        }
        return out
    }

    /** pid → own memory in kB (RssAnon). */
    private fun rss(): HashMap<Int, Long> {
        val out = HashMap<Int, Long>()
        File("/proc").list()?.forEach { d ->
            val pid = d.toIntOrNull() ?: return@forEach
            val s = read("/proc/$pid/status") ?: return@forEach
            Regex("""RssAnon:\s+(\d+)""").find(s)?.groupValues?.get(1)?.toLongOrNull()?.let { out[pid] = it }
        }
        return out
    }

    /** Other apps' names are hidden from an app: one `ps` as root per incident fills them in. */
    private var names = HashMap<Int, String>()
    private fun namesNow() {
        names = HashMap()
        Root.output("ps -A -o PID,NAME; true")?.lineSequence()?.forEach { l ->
            val p = l.trim().split(Regex("\\s+"), 2); val pid = p.getOrNull(0)?.toIntOrNull() ?: return@forEach
            p.getOrNull(1)?.let { names[pid] = it.substringAfterLast('/') }
        }
    }
    private fun name(pid: Int) = names[pid] ?: read("/proc/$pid/cmdline")?.substringBefore('\u0000')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: read("/proc/$pid/comm")?.trim() ?: "pid $pid"

    private fun screen() = Root.output("dumpsys activity activities | grep mResumedActivity; true")?.let { s ->
        Regex("""u0 ([\w.]+)/""").findAll(s).map { it.groupValues[1] }.distinct().joinToString(" + ")
    }.orEmpty()

    /** The hottest sensor and the CPU clock now against its top: a hot unit slows itself down. */
    private fun thermal(): String {
        val t = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }?.mapNotNull { read(it.path + "/temp")?.trim()?.toLongOrNull() }
            ?.map { if (it > 1000) it / 1000 else it }?.filter { it in 1..150 }?.maxOrNull()
        val cur = (0..7).mapNotNull { read("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq")?.trim()?.toLongOrNull() }.maxOrNull()
        val max = read("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq")?.trim()?.toLongOrNull()
        return "hottest ${t?.let { "$it °C" } ?: "?"} · CPU clock ${cur?.div(1000) ?: "?"} of ${max?.div(1000) ?: "?"} MHz"
    }

    private fun since() = "${SystemClock.elapsedRealtime() / 60_000} min after power-on"

    private fun tell(msg: String) {
        val h = System.currentTimeMillis() / 3_600_000
        if (h != hour) { hour = h; told = 0 }
        if (++told > MAX_PER_HOUR) return
        DebugLog.log("LOAD", msg)
    }
}
