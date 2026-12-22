package com.docunest.dock.home

import android.app.ActivityManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** How busy the unit is, from two readings of its counters. Pure, tested. */
object LoadRule {
    class Cpu(val total: Long, val idle: Long)
    /** One app (all its processes together). [stop]: Dock says it may be stopped. */
    class App(val pkg: String, val ticks: Map<Int, Long>, val mb: Double, val stop: Boolean, val ice: Boolean = false)
    const val WEB = "web"; const val SYSTEM = "system"

    fun percent(a: Cpu?, b: Cpu?): Int? {
        if (a == null || b == null || b.total <= a.total) return null
        return (100 - 100.0 * (b.idle - a.idle) / (b.total - a.total)).toInt().coerceIn(0, 100)
    }
    fun cpu(line: String): Cpu? {
        val v = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        return if (!line.startsWith("cpu ") || v.size < 5) null else Cpu(v.take(8).sum(), v[3] + v[4])
    }

    /** Dock's [pid, uid, name, ticks, kB, may be stopped] rows, per app; the system's many small ones in one. */
    fun apps(rows: JSONArray): List<App> {
        val ticks = LinkedHashMap<String, HashMap<Int, Long>>(); val kb = HashMap<String, Long>(); val stop = HashMap<String, Boolean>(); val ice = HashMap<String, Boolean>()
        for (i in 0 until rows.length()) {
            val r = rows.getJSONArray(i); val uid = r.getInt(1) % 100_000; val name = r.getString(2)
            // Web pages run in processes of their own (90000+), without saying whose they are.
            val k = if (uid >= 90_000) WEB else if (uid < 10_000) SYSTEM else name.substringBefore(':')
            ticks.getOrPut(k) { HashMap() }[r.getInt(0)] = r.getLong(3); kb[k] = (kb[k] ?: 0) + r.getLong(4)
            stop[k] = k != WEB && k != SYSTEM && r.getInt(5) == 1; ice[k] = stop[k] == true && r.optInt(6) == 1
        }
        return ticks.map { (k, t) -> App(k, t, (kb[k] ?: 0) / 1024.0, stop[k] == true, ice[k] == true) }
    }
    /** An app's share of the whole CPU since the reading before; processes that weren't there then count from their start. */
    fun share(was: App?, now: App, all: Long): Double {
        if (was == null || all <= 0) return 0.0
        return (100.0 * now.ticks.entries.sumOf { (pid, t) -> maxOf(0L, t - (was.ticks[pid] ?: 0L)) } / all).coerceIn(0.0, 100.0)
    }
    /** Only what lasts is worth a colour: opening any app fills the CPU for a moment. */
    fun hot(last: List<Int>) = last.size >= 4 && last.takeLast(4).all { it >= 85 }
}

/** The indicator beside the clock and the task manager behind it. Whole-unit CPU and other apps come through Dock (root). */
class Load(private val context: Context) {
    private var prev: LoadRule.Cpu? = null
    private val recent = ArrayDeque<Int>()
    @Volatile var state: JSONObject = JSONObject(); private set
    @Volatile private var busy = false
    private var direct = true

    /** Every few seconds while Car home is on screen. */
    fun tick() {
        if (busy) return; busy = true
        Thread {
            try {
                val c = readCpu(); LoadRule.percent(prev, c)?.let { recent.addLast(it); while (recent.size > 6) recent.removeFirst() }
                prev = c
                val m = memory()
                state = JSONObject().put("cpu", recent.lastOrNull() ?: JSONObject.NULL).put("cpuHot", LoadRule.hot(recent.toList()))
                    .put("ram", m.usedPct).put("ramHot", m.low).put("freeMb", m.freeMb).put("totalMb", m.totalMb)
            } catch (e: Exception) { HomeLog.add("LOAD", "${e.javaClass.simpleName} ${e.message}") }
            busy = false
        }.start()
    }
    private class Mem(val usedPct: Int, val freeMb: Long, val totalMb: Long, val low: Boolean)
    private fun memory(): Mem {
        val i = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        return Mem((100 - 100 * i.availMem / i.totalMem).toInt(), i.availMem shr 20, i.totalMem shr 20, i.lowMemory || i.availMem < i.totalMem / 10)
    }
    private fun readCpu(): LoadRule.Cpu? {
        // The car's Android lets apps read it; stricter ones don't, then Dock does.
        if (direct) runCatching { File("/proc/stat").bufferedReader().use { it.readLine() } }.getOrNull()?.let { l -> return LoadRule.cpu(l) }
        direct = false
        val o = DockLink.call(context, "cpu")?.getString("json")?.takeIf { it != "null" }?.let { JSONObject(it) } ?: return null
        return LoadRule.Cpu(o.getLong("total"), o.getLong("idle"))
    }

    // ---- Task manager ----
    private var lastApps: Map<String, LoadRule.App> = emptyMap()
    private var lastCpu: LoadRule.Cpu? = null
    private var lastAt = 0L

    /** Blocking. The first reading has no CPU shares yet: the page asks again soon. */
    @Synchronized fun tasks(): String {
        val o = DockLink.call(context, "tasks")?.getString("json")?.let { JSONObject(it) } ?: return JSONObject().put("error", "Dock isn't answering, or needs its update").toString()
        if (o.has("error")) return o.toString()
        val now = System.currentTimeMillis(); val cpu = LoadRule.Cpu(o.getLong("total"), o.getLong("idle")); val apps = LoadRule.apps(o.getJSONArray("procs"))
        val fresh = now - lastAt < 30_000; val all = if (fresh) cpu.total - (lastCpu?.total ?: cpu.total) else 0
        val rows = JSONArray(); val pm = context.packageManager
        for (a in apps) {
            val name = when (a.pkg) {
                LoadRule.WEB -> "Web pages inside apps"; LoadRule.SYSTEM -> "Android system"
                else -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(a.pkg, 0)).toString() }.getOrNull() ?: a.pkg
            }
            rows.put(JSONObject().put("pkg", a.pkg).put("name", name).put("mb", Math.round(a.mb)).put("cpu", if (all > 0) Math.round(LoadRule.share(lastApps[a.pkg], a, all) * 10) / 10.0 else JSONObject.NULL).put("stop", a.stop).put("ice", a.ice))
        }
        val m = memory()
        // Frozen ones, to unfreeze: they don't run, so they aren't among the rows.
        val cold = JSONArray(); Frozen.read(context).forEach { p -> cold.put(JSONObject().put("pkg", p).put("name", runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p))) }
        val out = JSONObject().put("apps", rows).put("frozen", cold).put("cpu", (if (fresh) LoadRule.percent(lastCpu, cpu) else null) ?: JSONObject.NULL).put("ram", m.usedPct).put("freeMb", m.freeMb).put("totalMb", m.totalMb)
        lastApps = apps.associateBy { it.pkg }; lastCpu = cpu; lastAt = now
        return out.toString()
    }
}
