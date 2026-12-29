package com.docunest.dock.home.core.car

import org.json.JSONArray
import org.json.JSONObject

/**
 * Notices a refuel: the gauge stands clearly higher after a stop than it did while driving. Medians, because the fuel sloshes and
 * the level tips on a slope. [base] survives a power-off (kept by CarFeed): the unit is usually off at the pump.
 */
class RefuelDetector(var base: Double? = null, private var stopped: Boolean = true) {
    /** Reported at this stop: the new starting point once the car drives on. */
    private var told: Double? = null
    /** What to remember over a power-off. */
    val keep get() = told ?: base
    private val drive = ArrayDeque<Int>()
    private val still = ArrayDeque<Int>()

    data class Refuel(val before: Double, val after: Double) { val litres get() = after - before }

    /** One reading a second. The same stop can report again with a larger amount. */
    fun feed(fuel: Int, speedKmh: Double): Refuel? {
        if (fuel <= 0) return null
        if (speedKmh > 5) {
            if (stopped) { drive.clear(); stopped = false; told?.let { base = it }; told = null }
            drive.addLast(fuel); if (drive.size > 180) drive.removeFirst()
            still.clear()
            if (drive.size >= 60) base = median(drive)
            return null
        }
        stopped = true
        still.addLast(fuel); if (still.size > 20) still.removeFirst()
        val b = base ?: return null
        if (still.size < 15) return null
        val now = median(still)
        if (now - b < MIN_L) return null
        told = maxOf(told ?: 0.0, now)
        return Refuel(b, now)
    }

    companion object {
        const val MIN_L = 4.0
        fun median(l: Collection<Int>): Double = l.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2.0 }
    }
}

/** The sums: any two of litres, price per litre and total give the third; with only one, the gauge's litres stand in. */
object FuelMath {
    data class Sum(val litres: Double?, val price: Double?, val total: Double?, val guessed: Boolean)

    fun solve(litres: Double?, price: Double?, total: Double?, gaugeL: Double?): Sum {
        val l = litres?.takeIf { it > 0 }; val p = price?.takeIf { it > 0 }; val t = total?.takeIf { it > 0 }
        return when {
            l != null && p != null -> Sum(l, p, t ?: (l * p), false)
            l != null && t != null -> Sum(l, t / l, t, false)
            p != null && t != null -> Sum(t / p, p, t, false)
            l != null -> Sum(l, null, null, false)
            gaugeL == null || gaugeL <= 0 -> Sum(null, p, t, false)
            p != null -> Sum(gaugeL, p, gaugeL * p, true)
            t != null -> Sum(gaugeL, t / gaugeL, t, true)
            else -> Sum(gaugeL, null, null, true)
        }
    }
}

/** The refuels, newest last, as one JSON file's text. [km] and [usedL] are since the refuel before. */
class FuelBook(text: String?) {
    private val list = runCatching { JSONArray(text ?: "[]") }.getOrDefault(JSONArray())

    private fun last(): JSONObject? = if (list.length() == 0) null else list.getJSONObject(list.length() - 1)

    fun isNew(stop: String) = last()?.optString("stop") != stop
    fun lastAfter(): Double? = last()?.optDouble("after")?.takeIf { !it.isNaN() }

    /** [stop] marks one stop: more fuel at the same stop makes the same entry larger. */
    fun refuel(r: RefuelDetector.Refuel, stop: String, at: Long, km: Double, lat: Double?, lng: Double?): Boolean {
        val l = last()
        if (l != null && l.optString("stop") == stop) {
            if (r.after <= l.optDouble("after") + 0.5) return false
            l.put("after", r.after).put("gaugeL", r.litres)
            return true
        }
        val e = JSONObject().put("id", at).put("at", at).put("stop", stop).put("before", r.before).put("after", r.after).put("gaugeL", r.litres).put("state", "ask")
        if (l != null && !l.isNull("after") && km > 20) {
            val used = l.getDouble("after") - r.before
            e.put("km", km).put("usedL", used)
            if (used > 3) e.put("per100", used / km * 100)
        }
        if (lat != null && lng != null) e.put("lat", lat).put("lng", lng)
        list.put(e)
        return true
    }

    fun find(id: Long): JSONObject? = (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.optLong("id") == id }

    fun fill(id: Long, litres: Double?, price: Double?, total: Double?): Boolean {
        val e = find(id) ?: return false
        val s = FuelMath.solve(litres, price, total, e.optDouble("gaugeL").takeIf { !it.isNaN() })
        for ((k, v) in listOf("litres" to s.litres, "price" to s.price, "total" to s.total)) e.put(k, v ?: JSONObject.NULL)
        e.put("guessed", s.guessed).put("state", "done")
        return true
    }

    /** "later" (asks no more by itself, stays open on the page) or "no" (it wasn't a refuel). */
    fun answer(id: Long, what: String): Boolean {
        val e = find(id) ?: return false
        if (what != "later" && what != "no") return false
        e.put("state", what)
        return true
    }

    /** The last known € per litre. */
    fun price(): Double? = (list.length() - 1 downTo 0).map { list.getJSONObject(it) }.firstOrNull { it.optString("state") == "done" && it.optDouble("price") > 0 }?.optDouble("price")
    fun asking(): JSONObject? = last()?.takeIf { it.optString("state") == "ask" }
    fun newestFirst(n: Int): JSONArray = JSONArray((list.length() - 1 downTo 0).map { list.getJSONObject(it) }.filter { it.optString("state") != "no" }.take(n))
    override fun toString() = list.toString()
}
