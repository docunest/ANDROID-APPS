package com.docunest.dock.home

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONArray
import org.json.JSONObject

/**
 * The "Car modes" test page (owner, 2026-12-23): tries the unit's sources, buttons and sound settings, and shows what the car
 * reports. Dock keeps the list of what may be sent (its CarApi). Every test and every change is logged (tag CAR), so a drive
 * can be read back afterwards.
 */
object CarTest {
    // ---------------- Pure ----------------

    /** The words in a `service call` reply: "Result: Parcel(00000000 00000001 '...')", or lines with an address each. */
    private fun words(reply: String): List<Long> = Regex("""(?m)(?:^\s*0x[0-9a-f]{8}:|Parcel\()((?:\s*[0-9a-f]{8}\b)+)""").findAll(reply)
        .flatMap { m -> Regex("[0-9a-f]{8}").findAll(m.groupValues[1]).map { it.value.toLong(16) } }.toList()

    /** A number or yes/no reply; null when the unit has no such value. */
    fun int(reply: String): Int? = words(reply).takeIf { it.size >= 2 && it[0] == 0L }?.get(1)?.toInt()

    fun string(reply: String): String? {
        val w = words(reply); if (w.size < 2 || w[0] != 0L) return null
        val sb = StringBuilder()
        for (x in w.drop(2)) { sb.append((x and 0xFFFF).toInt().toChar()); sb.append((x shr 16).toInt().toChar()) }
        return if (w[1] > sb.length) null else sb.substring(0, w[1].toInt())
    }

    /** Dock's carRead: every value by name ("speed", "ac.mode", "set.EQ_mode"…). */
    fun values(out: String): Map<String, String> {
        val r = LinkedHashMap<String, String>()
        val (head, json) = out.split(Regex("(?m)^mcuJson$"), 2).let { it[0] to it.getOrElse(1) { "" } }
        for (l in head.lineSequence()) {
            val p = l.split(' ', limit = 3); if (p.size < 3) continue
            val v = int(p[2]) ?: continue
            when (p[0]) { "i" -> r[p[1]] = "$v"; "b" -> r[p[1]] = if (v == 1) "yes" else "no"; "s" -> r["set.${p[1]}"] = "$v" }
        }
        val o = runCatching { JSONObject(string(json) ?: "{}") }.getOrDefault(JSONObject())
        for ((part, name) in listOf("carData" to "", "acData" to "ac.", "eqData" to "bmwEq.", "bluetoothStatus" to "bmwBt.", "mediaData" to "bmwMedia.")) {
            val x = o.optJSONObject(part) ?: continue
            for (k in x.keys()) if (k != "times" && x.optJSONObject(k) == null) r[name + k] = x.get(k).toString()
        }
        return r
    }

    /** Change all the time while driving: shown, not listed as events. */
    private val BUSY = setOf("speed", "engineTurnS", "averSpeed", "oilWear", "oilSum", "mileage", "airTemperature")

    fun changes(old: Map<String, String>, new: Map<String, String>): List<String> =
        if (old.isEmpty()) emptyList() else new.filter { (k, v) -> k !in BUSY && old[k] != v }.map { (k, v) -> "$k: ${old[k] ?: "–"} → $v" }

    /** Sources and buttons that put the BMW's picture on the screen: nothing of ours can be tapped there. */
    fun hidesUs(cmd: Int, arg: String): Boolean = cmd in setOf(601, 605, 606, 609, 610, 113) || cmd == 604 && arg in setOf("0", "5", "6", "8", "9", "11", "12")

    fun send(cmd: Int, arg: String = ""): String =
        "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":$cmd" + (if (arg.isEmpty()) "" else ",\"jsonArg\":\"$arg\"") + "}'"

    // ---------------- On the unit ----------------
    private val io by lazy { Handler(HandlerThread("car-test").apply { start() }.looper) }
    private var last = emptyMap<String, String>()
    private val events = ArrayDeque<String>()
    @Volatile private var did = ""
    @Volatile private var backAt = 0L
    private const val BACK_MS = 15_000L

    private fun note(s: String) {
        synchronized(events) { events.addFirst(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + s); while (events.size > 40) events.removeLast() }
        HomeLog.add("CAR", s)
    }

    private var back: Runnable? = null

    /** One test. [stay] = no return after 15 s; what hides our screen always comes back. */
    fun press(c: Context, cmd: Int, arg: String, label: String, stay: Boolean) = io.post {
        back?.let { io.removeCallbacks(it) }; back = null; backAt = 0
        val ok = DockLink.root(c, send(cmd, arg)) != null
        did = label
        note("$label: " + if (ok) "sent" else "refused")
        val mode = cmd == 604 && arg != "1" || cmd in setOf(110, 601, 605, 606, 607, 609, 610, 113)
        if (!ok || !mode || stay && !hidesUs(cmd, arg)) return@post
        val b = Runnable { back = null; backAt = 0; home(c) }
        back = b; backAt = System.currentTimeMillis() + BACK_MS
        io.postDelayed(b, BACK_MS)
    }.let { }

    /** Screen on, our picture, Android's sound. */
    fun home(c: Context) = io.post {
        back?.let { io.removeCallbacks(it) }; back = null; backAt = 0
        DockLink.root(c, send(112)); DockLink.root(c, send(602)); DockLink.root(c, MUSIC_COMMAND)
        note("back to Android")
    }.let { }

    fun set(c: Context, key: String, value: Int) = io.post {
        val p = c.getSharedPreferences("carTest", Context.MODE_PRIVATE)
        val was = last["set.$key"]?.toIntOrNull()
        // The value before the first test, for "Put back".
        if (was != null && !p.contains(key)) p.edit().putInt(key, was).apply()
        val ok = DockLink.root(c, "service call wits_pms 12 s16 $key i32 $value") != null
        did = "$key = $value"
        note("$key: ${was ?: "?"} → $value" + if (ok) "" else " refused")
    }.let { }

    fun putBack(c: Context) = io.post {
        val p = c.getSharedPreferences("carTest", Context.MODE_PRIVATE)
        var all = true
        p.all.forEach { (k, v) -> if (DockLink.root(c, "service call wits_pms 12 s16 $k i32 $v") == null) all = false }
        if (all) p.edit().clear().apply()
        note(if (all) "settings put back" else "not all settings put back, try again")
    }.let { }

    /** The owner's own verdict on the last test: the part no log can know. */
    fun verdict(ok: Boolean) { if (did.isNotEmpty()) note("$did → " + if (ok) "WORKED" else "NOTHING"); did = "" }

    /** Reads everything once; for the open page. */
    fun read(c: Context, then: (String) -> Unit) = io.post {
        val now = values(DockLink.call(c, "carRead")?.getString("out").orEmpty())
        if (now.isNotEmpty()) { changes(last, now).forEach { note(it) }; last = now }
        val o = JSONObject().put("ok", now.isNotEmpty()).put("did", did).put("back", if (backAt > 0) maxOf(0L, (backAt - System.currentTimeMillis()) / 1000) else -1)
            .put("changed", c.getSharedPreferences("carTest", Context.MODE_PRIVATE).all.isNotEmpty())
            .put("values", JSONObject(last as Map<*, *>)).put("events", JSONArray(synchronized(events) { events.toList() }))
        then(o.toString())
    }.let { }
}
