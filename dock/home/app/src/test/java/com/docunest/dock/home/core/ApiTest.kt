package com.docunest.dock.home.core

import org.junit.Assert.*
import org.junit.Test

class ApiTest {
    @Test fun theDeviceIdIsSteadyAndFitsTheServer() {
        val a = Api.idOf("9774d56d682e549c")
        assertEquals(a, Api.idOf("9774d56d682e549c")); assertNotEquals(a, Api.idOf("9774d56d682e549d"))
        assertTrue(Regex("[0-9a-f]{16}").matches(a)); assertFalse("Android's number isn't in it", "9774" in a); assertEquals(16, Api.idOf(null).length)
        assertEquals("QUALCOMM msm8953", Api.ascii("QUALCOMM msm8953\n\u017e"))
    }
}
