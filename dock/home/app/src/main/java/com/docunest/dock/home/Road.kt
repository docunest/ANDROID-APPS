package com.docunest.dock.home

import android.content.Context
import btools.router.Hints
import btools.router.OsmNodeNamed
import btools.router.RoutingContext
import btools.router.RoutingEngine
import java.io.File

/** Driving routes worked out on the unit, without internet (BRouter on OpenStreetMap road data). */
class Road(private val context: Context, private val segments: File) {
    private val limits by lazy { runCatching { context.assets.open("road/limits.txt").bufferedReader().useLines { Limits(it) } }.onFailure { HomeLog.add("NAV", "limits: ${it.message}") }.getOrElse { Limits(emptySequence()) } }
    @Volatile private var stopped = false
    private val profile = File(context.filesDir, "road-profile").apply { mkdirs() }
    @Volatile private var running: RoutingEngine? = null

    init {
        // Again with every version of the app: the profile and its key table belong together.
        for (n in listOf("car-fast.brf", "lookups.dat")) context.assets.open("road/$n").use { i -> File(profile, n).outputStream().use { i.copyTo(it) } }
    }

    fun cancel() { stopped = true; running?.terminate() }

    /**
     * The way for this [rig]. The risky stretches are found either way; only with [caravan] the way changes: it keeps
     * to bigger roads, and is worked out again around what is red, as long as that gets better and not much longer.
     */
    fun route(from: Pair<Double, Double>, to: Pair<Double, Double>, heading: Int?, rig: Rig, caravan: Boolean): Guide.Route {
        cancel(); stopped = false
        val began = System.currentTimeMillis()
        val first = once(from, to, heading, caravan, emptyList(), rig); var best = first; var last = first
        if (!caravan) return first
        val avoid = ArrayList<Pair<Double, Double>>(); val w = 150.0
        for (round in 1..5) {
            if (stopped || System.currentTimeMillis() - began > 15_000) break
            val new = last.risks.filter { it.red && it.toM > w && it.fromM < last.lengthM - w }.map { last.way.at(((it.fromM + it.toM) / 2).coerceIn(w, last.lengthM - w)) }
            if (new.isEmpty() || !avoid.addAll(new)) break
            last = try { once(from, to, heading, true, avoid, rig) } catch (e: Exception) { break } // no way without it
            if (RiskRule.better(last.risks, last.seconds, best.risks, best.seconds, first.seconds)) best = last
        }
        if (stopped) throw IllegalStateException("terminated")
        if (best !== first) HomeLog.add("NAV", "caravan: around ${first.risks.count { it.red }} red spots, ${best.risks.count { it.red }} left, ${"%+.1f".format(java.util.Locale.US, (best.lengthM - first.lengthM) / 1000)} km")
        return best
    }

    /** Blocking, seconds on the car. [heading]: where the car points, so the way doesn't begin with a U-turn. */
    private fun once(from: Pair<Double, Double>, to: Pair<Double, Double>, heading: Int?, caravan: Boolean, avoid: List<Pair<Double, Double>>, rig: Rig): Guide.Route {
        val rc = RoutingContext()
        rc.localFunction = File(profile, "car-fast.brf").path
        rc.memoryclass = 128
        rc.turnInstructionMode = 3
        rc.keyValues = hashMapOf("vmax" to if (caravan) "90" else "110", "avoid_unpaved" to "1", "caravan" to if (caravan) "1" else "0")
        // 5 m around the middle of the stretch closes that road and not the one beside it.
        if (avoid.isNotEmpty()) rc.nogopoints = avoid.mapTo(ArrayList<OsmNodeNamed>()) { node(it, "nogo").apply { radius = 5.0; nogoWeight = Double.NaN; isNogo = true } }
        if (heading != null) { rc.startDirection = heading; rc.forceUseStartDirection = true }
        val e = RoutingEngine(null, null, segments, arrayListOf(node(from, "from"), node(to, "to")), rc)
        e.quite = true; running = e
        e.doRun(0)
        if (running === e) running = null
        val t = e.foundTrack
        if (e.errorMessage != null || t == null || t.nodes.size < 2) throw IllegalStateException(e.errorMessage ?: "no way found")
        val la = DoubleArray(t.nodes.size) { t.nodes[it].iLat / 1e6 - 90 }; val ln = DoubleArray(t.nodes.size) { t.nodes[it].iLon / 1e6 - 180 }
        val turns = Hints.of(t).map { Guide.Turn(it[0], it[1], it[2]) }; val way = ExploreRule.Way(la, ln)
        val risks = runCatching { RiskRule.of(way, t.nodes.map { Hints.tags(it) }, DoubleArray(la.size) { t.nodes[it].elev }, turns.filter { it.cmd != 1 }.map { it.index }.toSet(), rig, limits.on(way)) }
            .onFailure { HomeLog.add("NAV", "risks: $it") }.getOrDefault(emptyList())
        return Guide.Route(la, ln, t.totalSeconds.toDouble(), turns, risks)
    }
    private fun node(p: Pair<Double, Double>, n: String) = OsmNodeNamed().apply { name = n; ilon = ((p.second + 180) * 1e6 + 0.5).toInt(); ilat = ((p.first + 90) * 1e6 + 0.5).toInt() }
}
