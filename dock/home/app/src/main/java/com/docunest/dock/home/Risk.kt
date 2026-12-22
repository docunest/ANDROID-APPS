package com.docunest.dock.home

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Car and caravan together (owner, 2026-12-22: caravan mode). Metres and tonnes. */
class Rig(val heightM: Double, val widthM: Double, val lengthM: Double, val weightT: Double)

/** A stretch of the route that's hard with a caravan. Red: better not. Orange: carefully. */
class Risk(val kind: Kind, val red: Boolean, val fromM: Double, val toM: Double, val words: String) {
    enum class Kind { LIMIT, CORNER, STEEP, NARROW, SURFACE }
}

/**
 * What is risky along a route with a caravan, out of what the offline road data knows (shape, height, lanes, surface)
 * and the mapped limits. A road without any of it isn't safe, only unknown. Pure, tested.
 */
object RiskRule {
    /** [tags] and [elev] per point; the tags are those of the piece that ends there. */
    fun of(way: ExploreRule.Way, tags: List<String>, elev: DoubleArray, junctions: Set<Int>, rig: Rig, limits: List<Limits.Hit>): List<Risk> {
        val t = tags.map { s -> s.split(' ').mapNotNull { val i = it.indexOf('='); if (i > 0) it.substring(0, i) to it.substring(i + 1) else null }.toMap() }
        return (merge(limits(limits, rig), 30.0) + corners(way, t, junctions, rig) + steep(way, t, elev) + tagged(way, t)).sortedBy { it.fromM }
    }

    private fun n(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun limits(hits: List<Limits.Hit>, rig: Rig) = hits.mapNotNull { h ->
        val (mine, unit, name) = when (h.kind) { 'h' -> Triple(rig.heightM, "m", "Height"); 'b' -> Triple(rig.widthM, "m", "Width"); 'l' -> Triple(rig.lengthM, "m", "Length"); else -> Triple(rig.weightT, "t", "Weight") }
        val close = when (h.kind) { 'h' -> 0.2; 'b' -> 0.2; else -> 0.0 }
        if (h.value >= mine + close) null else Risk(Risk.Kind.LIMIT, h.value < mine, h.fromM, h.toM, "$name limit ${n(h.value)} $unit")
    }

    private val BIG = setOf("motorway", "trunk", "motorway_link", "trunk_link")

    /** Hairpins: much turning within a few metres. At a junction only a turn back on itself counts. */
    private fun corners(w: ExploreRule.Way, t: List<Map<String, String>>, junctions: Set<Int>, rig: Rig): List<Risk> {
        val turn = DoubleArray(w.size)
        var before: Double? = null
        for (i in 0 until w.size - 1) {
            val b = w.segment(i, w.lat[i], w.lng[i])?.bearing ?: continue
            before?.let { turn[i] = ((b - it) % 360 + 540) % 360 - 180 }
            before = b
        }
        val out = ArrayList<Risk>()
        for (i in 1 until w.size - 1) {
            if (turn[i] == 0.0 || t[i]["junction"] == "roundabout" || t[i + 1]["junction"] == "roundabout" || t[i]["highway"] == "motorway") continue
            var sum = 0.0; var count = 0; var best: Risk? = null
            for (j in i until w.size - 1) {
                val len = w.cum[j] - w.cum[i]; if (len > 45 || t[j]["junction"] == "roundabout") break
                if (turn[j] == 0.0) continue
                sum += turn[j]; count++
                if (abs(sum) < 110) continue
                val r: Risk? = if (count == 1 || (i..j).any { it in junctions }) {
                    if (len > 25) null else Risk(Risk.Kind.CORNER, abs(sum) >= 150, w.cum[i] - 10, w.cum[j] + 10, "Sharp turn")
                } else {
                    // n corners of a drawn curve hold n - 1 pieces of its length.
                    val radius = len / (Math.toRadians(abs(sum)) * (count - 1) / count)
                    if (radius > max(12.0, rig.lengthM * 1.3)) null else Risk(Risk.Kind.CORNER, radius < rig.lengthM * 0.7, w.cum[i] - 5, w.cum[j] + 5, "Hairpin")
                }
                if (r != null && (best == null || r.red && !best.red)) best = r
            }
            best?.let { out += it }
        }
        return merge(out, 5.0)
    }

    /** Over 200 m, so an uneven height grid doesn't make hills. Not on motorways: bridges and tunnels lie off the ground. */
    private fun steep(w: ExploreRule.Way, t: List<Map<String, String>>, elev: DoubleArray): List<Risk> {
        val out = ArrayList<Risk>(); var j = 0
        for (i in 0 until w.size) {
            while (j < w.size - 1 && w.cum[j] - w.cum[i] < 200) j++
            val len = w.cum[j] - w.cum[i]; if (len < 200) break
            if (len > 600 || t[j]["highway"] in BIG || t[min(i + 1, j)]["highway"] in BIG) continue
            val g = (elev[j] - elev[i]) / len * 100
            if (abs(g) < 10 || abs(g) > 30) continue
            out += Risk(Risk.Kind.STEEP, abs(g) >= 15, w.cum[i], w.cum[j], "Steep ${if (g > 0) "climb" else "descent"} ${abs(g).roundToInt()}%")
        }
        return merge(out, 60.0)
    }

    private val ROUGH = setOf("unpaved", "gravel", "ground", "dirt", "grass", "compacted", "sand", "fine_gravel", "earth", "mud", "pebblestone", "clay", "rock", "stone")
    private fun tagged(w: ExploreRule.Way, t: List<Map<String, String>>): List<Risk> {
        val out = ArrayList<Risk>()
        for (i in 1 until w.size) {
            val a = t[i]; val from = w.cum[i - 1]; val to = w.cum[i]; val smooth = a["smoothness"]; val hw = a["highway"]
            when {
                hw == "track" -> out += Risk(Risk.Kind.SURFACE, true, from, to, "Farm track")
                smooth in setOf("very_bad", "horrible", "very_horrible", "impassable") -> out += Risk(Risk.Kind.SURFACE, true, from, to, "Very bad road")
                a["surface"] in ROUGH -> out += Risk(Risk.Kind.SURFACE, false, from, to, "Unpaved road")
                smooth == "bad" -> out += Risk(Risk.Kind.SURFACE, false, from, to, "Bad road surface")
            }
            val oneWay = a["oneway"] in setOf("yes", "true", "1", "-1") || a["junction"] == "roundabout"
            if (a["lanes"] in setOf("1", "1.5") && !oneWay) out += Risk(Risk.Kind.NARROW, false, from, to, "One lane for both ways")
            else if (hw == "living_street") out += Risk(Risk.Kind.NARROW, false, from, to, "Narrow street")
        }
        return merge(out, 60.0)
    }

    /** Neighbours of one kind and level are one stretch; it keeps the words of its worst part. */
    private fun merge(l: List<Risk>, gapM: Double): List<Risk> {
        val out = ArrayList<Risk>()
        for (r in l.sortedBy { it.fromM }) {
            val k = out.indexOfLast { it.kind == r.kind && it.words.substringBeforeLast(' ') == r.words.substringBeforeLast(' ') && r.fromM - it.toM <= gapM }
            if (k < 0) { out += r; continue }
            val a = out[k]; val worst = if (percent(r) > percent(a) || r.red && !a.red) r else a
            // An orange approach stays orange: only what overlaps or is alike becomes one.
            if (a.red == r.red) out[k] = Risk(a.kind, a.red, a.fromM, max(a.toM, r.toM), worst.words)
            else if (r.fromM < a.toM && r.red) { out[k] = Risk(a.kind, false, a.fromM, r.fromM, a.words); out += r }
            else if (r.toM > a.toM) out += Risk(r.kind, r.red, a.toM, r.toM, r.words)
        }
        return out.filter { it.toM - it.fromM > 1 }
    }
    private fun percent(r: Risk) = r.words.substringAfterLast(' ').removeSuffix("%").toIntOrNull() ?: 0

    /** How bad a way is: a mapped limit outweighs everything, orange hardly counts. */
    fun score(l: List<Risk>) = l.sumOf { r -> (if (r.kind == Risk.Kind.LIMIT) 20.0 else 1.0 + (r.toM - r.fromM) / 1000) * (if (r.red) 1.0 else 0.1) }

    /** Is the way around worth it? Much longer only for a limit. */
    fun better(new: List<Risk>, newS: Double, old: List<Risk>, oldS: Double, firstS: Double): Boolean {
        val allow = if (old.any { it.red && it.kind == Risk.Kind.LIMIT } && new.none { it.red && it.kind == Risk.Kind.LIMIT }) max(firstS * 3, firstS + 3600) else max(firstS * 1.5, firstS + 900)
        val a = score(new); val b = score(old)
        return newS <= allow && (a < b - 0.5 || a <= b && newS < oldS)
    }
}

/** Mapped limits of Spain and Portugal (assets/road/limits.txt, made by dock/tools/road-limits/build.py). Pure, tested. */
class Limits(lines: Sequence<String>) {
    class Hit(val kind: Char, val value: Double, val fromM: Double, val toM: Double)
    private class One(val kind: Char, val value: Double, val lat: DoubleArray, val lng: DoubleArray)
    private val cells = HashMap<Long, ArrayList<One>>()
    var size = 0; private set

    init {
        for (l in lines) {
            val p = l.split(' '); if (p.size < 5) continue
            val n = (p.size - 1) / 2; val la = DoubleArray(n); val ln = DoubleArray(n); var a = 0; var b = 0
            for (i in 0 until n) { a += p[1 + 2 * i].toInt(); b += p[2 + 2 * i].toInt(); la[i] = a / 1e5; ln[i] = b / 1e5 }
            val o = One(p[0][0], p[0].substring(1).toDouble(), la, ln); size++
            la.indices.map { cell(la[it], ln[it]) }.toSet().forEach { cells.getOrPut(it) { ArrayList() } += o }
        }
    }
    private fun cell(lat: Double, lng: Double) = Math.floor(lat * 100).toLong() * 100_000 + Math.floor(lng * 100).toLong() + 50_000

    /** Limited roads the route drives on: two of their points lie on it. A road only crossed has one. */
    fun on(w: ExploreRule.Way): List<Hit> {
        val near = LinkedHashSet<One>()
        for (i in 0 until w.size) {
            // Long straight pieces pass cells without a point in them.
            val steps = if (i == w.size - 1) 1 else max(1, ((w.cum[i + 1] - w.cum[i]) / 400).toInt() + 1)
            for (s in 0 until steps) {
                val u = s.toDouble() / steps; val la = w.lat[i] + (if (s > 0) u * (w.lat[i + 1] - w.lat[i]) else 0.0); val ln = w.lng[i] + (if (s > 0) u * (w.lng[i + 1] - w.lng[i]) else 0.0)
                for (x in -1..1) for (y in -1..1) cells[cell(la + x * 0.005, ln + y * 0.005)]?.let { near += it }
            }
        }
        val out = ArrayList<Hit>()
        for (o in near) {
            val at = ArrayList<Double>()
            for (k in o.lat.indices) {
                var best = 8.0; var m = -1.0
                for (i in 0 until w.size - 1) {
                    if (min(w.lat[i], w.lat[i + 1]) - 0.0002 > o.lat[k] || max(w.lat[i], w.lat[i + 1]) + 0.0002 < o.lat[k]) continue
                    if (min(w.lng[i], w.lng[i + 1]) - 0.0002 > o.lng[k] || max(w.lng[i], w.lng[i + 1]) + 0.0002 < o.lng[k]) continue
                    val s = w.segment(i, o.lat[k], o.lng[k]) ?: continue
                    if (s.offM < best) { best = s.offM; m = s.alongM }
                }
                if (m >= 0) at += m
            }
            if (at.size < 2 || at.max() - at.min() < 4) continue
            out += Hit(o.kind, o.value, at.min(), at.max())
        }
        return out
    }
}
