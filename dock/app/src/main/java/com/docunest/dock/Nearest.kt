package com.docunest.dock

import kotlin.math.atan2
import kotlin.math.cos

/**
 * "Just show me the nearest fuel" (owner 2026-12-18, driving with no internet): the nearest places of one
 * kind from the offline packs, nearest first, widening the search until something is found (rural Spain /
 * Portugal: 5 → 15 → 40 → 100 km). Pure Kotlin except [find], unit-tested.
 */
object Nearest {
    data class Kind(val id: String, val icon: String, val name: String, val layers: List<String>, val search: String)

    val KINDS = listOf(
        Kind("fuel", "⛽", "Diesel", listOf("fuel"), "gas station"),
        Kind("grocery", "🛒", "Shop", listOf("grocery"), "supermarket"),
        Kind("rest", "☕", "Services", listOf("rest"), "cafe"),
        Kind("camper", "⛺", "Camper", listOf("aire", "dump"), "área de autocaravanas"),
        Kind("toilets", "🚻", "WC", listOf("toilets"), "public toilet"),
        Kind("water", "💧", "Water", listOf("water"), "drinking water"),
        Kind("parking", "🅿️", "Parking", listOf("parking"), "parking"),
    )

    fun kind(id: String?): Kind = KINDS.firstOrNull { it.id == id } ?: KINDS.first()

    val RADII_M = doubleArrayOf(5_000.0, 15_000.0, 40_000.0, 100_000.0)

    /**
     * Ask [query] (radius in metres → places with distM set) with growing radii until at least [want] are found
     * or the last radius was tried. Returns the places (nearest first, at most [want]) and the radius used.
     */
    fun widen(want: Int, query: (Double) -> List<OfflinePois.Poi>): Pair<List<OfflinePois.Poi>, Double> {
        var found: List<OfflinePois.Poi> = emptyList()
        for (r in RADII_M) {
            found = query(r)
            if (found.size >= want) return found.sortedBy { it.distM }.take(want) to r
        }
        return found.sortedBy { it.distM }.take(want) to RADII_M.last()
    }

    /** Offline lookup for [kind] around a point (worker thread). Street-side parking is left out (map only). */
    fun find(ctx: android.content.Context, lat: Double, lng: Double, kind: Kind, want: Int = 6): Pair<List<OfflinePois.Poi>, Double> =
        widen(want) { r ->
            kind.layers.flatMap { OfflinePois.nearest(ctx, lat, lng, it, r, want * 2) }
                .filter { !OfflinePois.streetSide(it) }
                .distinctBy { it.osm }
        }

    /** Compass bearing from one point to another (degrees 0…360, 0 = north). */
    fun bearing(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val x = (lng2 - lng1) * cos(Math.toRadians((lat1 + lat2) / 2))
        val y = lat2 - lat1
        return ((Math.toDegrees(atan2(x, y)) + 360) % 360).toFloat()
    }

    /**
     * Where it is, for a glance while driving. Moving ([heading] known): the arrow is relative to the van
     * (↑ = ahead) plus a word — "↗ 4.2 km · ahead right". Standing: a north-up arrow — "↗ 4.2 km (N-up)".
     */
    fun where(distM: Double, bearing: Float, heading: Float?): String {
        if (heading == null) return "${Near.arrow(bearing)} ${km(distM.toFloat())}"
        val rel = (((bearing - heading) % 360f) + 360f) % 360f
        val word = when {
            rel < 30 || rel >= 330 -> "ahead"
            rel < 70 -> "ahead right"
            rel < 120 -> "right"
            rel < 240 -> "behind"
            rel < 290 -> "left"
            else -> "ahead left"
        }
        return "${Near.arrow(rel)} ${km(distM.toFloat())} · $word"
    }
}
