package com.docunest.dock.home.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Car home's task manager: how busy the unit is and with what, as root (an app sees only itself), and stopping an app.
 * Numbers are raw counters; Car home compares two readings. The parsing and the "may be stopped" rule are pure, tested.
 */
object Tasks {
    /** CPU time since the start of the unit, in ticks: all of it, and the idle part. */
    class Cpu(val total: Long, val idle: Long)
    class Proc(val pid: Int, val uid: Int, val name: String, val ticks: Long, val kb: Long)

    fun cpu(stat: String): Cpu? {
        val v = stat.lineSequence().firstOrNull { it.startsWith("cpu ") }?.trim()?.split(Regex("\\s+"))?.drop(1)?.mapNotNull { it.toLongOrNull() } ?: return null
        if (v.size < 5) return null
        return Cpu(v.take(8).sum(), v[3] + v[4]) // user nice system idle iowait irq softirq steal (guest is inside user)
    }

    /**
     * [stats] = /proc/<pid>/stat lines, [mem] = "/proc/<pid>/status:Field: n kB" lines, [ps] = "PID UID NAME" lines.
     * Memory is the process's own (RssAnon + swapped out): shared pages would be counted once per app.
     */
    fun procs(stats: String, mem: String, ps: String): List<Proc> {
        val ticks = HashMap<Int, Long>()
        for (l in stats.lineSequence()) {
            val pid = l.substringBefore(' ').toIntOrNull() ?: continue
            val f = l.substringAfterLast(") ", "").split(' ') // the name in brackets may hold spaces and brackets
            if (f.size > 12) ticks[pid] = (f[11].toLongOrNull() ?: 0) + (f[12].toLongOrNull() ?: 0)
        }
        val m = HashMap<Int, HashMap<String, Long>>()
        for (l in mem.lineSequence()) {
            val g = MEM.find(l) ?: continue
            m.getOrPut(g.groupValues[1].toInt()) { HashMap() }[g.groupValues[2]] = g.groupValues[3].toLong()
        }
        return ps.lineSequence().mapNotNull { l ->
            val p = l.trim().split(Regex("\\s+"), 3); val pid = p.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            val uid = p.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            val k = m[pid]
            Proc(pid, uid, p.getOrNull(2).orEmpty(), ticks[pid] ?: return@mapNotNull null, ((k?.get("RssAnon") ?: k?.get("VmRSS")) ?: 0) + (k?.get("VmSwap") ?: 0))
        }.toList()
    }
    private val MEM = Regex("/proc/(\\d+)/status:(RssAnon|VmRSS|VmSwap):\\s*(\\d+)")

    /**
     * Never: the system's own apps (they'd take the unit down), what Android keeps running always ([persistent]), its bars
     * (System UI has an ordinary user id), the car maker's (com.wits: buttons, camera), and the two apps that do the stopping.
     */
    fun mayStop(pkg: String, uid: Int, persistent: Boolean): Boolean = !persistent && !pkg.startsWith("com.wits.") && pkg != "com.android.systemui" &&
        Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+").matches(pkg) && uid % 100_000 in 10_000..19_999 && pkg !in setOf("com.docunest.dock", CoreLink.HOME_PACKAGE)

    fun cpuJson(): String = Root.output("head -n 1 /proc/stat")?.let { cpu(it) }?.let { JSONObject().put("total", it.total).put("idle", it.idle).toString() } ?: "null"

    fun json(context: Context): String {
        val out = Root.output("head -n 1 /proc/stat; echo ==; cat /proc/[0-9]*/stat 2>/dev/null; echo ==; grep -E '^(RssAnon|VmRSS|VmSwap):' /proc/[0-9]*/status 2>/dev/null; echo ==; ps -A -o PID,UID,NAME")
            ?: return JSONObject().put("error", "No root right now").toString()
        val p = out.split(Regex("(?m)^==\\s*$")); val c = p.getOrNull(0)?.let { cpu(it) }
        if (p.size < 4 || c == null) return JSONObject().put("error", "Can't read the unit's processes").toString()
        val rows = JSONArray(); val pm = context.packageManager; val stop = HashMap<String, Int>(); val names = HashMap<String, String>()
        for (x in procs(p[1], p[2], p[3])) {
            // A process may carry a name of its own (com.google.process.gapps): then its user tells which app it is.
            val pkg = x.name.substringBefore(':').let { n -> names.getOrPut(n + x.uid) { if (x.uid % 100_000 !in 10_000..19_999 || runCatching { pm.getApplicationInfo(n, 0) }.isSuccess) n else pm.getPackagesForUid(x.uid)?.minByOrNull { it.length } ?: n } }
            val may = stop.getOrPut(pkg) { if (!mayStop(context, pkg)) 0 else if (Freezer.mayFreeze(context, pkg)) 3 else 1 } // 1 = may be stopped, 3 = and frozen
            rows.put(JSONArray().put(x.pid).put(x.uid).put(pkg).put(x.ticks).put(x.kb).put(if (may > 0) 1 else 0).put(if (may == 3) 1 else 0))
        }
        return JSONObject().put("total", c.total).put("idle", c.idle).put("procs", rows).toString()
    }

    fun mayStop(context: Context, pkg: String): Boolean = runCatching {
        val i = context.packageManager.getApplicationInfo(pkg, 0)
        mayStop(pkg, i.uid, i.flags and android.content.pm.ApplicationInfo.FLAG_PERSISTENT != 0)
    }.getOrDefault(false)

    fun stop(context: Context, pkg: String): Boolean {
        val ok = mayStop(context, pkg) && Root.run("am force-stop $pkg")
        DebugLog.log("HOME", "task manager: stop $pkg → ${if (ok) "stopped" else "not stopped"}")
        return ok
    }

    /** Android's own "nobody needs these right now": only cached background processes. */
    fun free(): Boolean = Root.run("am kill-all").also { DebugLog.log("HOME", "task manager: free memory → $it") }
}
