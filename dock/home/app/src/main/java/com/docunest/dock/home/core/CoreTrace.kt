package com.docunest.dock.home.core

import android.os.SystemClock
import com.docunest.dock.home.BootTrace

/**
 * The background part's side of [BootTrace]: root commands that take over 200 ms in the first 5 minutes after power-on
 * (tag WAIT), and once per power-on Android's own boot milestones (tag BOOT), all in seconds since power-on.
 */
object CoreTrace {
    @Volatile private var told = 0
    private const val EARLY = "/data/local/tmp/carhome-dmesg-early"
    private const val TOP = "/data/local/tmp/carhome-top"
    @Volatile private var topFrom = 0.0

    inline fun <T> wait(what: String, block: () -> T): T {
        val t = SystemClock.uptimeMillis()
        try { return block() } finally { slow(what, SystemClock.uptimeMillis() - t) }
    }
    fun slow(what: String, ms: Long) {
        if (ms <= BootTrace.SLOW_MS || !Switches.on("boot.waits") || SystemClock.elapsedRealtime() > BootTrace.WINDOW_MS || told >= 120) return
        told++
        DebugLog.log("WAIT", "${what.take(160)} took $ms ms (ended at ${BootTrace.at()})")
    }

    /**
     * At the background part's start: when it began. At 50 s after power-on, the full boot report (owner, 2026-12-26: "logging
     * for Android's 20 s"): Android's milestones, the slowest init commands and system services, every app started during the
     * boot, the services init started and the unit's scripts. Summary lines into the log (tag BOOT); everything raw in
     * files/boot/ (the last 5 power-ons).
     */
    fun started(context: android.content.Context) {
        if (SystemClock.elapsedRealtime() > BootTrace.WINDOW_MS) return
        DebugLog.log("BOOT", "Car home's background part started at ${BootTrace.at()}")
        val app = context.applicationContext
        // The kernel keeps only 128 KB of its log (CONFIG_LOG_BUF_SHIFT=17): copy it right now, before the boot's lines are gone.
        // Who uses the CPU every 3 s for the first 2 min: Android's own `top` as root (an app sees only itself).
        if (Switches.on("boot.report") || Switches.on("boot.timeline")) Thread { bg("dmesg", EARLY); topFrom = SystemClock.elapsedRealtime() / 1000.0; bg("top -b -d 3 -n 16 -m 6 -s 2 -o PID,%CPU,NAME", TOP) }.start()
        ready("Car home's background part")
        if (Switches.on("boot.timeline")) Thread({ runCatching { timeline() } }, "boot-timeline").apply { priority = Thread.MIN_PRIORITY }.start()
        if (Switches.on("boot.report")) Thread { runCatching { report(app) }.onFailure { DebugLog.log("BOOT", "report failed: ${it.javaClass.simpleName} ${it.message}") } }.start()
    }

    /**
     * A report command run apart from the shared root channel: started in the background at the lowest priority, writing to a
     * file; only the cheap "is it done, give me the file" calls go through the channel, so nothing else waits behind it.
     */
    private var n = 0

    /** Starts [cmd] detached from the root session (HUP ignored, own session): a plain `&` job died with the session (2026-12-26). */
    fun bg(cmd: String, file: String) {
        val q = "'" + "$cmd > $file 2>&1; touch $file.done".replace("'", "'\\''") + "'"
        Root.run("rm -f $file $file.done", "trap '' HUP; (setsid sh -c $q </dev/null >/dev/null 2>&1 &); sleep 0.3")
    }
    /** [cmd] run detached at the lowest priority; its output (waits up to 90 s). Worker thread. */
    fun sh(cmd: String): String {
        val f = "/data/local/tmp/carhome-boot-${++n}"
        val quoted = "'" + cmd.replace("'", "'\\''") + "'"
        bg("nice -n 19 sh -c $quoted", f)
        val until = SystemClock.elapsedRealtime() + 90_000
        while (SystemClock.elapsedRealtime() < until) {
            Thread.sleep(1_000)
            if (Root.output("[ -e $f.done ] && echo y || echo n")?.trim() == "y") break
        }
        return Root.output("cat $f 2>/dev/null; rm -f $f $f.done; true").orEmpty()
    }

    private fun report(app: android.content.Context) {
        // 3 min after power-on, at the lowest priority: at 50 s its log read took 14.8 s and every root command waited behind it
        // (2026-12-26: Waze's window check 6 s, the unit's own service 13 s). The boot's lines are still in the 4 MB buffer then.
        // 15 s after Car home has loaded (Waze's map is shown), at the latest 90 s after power-on (owner, 2026-12-26: faster
        // feedback). A toast says it's running. Its reads are in the background at the lowest priority.
        while (SystemClock.elapsedRealtime() < 90_000 && ready["Waze's map"] == null) Thread.sleep(500)
        Thread.sleep(15_000)
        toast(app, "Car home: collecting boot logs…")
        val events = sh("logcat -b events -v monotonic -d | grep -E 'boot_progress|sf_stop_bootanim|wm_boot_animation_done|am_proc_start' | head -400")
        val init = Root.output("getprop ro.boottime.init")?.trim()?.toLongOrNull()
        val props = sh("getprop | grep 'ro.boottime[.]'")
        val early = Root.output("cat $EARLY; rm -f $EARLY $EARLY.done; true").orEmpty()
        val top = Root.output("cat $TOP; rm -f $TOP $TOP.done; true").orEmpty()
        BootTrace.topFrames(top, topFrom).forEach { DebugLog.log("BOOT", it) }
        val dmesg = early.lineSequence().filter { Regex("took [0-9]+ms|init second stage|init first stage|Run /init|Freeing unused kernel").containsMatchIn(it) }.joinToString("\n")
            .ifEmpty { "" } + "\n" + sh("dmesg 2>/dev/null | grep -E 'took [0-9]+ms|init second stage|init first stage|Run /init|Freeing unused kernel' | head -300")
        val sys = sh("logcat -b main,system -v monotonic -d | grep -E 'SystemServerTiming|Zygote *: (Preloading|end preload)|BootAnimation|PackageManager: (Finished scanning|Time to scan)|System now ready|Boot completed' | head -400")
        val scripts = sh("ps -A -o PID,TIME,ARGS | grep -E '[.]sh|wits|ksw|txz' | grep -v grep | head -40; getprop | grep -E 'init[.]svc[.].*(wits|ksw|txz|factory|ota)' | head -40")
        runCatching {
            val dir = java.io.File(app.filesDir, "boot").apply { mkdirs() }
            dir.listFiles()?.sortedBy { it.name }?.dropLast(4)?.forEach { it.delete() }
            java.io.File(dir, "${System.currentTimeMillis()}.txt").writeText(listOf("== events", events, "== boottime props", props, "== dmesg", dmesg, "== system", sys, "== scripts", scripts).joinToString("\n"))
        }
        DebugLog.log("BOOT", "Android: " + BootTrace.android(events, init))
        val done = BootTrace.animationDone(events) ?: 40.0
        BootTrace.slowInit(dmesg).takeIf { it.isNotEmpty() }?.let { DebugLog.log("BOOT", "slowest start commands of the unit (init): " + it.joinToString(", ")) }
        BootTrace.slowServices(sys).takeIf { it.isNotEmpty() }?.let { DebugLog.log("BOOT", "slowest system services: " + it.joinToString(", ")) }
        BootTrace.appsStarted(events, done).let { a -> DebugLog.log("BOOT", "${a.size} apps started before the boot animation ended (${BootTrace.at((done * 1000).toLong())}): " + a.joinToString(", ").take(3500)) }
        BootTrace.services(props).let { s -> DebugLog.log("BOOT", "${s.size} services started by init, the last at ${s.lastOrNull()?.let { BootTrace.at(it.second) } ?: "?"}: " + s.joinToString(", ") { "${it.first} ${BootTrace.at(it.second)}" }.take(3500)) }
        if (scripts.isNotBlank()) DebugLog.log("BOOT", "the unit's own scripts and services: " + scripts.lines().filter { it.isNotBlank() }.joinToString(" ⏎ ") { it.trim() }.take(2000))
        // Kernel level (owner, 2026-12-26: "debug level logging on kernel level"): the whole kernel log with its silences; Android's
        // bootchart for the next 3 power-ons; a bigger log buffer so the boot isn't overwritten; what the kernel can do about sleep.
        val kernel = early.ifBlank { sh("dmesg 2>/dev/null") }
        val chart = sh("cat /data/bootchart/proc_ps.log 2>/dev/null")
        val power = sh("echo state: \$(cat /sys/power/state); echo mem_sleep: \$(cat /sys/power/mem_sleep 2>/dev/null); echo rtc: \$(cat /sys/class/rtc/rtc0/since_epoch 2>/dev/null) \$(cat /sys/class/rtc/rtc0/name 2>/dev/null); zcat /proc/config.gz 2>/dev/null | grep -E '^CONFIG_(HIBERNATION|SUSPEND|PM_AUTOSLEEP|PM_WAKELOCKS|RTC_HCTOSYS|LOG_BUF_SHIFT|PRINTK_TIME|INITCALL)='; uname -r; echo first kernel line: \$(dmesg 2>/dev/null | head -1 | cut -c1-80)")
        runCatching {
            val dir = java.io.File(app.filesDir, "boot")
            java.io.File(dir, "${System.currentTimeMillis()}-kernel.txt").writeText(kernel + "\n== bootchart proc_ps\n" + chart.takeLast(400_000) + "\n== power\n" + power)
            dir.listFiles { f -> f.name.endsWith("-kernel.txt") }?.sortedBy { it.name }?.dropLast(3)?.forEach { it.delete() }
        }
        val readers = sh("for d in /proc/[0-9]*; do r=\$(grep read_bytes \$d/io 2>/dev/null); [ -n \"\$r\" ] && echo \$(( \${r#*: } / 1048576 )) \$(cat \$d/comm 2>/dev/null); done | sort -rn | head -12")
        if (readers.isNotBlank()) DebugLog.log("BOOT", "read the most from the disk since power-on (MB): " + readers.lines().filter { it.isNotBlank() }.joinToString(", ") { it.trim() }.take(1500))
        val k = BootTrace.plain(kernel)
        DebugLog.log("BOOT", "kernel facts: " + listOfNotNull(
            Regex("""Coldboot took ([\d.]+) seconds""").find(k)?.let { "device setup (coldboot) ${it.groupValues[1]} s" },
            Regex("""\[\s*(\d+\.\d+)\] init: init first stage""").find(k)?.let { "init started ${it.groupValues[1]} s" },
            "security warnings ${Regex("avc: denied").findAll(k).count()} (+${Regex("""audit_lost=(\d+)""").findAll(k).lastOrNull()?.groupValues?.get(1) ?: 0} dropped)",
            "Wi-Fi driver errors ${Regex("""wlan: \[E """).findAll(k).count()}" + (Regex("""\[\s*(\d+\.\d+)\][^\n]*wlan[^\n]*fatal""").find(k)?.let { ", fatal event at ${it.groupValues[1]} s" } ?: ""),
            "kernel log reaches ${Regex("""\[\s*(\d+\.\d+)\]""").findAll(k).lastOrNull()?.groupValues?.get(1) ?: "?"} s",
        ).joinToString(" · "))
        // The whole Android log of this boot, for a closer look later (kept 3 boots, files/boot/).
        sh("logcat -b all -v monotonic -d | (gzip -c 2>/dev/null || cat) > ${app.filesDir}/boot/${System.currentTimeMillis()}-logcat.gz; ls -t ${app.filesDir}/boot/*-logcat.gz | tail -n +4 | xargs rm -f")
        DebugLog.log("BOOT", "kernel: " + power.lines().filter { it.isNotBlank() }.joinToString(" · ").take(800))
        BootTrace.gaps(kernel).takeIf { it.isNotEmpty() }?.let { DebugLog.log("BOOT", "kernel's longest waits: " + it.joinToString(" | ").take(3500)) }
        BootTrace.cpuHogs(chart).takeIf { it.isNotEmpty() }?.let { DebugLog.log("BOOT", "bootchart, most CPU during the boot: " + it.joinToString(", ").take(3500)) }
        // Android's bootchart: only while its switch on the Tests page is on (it was on for 3 power-ons on 2026-12-26).
        if (!Switches.on("boot.chart")) Root.run("rm -f /data/bootchart/enabled")
        toast(app, "Car home: boot logs done")
        runCatching { Tests.afterBoot(app) }
    }

    private fun toast(app: android.content.Context, text: String) = android.os.Handler(android.os.Looper.getMainLooper()).post {
        runCatching { android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_SHORT).show() }
    }

    /** One of Car home's own start steps: logged when it took over 50 ms during the start. */
    inline fun step(name: String, block: () -> Unit) {
        val t = SystemClock.uptimeMillis(); block(); val ms = SystemClock.uptimeMillis() - t
        if (ms > 50 && SystemClock.elapsedRealtime() < BootTrace.WINDOW_MS) DebugLog.log("BOOT", "Car home's start: $name took $ms ms")
    }

    // ---- Ready times and the boot timeline (owner, 2026-12-26: "add more logs to boot!!!") ----
    private val ready = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** The first time since power-on that [what] happened (Wi-Fi, internet, GPS fix, phone on Bluetooth, Waze's map…). */
    fun isReady(what: String) = ready.containsKey(what)

    fun ready(what: String) {
        val t = SystemClock.elapsedRealtime()
        if (t < BootTrace.WINDOW_MS) ready.putIfAbsent(what, t)
    }

    /** Hooks on the log: the moments that matter, as they're logged anyway. */
    fun onLog(tag: String, msg: String) {
        if (SystemClock.elapsedRealtime() > BootTrace.WINDOW_MS) return
        when {
            tag == "WIFI" && msg.startsWith("connection:") && msg.contains("→ connected") -> ready("Wi-Fi connected")
            tag == "WIFI" && msg.startsWith("internet:") && msg.contains("→ works") -> ready("internet works")
            tag == "AUTO" && msg.startsWith("judge:") && msg.contains("→ OK") -> ready("GPS fix")
            tag == "BT" && msg.startsWith("phone:") && !msg.substringAfter("→").contains("none") && !msg.substringAfter("→").contains("module") -> ready("phone on Bluetooth")
            tag == "HOME" && msg.contains("map shown at") -> ready("Waze's map")
            tag == "HOME" && msg.contains("page drawn") -> ready("Car home's page")
            tag == "TRIP" && msg.startsWith("Waze destination:") -> ready("Waze's destination")
            tag == "BOOT" && msg.startsWith("screen host started early") -> ready("screen host")
        }
    }

    /**
     * Every 3 s from the background part's start to 2 min after power-on: CPU (and how much of it was waiting for the disk),
     * the disk's reading and writing, free memory and the 3 processes that used the most CPU in those 3 s. One line each.
     */
    private fun timeline() {
        var prevCpu: LongArray? = null; var prevDisk: LongArray? = null; var prevTicks = HashMap<Int, Long>()
        while (SystemClock.elapsedRealtime() < 120_000) {
            val stat = runCatching { java.io.File("/proc/stat").readText() }.getOrNull()
            val cpu = stat?.lineSequence()?.firstOrNull { it.startsWith("cpu ") }?.trim()?.split(Regex("\\s+"))?.drop(1)?.mapNotNull { it.toLongOrNull() }?.toLongArray()
            val disk = runCatching { java.io.File("/proc/diskstats").readLines() }.getOrNull()?.firstOrNull { it.contains(" mmcblk0 ") }
                ?.trim()?.split(Regex("\\s+"))?.let { f -> longArrayOf(f[5].toLong(), f[9].toLong()) } // sectors read, written
            val free = runCatching { Regex("""MemAvailable:\s+(\d+)""").find(java.io.File("/proc/meminfo").readText())?.groupValues?.get(1)?.toLong()?.div(1024) }.getOrNull()
            val ticks = HashMap<Int, Long>(); val names = HashMap<Int, String>()
            java.io.File("/proc").list()?.forEach { d ->
                val pid = d.toIntOrNull() ?: return@forEach
                val s = runCatching { java.io.File("/proc/$pid/stat").readText() }.getOrNull() ?: return@forEach
                val f = s.substringAfterLast(") ", "").split(' ')
                if (f.size > 12) { ticks[pid] = (f[11].toLongOrNull() ?: 0) + (f[12].toLongOrNull() ?: 0); names[pid] = s.substringAfter('(').substringBeforeLast(')') }
            }
            val pc = prevCpu; val pd = prevDisk
            if (pc != null && cpu != null && cpu.size >= 5) {
                val total = (0 until minOf(8, cpu.size)).sumOf { cpu[it] - pc[it] }.coerceAtLeast(1)
                val idle = cpu[3] - pc[3]; val io = cpu[4] - pc[4]
                val top = ticks.mapNotNull { (p, t) -> prevTicks[p]?.let { p to t - it } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(3)
                    .joinToString(", ") { (p, t) -> "${names[p] ?: p} %.1f s".format(java.util.Locale.US, t / 100.0) }
                val dr = if (pd != null && disk != null) "disk read %.1f MB/s, write %.1f MB/s".format(java.util.Locale.US, (disk[0] - pd[0]) * 512 / 3e6, (disk[1] - pd[1]) * 512 / 3e6) else "disk ?"
                DebugLog.log("BOOT", "at ${BootTrace.at()}: CPU ${100 - 100 * (idle + io) / total} % (waiting for the disk ${100 * io / total} %) · $dr · ${free ?: "?"} MB free · Car home: ${top.ifEmpty { "–" }}")
            }
            prevCpu = cpu; prevDisk = disk; prevTicks = ticks
            Thread.sleep(3_000)
        }
        val r = ready.entries.sortedBy { it.value }.joinToString(" · ") { "${it.key} ${BootTrace.at(it.value)}" }
        DebugLog.log("BOOT", "ready after power-on: ${r.ifEmpty { "nothing yet" }}")
    }
}
