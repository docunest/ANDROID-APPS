package com.docunest.dock.home.core.car

import org.json.JSONArray
import org.json.JSONObject

/**
 * Finds what a raw message means by being shown (owner, 2026-12-28: "Finish builds"): the driver switches something, taps what it is
 * now, and only a message whose bits follow every switch, there and back, is believed. Pure, tested.
 */
object Teach {
    class Signal(val id: String, val name: String, val states: List<String>)

    /** The names of the driving modes are [com.docunest.dock.home.core.CarFeed.MODES]. */
    val SIGNALS = listOf(
        Signal("mode", "Driving mode", listOf("Comfort", "Sport", "Eco Pro")),
        Signal("ac", "Air conditioning", listOf("Off", "On")),
        Signal("seat", "Driver's seat heating", listOf("Off", "On")),
        Signal("rear", "Rear window heating", listOf("Off", "On")),
        Signal("wipers", "Wipers", listOf("Off", "On")),
        Signal("beam", "High beam", listOf("Off", "On")),
        Signal("window", "Driver's window", listOf("Closed", "Open")),
    )

    /** In frame [id], byte [at] and [mask]: one value per state. */
    class Code(val id: Int, val at: Int, val mask: Int, val values: List<Int>) {
        fun state(d: IntArray): Int? = if (at >= d.size) null else values.indexOf(d[at] and mask).takeIf { it >= 0 }
        fun json(): JSONObject = JSONObject().put("id", id).put("at", at).put("mask", mask).put("values", JSONArray(values))
        override fun toString() = "%03X byte %d mask %02X = %s".format(id, at, mask, values.joinToString("/") { "%02X".format(it) })
        companion object {
            fun of(j: JSONObject) = Code(j.getInt("id"), j.getInt("at"), j.getInt("mask"), j.getJSONArray("values").let { a -> List(a.length()) { a.getInt(it) } })
        }
    }

    /** One lesson: every state is shown [visits] times in turn. */
    class Lesson(val signal: Signal) {
        private val visits = if (signal.states.size > 2) 2 else 3
        val steps = signal.states.size * visits
        var step = 0; private set
        private var from = 0L
        val listening get() = from > 0
        val done get() = step >= steps
        val want get() = signal.states[step % signal.states.size]
        private val latest = HashMap<Int, IntArray>()
        private val seen = List(steps) { HashMap<Int, ArrayList<IntArray>>() }

        @Synchronized fun feed(t: Long, id: Int, d: IntArray) {
            latest[id] = d
            // The first second may still carry the old state.
            if (listening && !done && t - from > SETTLE_MS) seen[step].getOrPut(id) { ArrayList() }.let { l -> if (l.size < 400 && l.none { it.contentEquals(d) }) l.add(d) }
        }

        /** The driver says it's switched. */
        @Synchronized fun shown(t: Long): Boolean { if (done || listening) return false; from = t; return true }

        /** True when a step has just ended. */
        @Synchronized fun tick(t: Long): Boolean {
            if (!listening || t - from < LISTEN_MS) return false
            // Sent only when it changes: then the last one still counts.
            latest.forEach { (id, d) -> seen[step].getOrPut(id) { arrayListOf(d) } }
            step++; from = 0
            return true
        }

        fun leftS(t: Long) = if (listening) ((LISTEN_MS - (t - from) + 999) / 1000).coerceAtLeast(0) else 0

        @Synchronized fun codes(): List<Code> {
            if (!done) return emptyList()
            val n = signal.states.size
            val out = ArrayList<Code>()
            for (id in seen[0].keys) {
                val by = List(n) { s -> (0 until steps).filter { it % n == s }.flatMap { seen[it][id] ?: return@List emptyList() } }
                if (by.any { it.isEmpty() }) continue
                for (at in 0 until by.minOf { l -> l.minOf { it.size } }) {
                    // Only the bits that never moved while the state stayed the same (counters and checksums drop out).
                    var mask = 0xFF
                    val all = by.map { l -> l.fold(0xFF) { a, d -> a and d[at] }.also { and -> mask = mask and (and xor l.fold(0) { a, d -> a or d[at] }).inv() } }
                    val v = all.map { it and mask }
                    if (v.toSet().size == n) out += Code(id, at, mask, v)
                }
            }
            // Fewest changed bits first: a switch rather than a number that happened to follow. One per message.
            return out.sortedBy { c -> Integer.bitCount(c.values.reduce { a, b -> a or b } xor c.values.reduce { a, b -> a and b }) }.distinctBy { it.id }.take(5)
        }

        companion object { const val SETTLE_MS = 1_000L; const val LISTEN_MS = 7_000L }
    }

    /** What was learned, read live. Several messages often say the same: more than half of those heard must agree. */
    class Known(json: String?) {
        private val codes = java.util.concurrent.ConcurrentHashMap<String, List<Code>>()
        private val now = java.util.concurrent.ConcurrentHashMap<Int, IntArray>()
        init { runCatching { val j = JSONObject(json ?: "{}"); j.keys().forEach { k -> codes[k] = j.getJSONArray(k).let { a -> List(a.length()) { Code.of(a.getJSONObject(it)) } } } } }
        fun put(id: String, c: List<Code>) { if (c.isEmpty()) codes.remove(id) else codes[id] = c }
        fun has(id: String) = codes.containsKey(id)
        fun feed(id: Int, d: IntArray) { if (codes.values.any { l -> l.any { it.id == id } }) now[id] = d }
        /** The raw feed ended: what it said last is no longer known. */
        fun forget() = now.clear()
        fun state(s: Signal): String? {
            val votes = (codes[s.id] ?: return null).mapNotNull { c -> now[c.id]?.let { c.state(it) ?: -1 } }
            val best = votes.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
            return if (best.key >= 0 && best.value * 2 > votes.size) s.states[best.key] else null
        }
        override fun toString(): String = JSONObject().also { o -> codes.forEach { (k, l) -> o.put(k, JSONArray(l.map { it.json() })) } }.toString()
    }
}

/**
 * The fuel level between the gauge's whole litres: goes down by what the engine is estimated to burn and stays within half a litre of the
 * gauge's middle value. (The tank's two raw sensors, 0x349, move by litres when the fuel sloshes; 2026-12-27.)
 */
class FuelLevel(var level: Double? = null) {
    private val last = ArrayDeque<Int>()
    fun step(dt: Double, gauge: Int, lph: Double): Double? {
        if (gauge <= 0) return level
        last.addLast(gauge); if (last.size > 180) last.removeFirst()
        if (last.size < 15) return level
        val newest = RefuelDetector.median(last.toList().takeLast(15))
        val l = level
        // First time, a refuel, or driven without this running.
        if (l == null || Math.abs(newest - l) > 3) { last.clear(); level = newest; return level }
        val mid = RefuelDetector.median(last)
        val burned = l - lph * dt / 3600
        val inside = burned.coerceIn(mid - 0.5, mid + 0.5)
        level = burned + (inside - burned) * (dt / 30).coerceAtMost(1.0)
        return level
    }
}
