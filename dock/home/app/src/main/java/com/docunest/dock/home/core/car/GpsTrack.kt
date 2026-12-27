package com.docunest.dock.home.core.car

import com.docunest.dock.home.core.RouteGeo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * A drive as both GPS units saw it (owner, 2026-12-26: "2 paths with no nav corrections"): raw fixes only, never snapped or smoothed,
 * and one line per position that changed. File: `<start>.csv`, lines "u|c,ms since start,lat,lng,accuracy". Never deleted by itself.
 */
class GpsTrack(private val dir: File) {
    private var file: File? = null
    var startedAt = 0L; private set
    private var zero = 0L
    private val last = HashMap<Char, Pair<Double, Double>>()
    /** The running recording, for the live map (owner, 2026-12-27). */
    private val now = mapOf('u' to ArrayList<JSONArray>(), 'c' to ArrayList<JSONArray>())
    val count = sortedMapOf('c' to 0, 'u' to 0)
    val on get() = file != null

    /** [wall] names it, [up] is the clock the fixes are on. */
    fun start(wall: Long, up: Long) { dir.mkdirs(); startedAt = wall; zero = up; last.clear(); now.values.forEach { it.clear() }; count.keys.forEach { count[it] = 0 }; file = File(dir, "$wall.csv").apply { writeText("") } }
    fun stop() { file?.let { if (it.length() == 0L) it.delete() }; file = null }

    fun add(who: Char, up: Long, lat: Double, lng: Double, acc: Float?) {
        val f = file ?: return
        if (up < zero) return
        if (up - zero > MAX_MS) return stop()
        last[who]?.let { if (RouteGeo.distM(it.first, it.second, lat, lng) < 0.1) return }
        last[who] = lat to lng; count[who] = count[who]!! + 1
        now.getValue(who).add(point(up - zero, lat, lng, (acc ?: -1f).toInt()))
        f.appendText("%s,%d,%.7f,%.7f,%.0f\n".format(Locale.US, who, up - zero, lat, lng, acc ?: -1f))
    }

    fun list(): JSONArray = JSONArray(dir.listFiles { f -> f.name.endsWith(".csv") }.orEmpty().filter { it != file }.sortedByDescending { it.name }.take(30).map { f ->
        var u = 0; var c = 0; var end = 0L
        f.forEachLine { if (it.startsWith("u")) u++ else c++; it.split(',').getOrNull(1)?.toLongOrNull()?.let { t -> end = maxOf(end, t) } }
        JSONObject().put("id", f.nameWithoutExtension.toLong()).put("unit", u).put("car", c).put("min", end / 60_000.0)
    })

    private fun point(ms: Long, lat: Double, lng: Double, acc: Int) = JSONArray(listOf(Math.round(ms / 100.0) / 10.0, Math.round(lat * 1e6), Math.round(lng * 1e6), acc))

    /** What came since the page last asked: it has [u] and [c] dots already. Null = nothing is being recorded. */
    fun since(u: Int, c: Int): JSONObject? = if (!on) null else JSONObject().put("id", startedAt).put("u", u).put("c", c)
        .put("unit", JSONArray(now.getValue('u').drop(u))).put("car", JSONArray(now.getValue('c').drop(c)))

    private fun of(id: Long) = File(dir, "$id.csv")
    fun delete(id: Long) = of(id) != file && of(id).delete()

    /** Small enough for one answer: seconds, and degrees as whole millionths (11 cm). */
    fun json(id: Long): JSONObject {
        val o = JSONObject().put("id", id)
        val lines = runCatching { of(id).readLines() }.getOrDefault(emptyList()).map { it.split(',') }.filter { it.size == 5 }
        for ((k, w) in listOf("unit" to "u", "car" to "c")) o.put(k, JSONArray(lines.filter { it[0] == w }.sortedBy { it[1].toLong() }.map { p ->
            point(p[1].toLong(), p[2].toDouble(), p[3].toDouble(), p[4].toInt())
        }))
        return o
    }

    companion object { const val MAX_MS = 90 * 60_000L }
}
