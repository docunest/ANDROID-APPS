package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The Tests page (owner, 2026-12-26): every probe and experiment as a test the owner starts in the car. A test records for a few
 * minutes (log lines of its tags, root commands every few seconds, logcat lines). No write-up on the unit (owner: a summary
 * without context is useless): every run's data is saved on the unit (files/core/tests/) and sent to MapPal (tags TEST and
 * TESTDATA), so a cloud session can read it and build the fix. The list is assets/tests.json: chats add or change tests there
 * (see dock/home/TESTS.md), not one-off remote commands.
 */
object Tests {
    // ---------------- Pure ----------------

    class Def(
        val id: String, val name: String, val group: String, val minutes: Double, val every: Int, val ask: String,
        val tags: List<String>, val sinceBoot: Boolean, val once: List<String>, val sample: List<String>, val end: List<String>,
        val logcat: String, val action: String, val active: Boolean, val about: String,
    )

    object Catalog {
        private fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it).takeIf { s -> s.isNotBlank() } }
        fun parse(json: String): List<Def> {
            val a = runCatching { JSONObject(json).getJSONArray("tests") }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id"); if (!Regex("[a-z0-9-]{1,30}").matches(id)) return@mapNotNull null
                Def(id, o.optString("name", id), o.optString("group", "Other"), o.optDouble("minutes", 2.0).coerceIn(0.0, 30.0),
                    o.optInt("every", 10).coerceIn(2, 300), o.optString("ask"), list(o.optJSONArray("tags")), o.optBoolean("sinceBoot"),
                    list(o.optJSONArray("once")), list(o.optJSONArray("sample")), list(o.optJSONArray("end")), o.optString("logcat"),
                    o.optString("action"), o.optBoolean("active"), o.optString("about"))
            }.distinctBy { it.id }
        }
    }

    /** The data for one run as text, capped: each section at most [each], all at most [max] (MapPal keeps it, in 3800-character lines). */
    fun bundle(head: String, sections: List<Pair<String, String>>, each: Int = 9_000, max: Int = 24_000): String {
        val sb = StringBuilder(head).append('\n')
        for ((t, body) in sections) {
            if (body.isBlank()) continue
            val b = if (body.length > each) body.take(each / 3) + "\n…(${body.length - each} chars cut)…\n" + body.takeLast(each * 2 / 3) else body
            sb.append("\n=== ").append(t).append('\n').append(b.trimEnd()).append('\n')
        }
        return if (sb.length > max) sb.take(max).toString() + "\n…(cut at $max chars)" else sb.toString()
    }

    /** A line of one of [tags]: its own tag, or a line from Car home's screen side ("HOME" + "RADIO …"). */
    fun tagged(tag: String, msg: String, tags: List<String>) = tag in tags || (tag == "HOME" && tags.any { msg.startsWith("$it ") || msg.startsWith("[") && msg.substringAfter("] ").startsWith("$it ") })

    // ---------------- Runs ----------------

    class Run(val def: Def) {
        @Volatile var state = "idle" // running · done · error
        @Volatile var startedAt = 0L
        @Volatile var endsAt = 0L
        @Volatile var stop = false
        @Volatile var size = 0
        @Volatile var note = ""
        @Volatile var doneAt = 0L
        @Volatile var file = ""
    }

    private var defs: List<Def> = emptyList()
    private val runs = ConcurrentHashMap<String, Run>()
    @Volatile private var app: Context? = null
    private val stamp get() = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun dir(c: Context) = File(c.coreFiles, "tests").apply { mkdirs() }

    @Synchronized fun init(c: Context) {
        if (app != null) return
        app = c.applicationContext
        defs = runCatching { c.assets.open("tests.json").bufferedReader().use { it.readText() } }.map { Catalog.parse(it) }.getOrDefault(emptyList())
        // The last result of each test, kept across restarts.
        runCatching { JSONObject(File(dir(c), "results.json").readText()) }.getOrNull()?.let { o ->
            defs.forEach { d -> o.optJSONObject(d.id)?.let { r ->
                runs[d.id] = Run(d).apply { state = r.optString("state", "done"); doneAt = r.optLong("at"); startedAt = r.optLong("started"); note = r.optString("note"); file = r.optString("file"); size = r.optInt("size") }
            } }
        }
    }

    private fun save(c: Context) = runCatching {
        val o = JSONObject()
        runs.values.filter { it.state == "done" || it.state == "error" }.forEach { r ->
            o.put(r.def.id, JSONObject().put("state", r.state).put("at", r.doneAt).put("started", r.startedAt).put("note", r.note).put("file", r.file).put("size", r.size))
        }
        File(dir(c), "results.json").writeText(o.toString())
    }

    fun json(c: Context): JSONObject {
        init(c)
        val now = System.currentTimeMillis()
        val list = JSONArray()
        defs.forEach { d ->
            val r = runs[d.id]
            list.put(JSONObject().put("id", d.id).put("name", d.name).put("group", d.group).put("minutes", d.minutes).put("active", d.active).put("about", d.about)
                .put("state", r?.state ?: "idle").put("left", r?.takeIf { it.state == "running" }?.let { ((it.endsAt - now) / 1000).coerceAtLeast(0) } ?: 0)
                .put("at", r?.doneAt ?: 0).put("note", r?.note ?: "").put("file", r?.file ?: "").put("size", r?.size ?: 0))
        }
        return JSONObject().put("tests", list).put("switches", Switches.json())
    }

    /** Starts one test; "all" starts every test that only watches (not the ones that change something, like a reboot). */
    fun start(c: Context, id: String): Boolean {
        init(c)
        if (id == "all") { defs.filter { !it.active }.forEach { start(c, it.id) }; return true }
        val d = defs.firstOrNull { it.id == id } ?: return false
        if (runs[id]?.state == "running") return false
        val r = Run(d).apply { state = "running"; startedAt = System.currentTimeMillis(); endsAt = startedAt + (d.minutes * 60_000).toLong() }
        runs[id] = r
        DebugLog.log("TEST", "${d.id} started (${d.minutes} min)")
        Thread({ runCatching { record(c.applicationContext, r) }.onFailure { r.state = "error"; r.note = if (it is IllegalStateException) it.message.orEmpty() else "${it.javaClass.simpleName}: ${it.message}"; r.doneAt = System.currentTimeMillis(); save(c) } }, "test-$id").apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    fun stop(id: String) { (if (id == "all") runs.values.toList() else listOfNotNull(runs[id])).forEach { it.stop = true } }

    private fun out(cmd: String) = (Root.output("$cmd 2>&1; true") ?: "(root didn't answer)").trim().take(4_000)

    private fun record(c: Context, r: Run) {
        val d = r.def
        val sections = ArrayList<Pair<String, String>>()
        if (d.action.isNotBlank()) {
            val a = act(c, d.action); sections += "action ${d.action}" to a
            if (d.action == "reverse" && ReverseTest.say() == null) error(a)
        }
        d.once.forEach { sections += "at start: $it" to out(it) }
        val samples = StringBuilder()
        var next = 0L
        while (!r.stop && System.currentTimeMillis() < r.endsAt) {
            val now = System.currentTimeMillis()
            if (now >= next && d.sample.isNotEmpty()) {
                next = now + d.every * 1000L
                samples.append("[").append(stamp.format(Date(now))).append(" +").append((now - r.startedAt) / 1000).append(" s]\n")
                d.sample.forEach { samples.append("$ ").append(it).append('\n').append(out(it)).append('\n') }
            }
            if (d.action == "reverse") { r.note = ReverseTest.say().orEmpty(); if (ReverseTest.over) break }
            Thread.sleep(1_000)
        }
        val verdict = if (d.action == "reverse") ReverseTest.end().also { sections += "verdict" to it } else ""
        if (samples.isNotEmpty()) sections += "every ${d.every} s" to samples.toString()
        d.end.forEach { sections += "at end: $it" to out(it) }
        if (d.logcat.isNotBlank()) {
            val from = SimpleDateFormat("MM-dd HH:mm:ss.000", Locale.US).format(Date(if (d.sinceBoot) System.currentTimeMillis() - SystemClock.elapsedRealtime() else r.startedAt))
            sections += "logcat (${d.logcat})" to CoreTrace.sh("logcat -d -v time -T '$from' | grep -iE '${d.logcat.replace("'", "")}' | tail -250")
        }
        if (d.tags.isNotEmpty()) {
            val since = if (d.sinceBoot) System.currentTimeMillis() - SystemClock.elapsedRealtime() else r.startedAt
            val lines = DebugLog.lines(null, 5000).asReversed().filter { it.at >= since && tagged(it.tag, it.msg, d.tags) }
            sections += "Car home's log (${d.tags.joinToString()})" to lines.takeLast(300).joinToString("\n") { it.text() }
        }
        val head = "${d.name} (${d.id}) · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(r.startedAt))} · ${(System.currentTimeMillis() - r.startedAt) / 1000} s" +
            (if (r.stop) " (stopped early)" else "") + " · Car home ${com.docunest.dock.home.BuildConfig.VERSION_NAME} · up ${SystemClock.elapsedRealtime() / 60_000} min" +
            (if (d.ask.isNotBlank()) "\nQuestion for the reader: ${d.ask}" else "")
        val data = bundle(head, sections)
        val f = File(dir(c), "${System.currentTimeMillis()}-${d.id}.txt").apply { writeText(data) }
        r.file = f.name
        dir(c).listFiles { x -> x.name.endsWith(".txt") }?.sortedBy { it.name }?.dropLast(60)?.forEach { it.delete() }
        // To MapPal: the data in parts the log accepts (4000 characters a line).
        val parts = data.chunked(3_800)
        parts.forEachIndexed { i, p -> DebugLog.log("TESTDATA", "${d.id} ${f.name} ${i + 1}/${parts.size}\n$p") }
        r.size = data.length; r.note = verdict.ifEmpty { if (r.stop) "stopped early" else "" }
        r.state = "done"; r.doneAt = System.currentTimeMillis()
        DebugLog.log("TEST", "${d.id} done: ${data.length / 1000} KB in ${parts.size} TESTDATA lines · ${f.name}")
        save(c)
        DebugLog.uploadNow(c)
    }

    /** What a test that changes something does at its start. */
    private fun act(c: Context, action: String): String = when (action) {
        "relay" -> Relay.start(c, 60)
        "reverse" -> ReverseTest.start(c)
        "btkick" -> if (GocBt.present()) GocBt.kick() else BtKick.kick()
        "reboot" -> {
            val speed = (Locator.last?.speed ?: 0f) * 3.6f
            if (speed > 3) "not rebooted: the car is moving (${speed.toInt()} km/h)"
            else {
                c.getSharedPreferences("core_dock", Context.MODE_PRIVATE).edit().putLong("testBootAt", System.currentTimeMillis()).commit()
                DebugLog.log("TEST", "boot test: rebooting"); DebugLog.uploadNow(c)
                Root.run("trap '' HUP; (setsid sh -c 'sleep 2; svc power reboot || reboot' </dev/null >/dev/null 2>&1 &); sleep 0.3"); "rebooting"
            }
        }
        else -> "unknown action $action"
    }

    /** After the boot report: when a boot test asked for this reboot, write up the boot (test "boot"). */
    fun afterBoot(c: Context) {
        val sp = c.getSharedPreferences("core_dock", Context.MODE_PRIVATE)
        val at = sp.getLong("testBootAt", 0L)
        if (at == 0L || System.currentTimeMillis() - at > 30 * 60_000L) return
        sp.edit().remove("testBootAt").apply()
        start(c, "boot")
    }
}
