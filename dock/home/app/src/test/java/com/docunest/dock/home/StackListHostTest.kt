package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Test

class StackListHostTest {
    @Test fun screenHostLines() {
        val t = StackList.parseHost("2309|com.waze|fullscreen|0,0,693,459|true|47|1|com.waze.MainActivity\n2308|com.docunest.dock.home|fullscreen|0,0,1920,720|true|46|0|\nbad line\n")
        assertEquals(2, t.size)
        assertEquals("com.waze", t[0].pkg); assertEquals(1, t[0].displayId); assertEquals(47, t[0].stackId); assertEquals("fullscreen", t[0].mode); assertEquals(693, t[0].r)
        assertEquals("com.waze.MainActivity", t[0].top)
    }
}
