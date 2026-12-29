package com.docunest.dock.home.core.car

import org.json.JSONObject

/** One drive's sums (owner, 2026-12-29: "Automatic trip report"): from the first start of the engine until it's been off for [GAP_MS]. Pure. */
class TripLog(saved: String? = null) {
    private var o = runCatching { JSONObject(saved ?: "") }.getOrNull()
    private var ref = Double.NaN
    private fun add(k: String, x: Double) { o!!.put(k, o!!.optDouble(k, 0.0) + x) }
    private fun top(k: String, x: Double) { if (x > o!!.optDouble(k, -1e9)) o!!.put(k, x) }

    /** The engine runs. Returns the finished drive when this second begins a new one. */
    fun step(at: Long, dt: Double, km: Double, kmh: Double, lph: Double, height: Double?, coolant: Double?, oil: Double?, score: Double, mode: String, towing: Boolean): JSONObject? {
        var done: JSONObject? = null
        val old = o
        if (old == null || at - old.optLong("to") > GAP_MS || at < old.optLong("from")) { done = old?.takeIf { it.optDouble("km", 0.0) >= 0.5 }; o = JSONObject().put("from", at); ref = Double.NaN }
        val t = o!!
        t.put("to", at); add("km", km); add("l", lph * dt / 3600); add(if (kmh > 3) "driveS" else "idleS", dt); top("top", kmh)
        if (kmh > 3) { add("scoreSum", score * dt); add("m:$mode", km) }
        if (towing) add("towKm", km)
        coolant?.let { top("coolant", it) }; oil?.let { top("oil", it) }
        // GPS heights wobble: only steps of 8 m count.
        if (height != null) { if (ref.isNaN()) ref = height; val d = height - ref; if (d > 8) { add("up", d); ref = height } else if (d < -8) { add("down", -d); ref = height } }
        return done
    }
    fun count(k: String) { if (o != null) add(k, 1.0) }
    fun saved() = o?.toString()
    fun now(): JSONObject? = o?.let { report(it, null) }

    companion object {
        const val GAP_MS = 20 * 60_000L
        /** What the page shows. */
        fun report(t: JSONObject, price: Double?): JSONObject {
            val km = t.optDouble("km", 0.0); val l = t.optDouble("l", 0.0); val s = t.optDouble("driveS", 0.0)
            val modes = t.keys().asSequence().filter { it.startsWith("m:") }.map { it.drop(2) to t.optDouble(it) }.sortedByDescending { it.second }.toList()
            val r = JSONObject().put("from", t.optLong("from")).put("to", t.optLong("to")).put("km", km).put("l", l).put("per100", if (km > 1) l / km * 100 else JSONObject.NULL)
                .put("min", s / 60).put("idleMin", t.optDouble("idleS", 0.0) / 60).put("avg", if (s > 30) km / s * 3600 else JSONObject.NULL).put("top", t.optDouble("top", 0.0))
                .put("score", if (s > 60) t.optDouble("scoreSum", 0.0) / s else JSONObject.NULL).put("mode", modes.firstOrNull()?.first ?: "").put("tow", km > 0 && t.optDouble("towKm", 0.0) > km / 2)
                .put("eur", (t.optDouble("price").takeIf { !it.isNaN() } ?: price)?.let { it * l } ?: JSONObject.NULL)
            for (k in listOf("up", "down", "coolant", "oil", "slips", "sways")) if (t.has(k)) r.put(k, t.optDouble(k))
            return r
        }
    }
}

/** How far the tank really goes: litres per km of the last [OVER_KM] or so, not BMW's guess (owner, 2026-12-29). Hooking up starts anew. Pure. */
class RangeLeft(var km: Double = 0.0, var l: Double = 0.0, var towing: Boolean = false) {
    fun step(kmNow: Double, litres: Double, tow: Boolean) {
        if (tow != towing) { towing = tow; km = 0.0; l = 0.0 }
        val k = Math.exp(-kmNow / OVER_KM); km = km * k + kmNow; l = l * k + litres
    }
    val per100 get() = if (km < 3 || l <= 0) null else l / km * 100
    /** Until [RESERVE_L] are left. */
    fun left(tankL: Double?): Double? = per100?.let { p -> tankL?.let { maxOf(0.0, it - RESERVE_L) / p * 100 } }
    companion object { const val OVER_KM = 40.0; const val RESERVE_L = 4.0 }
}
