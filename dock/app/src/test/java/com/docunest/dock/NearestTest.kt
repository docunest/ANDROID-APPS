package com.docunest.dock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nearest places with no internet — real stations on the A-49 (Huelva), 2026-12-18. */
class NearestTest {
    private val van = 37.3360 to -6.7000 // A-49 near Niebla, heading east to Sevilla

    private val stations = listOf(
        Triple("Repsol A-49", 37.3511, -6.5982),
        Triple("Carrefour La Palma", 37.3627, -6.5413),
        Triple("Repsol Chucena", 37.3468, -6.4232),
        Triple("A-49 Pilas", 37.3582, -6.3237),
    )

    private fun query(r: Double) = stations.map { (n, la, lo) ->
        OfflinePois.Poi(n, "fuel", la, lo, n, null, null, OfflinePois.distM(van.first, van.second, la, lo))
    }.filter { it.distM <= r }

    @Test fun widensUntilSomethingIsFound() {
        val (found, r) = Nearest.widen(1, ::query)
        assertEquals("Repsol A-49", found.first().name)
        assertEquals(15_000.0, r, 0.1) // nothing within 5 km, the Repsol ~9 km away
    }

    @Test fun nearestFirstAndCapped() {
        val (found, r) = Nearest.widen(3, ::query)
        assertEquals(listOf("Repsol A-49", "Carrefour La Palma", "Repsol Chucena"), found.map { it.name })
        assertEquals(40_000.0, r, 0.1)
    }

    @Test fun nothingAnywhereReturnsEmptyAfterTheWidestSearch() {
        val (found, r) = Nearest.widen(2) { emptyList() }
        assertTrue(found.isEmpty())
        assertEquals(Nearest.RADII_M.last(), r, 0.1)
    }

    @Test fun directionRelativeToTheVan() {
        val b = Nearest.bearing(van.first, van.second, 37.3511, -6.5982) // ~east-north-east
        assertEquals("↑ 9.2 km · ahead", Nearest.where(9_200.0, b, 80f))
        assertEquals("↓ 9.2 km · behind", Nearest.where(9_200.0, b, 260f))
        assertEquals("→ 1.0 km · right", Nearest.where(1_000.0, 90f, 0f))
        assertEquals("← 500 m · left", Nearest.where(500.0, 270f, 0f))
        assertEquals("→ 9.2 km", Nearest.where(9_200.0, 90f, null)) // standing: north-up
    }

    @Test fun kindsCoverTheDriversEssentials() {
        assertEquals("fuel", Nearest.kind(null).id)
        assertEquals("fuel", Nearest.kind("nonsense").id)
        assertEquals(listOf("aire", "dump"), Nearest.kind("camper").layers)
    }
}

/** Parking colours on the map: green free, orange paid (pack info from tools/poi-packs/build.py). */
class ParkingPriceTest {
    private fun park(info: String?, layer: String = "parking") = OfflinePois.Poi("way/1", layer, 37.0, -6.0, null, null, info, 0.0)

    @org.junit.Test fun freePaidUnknown() {
        org.junit.Assert.assertEquals(false, OfflinePois.paid(park("🆓 free · campers OK")))
        org.junit.Assert.assertEquals(true, OfflinePois.paid(park("💶 paid · multi storey")))
        org.junit.Assert.assertEquals(true, OfflinePois.paid(park("🔒 private, paid")))
        org.junit.Assert.assertEquals(null, OfflinePois.paid(park("surface")))
        org.junit.Assert.assertEquals(null, OfflinePois.paid(park(null)))
        org.junit.Assert.assertEquals(null, OfflinePois.paid(park("🆓 free", layer = "toilets")))
    }
}
