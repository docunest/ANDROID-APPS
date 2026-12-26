package com.docunest.dock.home.core.car

import org.json.JSONArray
import org.json.JSONObject

/**
 * Fuel test (owner, 2026-12-26): how much went from Start to Stop, per minute and per 100 km, to compare driving modes on cruise
 * control. Three figures side by side, because none is perfect: the tank gauge (real, but whole litres), the car's own average
 * (real and finer, right only if it was reset at the start) and our estimate (smooth, but blind to what a mode changes inside the
 * engine). Pure; survives a restart as text.
 */
class BurnTest(val mode: String, val at: Long, private val tank0: Double?) {
    private var seconds = 0.0
    private var km = 0.0
    private var est = 0.0
    private var tank = tank0
    private var carAvg = 0.0
    private var load = 0.0
    private var h0: Double? = null
    private var h1: Double? = null
    private val points = ArrayList<DoubleArray>() // minutes, estimated litres, gauge drop, car's average
    private var stepS = 10.0
    private var nextAt = 0.0

    fun step(dt: Double, metres: Double, lph: Double, loadPct: Double, tankNow: Double?, carPer100: Double, heightM: Double?) {
        seconds += dt; km += metres / 1000; est += lph * dt / 3600; load += loadPct * dt
        if (tankNow != null) tank = tankNow
        if (carPer100 > 0) carAvg = carPer100
        if (heightM != null) { if (h0 == null) h0 = heightM; h1 = heightM }
        if (seconds < nextAt) return
        nextAt = seconds + stepS
        points += doubleArrayOf(seconds / 60, est, drop(), carAvg)
        if (points.size > 400) { val half = points.filterIndexed { i, _ -> i % 2 == 0 }; points.clear(); points += half; stepS *= 2 }
    }

    private fun drop(): Double { val a = tank0; val b = tank; return if (a == null || b == null) 0.0 else maxOf(0.0, a - b) }
    private fun per(l: Double) = JSONObject().put("litres", l).put("mlMin", if (seconds > 0) l * 60_000 / seconds else 0.0).put("per100", if (km > 0.5) l / km * 100 else JSONObject.NULL)

    /** Enough to compare: the gauge's litre steps make a short run meaningless. */
    fun result(): JSONObject = JSONObject().put("mode", mode).put("at", at).put("min", seconds / 60).put("km", km).put("kmh", if (seconds > 0) km / seconds * 3600 else 0.0)
        .put("load", if (seconds > 0) load / seconds else 0.0).put("gauge", per(drop()).put("ok", drop() >= 5)).put("est", per(est))
        .put("carAvg", if (carAvg > 0) carAvg else JSONObject.NULL).put("climb", if (h0 != null && h1 != null) h1!! - h0!! else JSONObject.NULL)

    fun json(): JSONObject = result().put("points", JSONArray(points.map { p -> JSONArray(p.map { Math.round(it * 1000) / 1000.0 }) }))

    fun save(): String = json().put("s", seconds).put("tank0", tank0 ?: JSONObject.NULL).put("tank", tank ?: JSONObject.NULL).put("step", stepS).put("loadSum", load)
        .put("h0", h0 ?: JSONObject.NULL).put("h1", h1 ?: JSONObject.NULL).toString()

    companion object {
        fun load(text: String): BurnTest? = runCatching {
            val j = JSONObject(text)
            fun d(k: String) = j.optDouble(k).takeIf { !it.isNaN() }
            BurnTest(j.getString("mode"), j.getLong("at"), d("tank0")).apply {
                seconds = j.getDouble("s"); km = j.getDouble("km"); est = j.getJSONObject("est").getDouble("litres"); tank = d("tank"); carAvg = d("carAvg") ?: 0.0
                stepS = j.getDouble("step"); nextAt = seconds; load = j.getDouble("loadSum"); h0 = d("h0"); h1 = d("h1")
                val p = j.getJSONArray("points"); for (i in 0 until p.length()) { val q = p.getJSONArray(i); points += DoubleArray(4) { q.getDouble(it) } }
            }
        }.getOrNull()
    }
}
