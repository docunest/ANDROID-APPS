package com.docunest.dock.home.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ClaudeCarTest {
    @Test fun jsonAnswerWithPlaces() {
        val a = ClaudeCar.Answer.parse("""Here: {"say":"Two campsites near Ronda.","places":[{"name":"Camping El Sur","lat":36.72,"lng":-5.17,"note":"open all year"},{"name":"bad","lat":"x"}]}""")
        assertEquals("Two campsites near Ronda.", a.say)
        assertEquals(1, a.places.length())
        assertEquals("Camping El Sur", a.places.getJSONObject(0).getString("name"))
    }

    @Test fun plainTextAnswer() {
        val a = ClaudeCar.Answer.parse("Sorry, I couldn't find anything.")
        assertEquals("Sorry, I couldn't find anything.", a.say)
        assertEquals(0, a.places.length())
    }
}
