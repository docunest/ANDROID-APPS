package com.docunest.dock.home

import android.content.Context
import btools.router.Hints
import btools.router.OsmNodeNamed
import btools.router.RoutingContext
import btools.router.RoutingEngine
import java.io.File

/** Driving routes worked out on the unit, without internet (BRouter on OpenStreetMap road data). */
class Road(private val context: Context, private val segments: File) {
    private val profile = File(context.filesDir, "road-profile").apply { mkdirs() }
    @Volatile private var running: RoutingEngine? = null

    init {
        // Again with every version of the app: the profile and its key table belong together.
        for (n in listOf("car-fast.brf", "lookups.dat")) context.assets.open("road/$n").use { i -> File(profile, n).outputStream().use { i.copyTo(it) } }
    }

    fun cancel() { running?.terminate() }

    /** Blocking, seconds on the car. [heading]: where the car points, so the way doesn't begin with a U-turn. */
    fun route(from: Pair<Double, Double>, to: Pair<Double, Double>, heading: Int?): Guide.Route {
        cancel()
        val rc = RoutingContext()
        rc.localFunction = File(profile, "car-fast.brf").path
        rc.memoryclass = 128
        rc.turnInstructionMode = 3
        rc.keyValues = hashMapOf("vmax" to "110", "avoid_unpaved" to "1")
        if (heading != null) { rc.startDirection = heading; rc.forceUseStartDirection = true }
        val e = RoutingEngine(null, null, segments, arrayListOf(node(from, "from"), node(to, "to")), rc)
        e.quite = true; running = e
        e.doRun(0)
        if (running === e) running = null
        val t = e.foundTrack
        if (e.errorMessage != null || t == null || t.nodes.size < 2) throw IllegalStateException(e.errorMessage ?: "no way found")
        return Guide.Route(DoubleArray(t.nodes.size) { t.nodes[it].iLat / 1e6 - 90 }, DoubleArray(t.nodes.size) { t.nodes[it].iLon / 1e6 - 180 }, t.totalSeconds.toDouble(),
            Hints.of(t).map { Guide.Turn(it[0], it[1], it[2]) })
    }
    private fun node(p: Pair<Double, Double>, n: String) = OsmNodeNamed().apply { name = n; ilon = ((p.second + 180) * 1e6 + 0.5).toInt(); ilat = ((p.first + 90) * 1e6 + 0.5).toInt() }
}
