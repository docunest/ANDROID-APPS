package com.docunest.dock.home.core

import com.docunest.dock.home.Explore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ClaudeStreamTest {
    private fun use(id: String, name: String, input: String) = """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"$id","name":"$name","input":$input}]}}"""
    private fun reply(id: String, text: String, error: Boolean = false) = JSONObject().put("type", "user").put("message", JSONObject().put("content", org.json.JSONArray().put(JSONObject().put("type", "tool_result").put("tool_use_id", id).put("content", text).put("is_error", error)))).toString()
    private fun place(name: String, more: String = "") = """{"name":"$name","lat":36.75,"lng":-3.87,"category":"shopping","kind":"grocery","country":"ES","opening_hours":"Mo-Sa 09:00-21:30; Su,PH off","summary":"s"$more}"""

    @Test fun aPlaceCountsOnceSavedAndRefusedOnesDont() {
        val s = ClaudeStream()
        assertNull(s.line(use("t1", "mcp__mappal__explore_push", """{"places":[${place("Lidl")},${place("Bad")},${place("Gone", ""","closed_for_good":true""")}]}""")))
        assertEquals("Saving 3 places to Explore", s.activity)
        assertEquals(0, s.found().length())
        s.line(reply("t1", """{"text":"Saved 1 places","saved":1,"refused":[{"index":1,"name":"Bad","why":"x"}]}"""))
        assertEquals(1, s.found().length())
        assertEquals("Lidl", s.found().getJSONObject(0).getString("title"))
        assertEquals("shopping", s.found().getJSONObject(0).getString("tab"))
    }

    @Test fun plainReplyErrorsAndSecondSave() {
        val s = ClaudeStream()
        s.line(use("a", "mcp__mappal__explore_push", """{"places":[${place("A")},${place("B")}]}"""))
        s.line(reply("a", "Saved 1 places, 1 with opening hours.\nREFUSED #0 A: opening_hours"))
        assertEquals("B", s.found().getJSONObject(0).getString("title"))
        s.line(use("b", "mcp__mappal__explore_push", """{"places":[${place("C")}]}""")); s.line(reply("b", "timeout", true))
        s.line(use("c", "mcp__mappal__explore_push", """{"places":[${place("B")}]}""")); s.line(reply("c", "Saved 1 places"))
        assertEquals(1, s.found().length()); assertEquals(2, s.saves)
    }

    @Test fun whatItIsDoingAndTheEnd() {
        val s = ClaudeStream()
        s.line(use("w", "WebSearch", """{"query":"Lidl Nerja horario"}""")); assertEquals("Searching: Lidl Nerja horario", s.activity)
        s.line(use("f", "WebFetch", """{"url":"https://www.aldi.es/x"}""")); assertEquals("Reading aldi.es", s.activity)
        s.line("""{"type":"system","subtype":"api_retry"}"""); assertEquals("Weak signal, trying again", s.activity)
        assertNull(s.line("half a li")); assertNotNull(s.line("""{"type":"result","result":"{}"}"""))
    }

    @Test fun openingHoursInWords() {
        val at = Calendar.getInstance(TimeZone.getTimeZone("Europe/Madrid")).apply { set(2026, 11, 28, 12, 0, 0) } // a Monday
        val o = JSONObject(Explore.openWords("""{"state":"thinking","found":[{"id":"1","cc":"es","hours":"Mo-Sa 09:00-21:30; Su,PH off"},{"id":"2","cc":"es"},{"id":"3","cc":"es","hours":"24/7","exceptions":[{"date":"2026-12-28","hours":"off"}]}]}""", 60_000L) { at }).getJSONArray("found")
        assertEquals("Open · closes 21:30", o.getJSONObject(0).getString("open")); assertEquals("open", o.getJSONObject(0).getString("state"))
        assertEquals("unknown", o.getJSONObject(1).getString("state")); assertEquals("closed", o.getJSONObject(2).getString("state"))
    }
}
