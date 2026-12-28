package com.docunest.dock.home.core.car

import org.json.JSONObject

/**
 * One power-on in seconds (owner, 2026-12-28: "start as soon as possible, I'll say if I notice"): when Car home's background part ran,
 * when the raw feed came, each GPS's first position as far as we could see it, how far apart they were, and how long KSW's service
 * said nothing because it was restarted (wheel buttons, reversing camera). Pure, tested.
 */
class StartLog {
    private val at = java.util.Collections.synchronizedMap(LinkedHashMap<String, Double>())
    var saved = false; private set
    /** Only the first time counts. */
    fun mark(what: String, s: Double) { if (what !in at) at[what] = s }
    /** Only the largest counts. */
    fun most(what: String, s: Double) { at[what] = maxOf(at[what] ?: 0.0, s) }
    operator fun get(what: String) = at[what]
    /** True once, when there's nothing more to wait for: a minute after both positions, or 5 min after power-on. */
    fun due(s: Double): Boolean {
        val both = listOf("unit", "bmw").all { it in at } && s > maxOf(at["unit"]!!, at["bmw"]!!) + 60
        if (saved || !both && s < 300) return false
        saved = true
        return true
    }
    fun json(): JSONObject = JSONObject().also { o -> at.forEach { (k, v) -> o.put(k, Math.round(v * 10) / 10.0) } }
}
