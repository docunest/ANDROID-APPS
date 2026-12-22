package com.docunest.dock.home

import com.docunest.dock.home.OfflineRule.Act
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTest {
    private val all = JSONArray(java.io.File("src/main/assets/offline-maps.json").readText()).let { a -> (0 until a.length()).map { a.getJSONArray(it) } }
        .map { OfflineRule.Item(it.getString(0), it.getLong(1), it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)) }
    private fun need(vararg p: Pair<Double, Double>) = OfflineRule.needed(all, p.toList()).map { it.path }

    @Test fun regionsForAPlace() {
        assertEquals(listOf("spain/andalucia.map"), need(36.73 to -3.96)) // Torrox
        assertEquals(listOf("portugal.map"), need(38.72 to -9.14)) // Lisbon
        assertTrue("spain/cataluna.map" in need(41.39 to 2.17)); assertTrue("spain/madrid.map" in need(40.42 to -3.70))
        assertTrue(need(36.73 to -3.96, 38.72 to -9.14).containsAll(listOf("spain/andalucia.map", "portugal.map")))
        assertEquals(emptyList<String>(), need(54.9 to 23.9)) // Kaunas: no file listed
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
