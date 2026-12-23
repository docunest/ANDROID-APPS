package com.docunest.dock.home

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TideTest {
    private val beaches by lazy { Tide.parse(File("src/main/assets/beaches.tsv").readText()) }

    @Test fun nearestSeaBeachOrNoneOver50Km() {
        assertTrue(beaches.size > 4500)
        assertTrue(Tide.nearest(beaches, 36.7213, -4.4214)!!.second < 3)      // Málaga
        assertTrue(Tide.nearest(beaches, 37.1366, -8.5377)!!.second < 5)      // Portimão
        assertTrue(Tide.nearest(beaches, 43.3183, -1.9812)!!.second < 3)      // San Sebastián
        assertNotNull(Tide.nearest(beaches, 37.0194, -7.9304))                // Faro
        assertNull(Tide.nearest(beaches, 40.4168, -3.7038)); assertNull(Tide.nearest(beaches, 37.8882, -4.7794))
    }

    /** Cádiz, 2026-12-23, as Open-Meteo gave it; Conil's official table that day: 14:24-ish high, 20:0x low (UTC). */
    private val cadiz = doubleArrayOf(0.80, 0.78, 0.43, -0.18, -0.87, -1.45, -1.80, -1.85, -1.59, -1.08, -0.42, 0.21, 0.64, 0.79, 0.61, 0.10, -0.58, -1.23, -1.67, -1.83, -1.66, -1.20, -0.55, 0.15)

    @Test fun highsAndLows() {
        val s = Tide.series("""{"hourly":{"time":[0,3600],"sea_level_height_msl":[${cadiz.joinToString(",")},null]}}""")!!
        assertEquals(Tide.SHIFT_MS, s.start); assertEquals(24, s.h.size)
        val t = Tide.turns(s)
        assertEquals(listOf(false, true, false), t.map { it.high })
        assertEquals(13.5, t[1].t / 3.6e6, 0.2); assertEquals(0.79, t[1].m, 0.03)
        assertEquals(cadiz[5], Tide.at(s, s.start + 5 * 3_600_000L)!!, 1e-9); assertNull(Tide.at(s, 0))
        assertNull(Tide.series("""{"hourly":{"time":[0],"sea_level_height_msl":[null]}}"""))
    }

    @Test fun wigglesAreNotTides() {
        assertEquals(listOf(true), Tide.turns(Tide.Series(0, doubleArrayOf(0.0, 0.2, 0.4, 0.38, 0.41, 0.2, 0.0))).map { it.high })
    }
}
