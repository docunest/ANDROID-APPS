package com.docunest.dock.home.core.car

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One line every 5 s while the engine runs, a file per day (about 150 KB for four hours). Never deleted by itself. */
class CarHistory(private val dir: File) {
    data class Row(val at: Long, val speed: Double, val rpm: Double, val load: Double, val lph: Double, val coolant: Double, val oil: Double,
                   val measured: Boolean, val score: Double, val mode: String, val km: Double, val kw: Double = 0.0,
                   /** Where, how high and the strongest force in these 5 s (g), for the replay; NaN = not known. */
                   val lat: Double = Double.NaN, val lng: Double = Double.NaN, val alt: Double = Double.NaN, val g: Double = 0.0)

    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun add(r: Row) {
        dir.mkdirs()
        File(dir, day.format(Date(r.at)) + ".csv").appendText(line(r) + "\n")
    }

    /** From [since] on, oldest first. */
    fun rows(since: Long): List<Row> {
        val from = day.format(Date(since))
        return dir.listFiles { f -> f.name.endsWith(".csv") && f.nameWithoutExtension >= from }.orEmpty().sortedBy { it.name }
            .flatMap { f -> f.useLines { l -> l.mapNotNull { parse(it) }.filter { it.at >= since }.toList() } }
    }

    companion object {
        const val STEP_S = 5.0

        fun line(r: Row) = "%d,%.0f,%.0f,%.0f,%.2f,%.0f,%.0f,%d,%.0f,%s,%.3f,%.0f".format(Locale.US, r.at, r.speed, r.rpm, r.load, r.lph, r.coolant, r.oil, if (r.measured) 1 else 0, r.score, r.mode, r.km, r.kw) +
            (if (r.lat.isNaN()) "" else ",%.5f,%.5f,%s,%.2f".format(Locale.US, r.lat, r.lng, if (r.alt.isNaN()) "" else "%.0f".format(Locale.US, r.alt), r.g))

        /** For the map: [s since the first, lat and lng in millionths, km/h, l/h, load %, force in hundredths of g, height]; at most [most] points, the strongest force of those joined. */
        fun replay(rows: List<Row>, most: Int = 1500): JSONArray {
            val l = rows.filter { !it.lat.isNaN() }; val per = maxOf(1, (l.size + most - 1) / most)
            return JSONArray(l.chunked(per).map { c -> val r = c.first()
                JSONArray(listOf((r.at - l.first().at) / 1000, Math.round(r.lat * 1e6), Math.round(r.lng * 1e6), Math.round(c.map { it.speed }.average()), Math.round(c.map { it.lph }.average() * 10) / 10.0,
                    Math.round(c.map { it.load }.average()), Math.round(c.maxOf { it.g } * 100), if (r.alt.isNaN()) null else Math.round(r.alt))) })
        }

        fun parse(s: String): Row? = runCatching {
            val p = s.split(',')
            Row(p[0].toLong(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), p[7] == "1", p[8].toDouble(), p[9], p[10].toDouble(), p.getOrNull(11)?.toDouble() ?: 0.0,
                p.getOrNull(12)?.toDoubleOrNull() ?: Double.NaN, p.getOrNull(13)?.toDoubleOrNull() ?: Double.NaN, p.getOrNull(14)?.toDoubleOrNull() ?: Double.NaN, p.getOrNull(15)?.toDoubleOrNull() ?: 0.0)
        }.getOrNull()

        /** At most [most] points (averages), columns of numbers; a stop of more than a minute = a gap (null). */
        fun chart(rows: List<Row>, most: Int = 240): JSONObject {
            val o = JSONObject()
            val names = listOf("t", "speed", "load", "lph", "coolant", "oil", "score", "kw")
            val cols = names.map { JSONArray() }
            val per = maxOf(1, (rows.size + most - 1) / most)
            var prev = 0L
            for (g in rows.chunked(per)) {
                if (prev > 0 && g.first().at - prev > 60_000) { cols[0].put(prev + 1000); cols.drop(1).forEach { it.put(JSONObject.NULL) } }
                prev = g.last().at
                cols[0].put(g.first().at)
                val v = listOf<(Row) -> Double>({ it.speed }, { it.load }, { it.lph }, { it.coolant }, { it.oil }, { it.score }, { it.kw })
                v.forEachIndexed { i, f -> cols[i + 1].put(Math.round(g.map(f).average() * 10) / 10.0) }
            }
            names.forEachIndexed { i, n -> o.put(n, cols[i]) }
            return o.put("measured", rows.isNotEmpty() && rows.all { it.measured })
        }

        /** Per driving mode, only while moving: distance, use, load, score, and how hard it pulled away. */
        fun modes(rows: List<Row>): JSONArray {
            val out = JSONArray()
            rows.filter { it.speed > 3 }.groupBy { it.mode }.toSortedMap().forEach { (m, l) ->
                val km = l.sumOf { it.km }
                if (km < 1) return@forEach
                val litres = l.sumOf { it.lph } * STEP_S / 3600
                out.put(JSONObject().put("mode", m).put("km", km).put("litres", litres).put("per100", litres / km * 100)
                    .put("load", l.map { it.load }.average()).put("score", l.map { it.score }.average()).put("kmh", km / (l.size * STEP_S / 3600)))
            }
            return out
        }
    }
}
