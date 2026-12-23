package com.docunest.dock.home.core

import org.junit.Assert.*
import org.junit.Test

class CarApiTest {
    private fun cmd(n: Int, arg: String? = null) = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":$n" + (arg?.let { ",\"jsonArg\":\"$it\"" } ?: "") + "}'"
    private fun set(k: String, v: String) = "service call wits_pms 12 s16 $k i32 $v"

    @Test fun testsButNeverTheDangerousOnes() {
        for (n in listOf(100, 109, 113, 117, 121, 601, 602, 605, 609, 610)) assertTrue("$n", CarApi.allowed(cmd(n)))
        for (n in listOf(118, 124, 125, 200, 201, 202, 300, 603, 611, 613, 699, 700, 801, 1001)) assertFalse("$n", CarApi.allowed(cmd(n)))
        for (n in 0..14) assertTrue(CarApi.allowed(cmd(604, "$n")))
        assertFalse(CarApi.allowed(cmd(604, "15"))); assertFalse(CarApi.allowed(cmd(699, "1"))); assertFalse(CarApi.allowed(cmd(604)))
        assertTrue(CarApi.allowed(cmd(612, "0,128"))); assertTrue(CarApi.allowed(set("CarAuxIndex1", "12")))
        for (k in listOf("Protocol", "CarDisplay", "CCC_IDrive", "Default_PowerBoot", "Backlight_auto_set")) assertFalse(k, CarApi.allowed(set(k, "1")))
        assertFalse(CarApi.allowed(set("CarAuxIndex1", "1; reboot"))); assertFalse(CarApi.allowed(cmd(602) + "; reboot"))
        assertFalse(CarApi.allowed(cmd(602).replace("\"command\":1", "\"command\":9")))
        assertTrue(CoreLink.rootAllowed(cmd(602)))
    }
}
