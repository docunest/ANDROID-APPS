package com.docunest.dock.home

import com.docunest.dock.home.OfflineRule.Act
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTest {
    private val all = JSONArray(java.io.File("src/main/assets/offline-maps.json").readText()).let { a -> (0 until a.length()).map { a.getJSONArray(it) } }
        .map { OfflineRule.Item(it.getString(0), it.getLong(1), it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)) }
    private fun need(vararg p: Pair<Double, Double>) = OfflineRule.needed(all, p.toList()).map { it.path }.filter { !it.startsWith("road/") }
    private fun roads(vararg p: Pair<Double, Double>) = OfflineRule.needed(all, p.toList()).filter { it.road }.map { it.path.removePrefix("road/").removeSuffix(".rd5") }.toSet()

    @Test fun regionsForAPlace() {
        assertEquals(listOf("spain/andalucia.map"), need(36.73 to -3.96)) // Torrox
        assertEquals(listOf("portugal.map"), need(38.72 to -9.14)) // Lisbon
        assertTrue("spain/cataluna.map" in need(41.39 to 2.17)); assertTrue("spain/madrid.map" in need(40.42 to -3.70))
        assertTrue(need(36.73 to -3.96, 38.72 to -9.14).containsAll(listOf("spain/andalucia.map", "portugal.map")))
        assertEquals(emptyList<String>(), need(54.9 to 23.9)) // Kaunas: no file listed
    }

    @Test fun roadsBetweenTwoPlaces() {
        assertEquals(setOf("W5_N35"), roads(36.73 to -3.96, 37.18 to -3.60)) // Torrox to Granada
        assertEquals(setOf("W5_N35", "W10_N35"), roads(36.73 to -3.96, 37.39 to -5.98)) // Seville
        assertEquals(setOf("W5_N35", "W10_N35", "W5_N40", "W10_N40"), roads(36.73 to -3.96, 42.88 to -8.54)) // Santiago: may go through either
        assertEquals("roads first", true, OfflineRule.needed(all, listOf(36.73 to -3.96)).first().road)
    }

    @Test fun theIphonesDataOnlyAfterAYes() {
        assertEquals(Act.GET, OfflineRule.act(true, true, starlink = true, agreed = false, refused = true))
        assertEquals(Act.ASK, OfflineRule.act(true, true, starlink = false, agreed = false, refused = false))
        assertEquals(Act.GET, OfflineRule.act(true, true, starlink = false, agreed = true, refused = false))
        assertEquals(Act.WAIT, OfflineRule.act(true, true, starlink = false, agreed = false, refused = true))
        assertEquals(Act.WAIT, OfflineRule.act(true, false, starlink = true, agreed = true, refused = false))
        assertEquals(Act.NONE, OfflineRule.act(false, true, starlink = true, agreed = false, refused = false))
    }
}
