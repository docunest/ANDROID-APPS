package com.docunest.dock.home

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Owner, 2026-12-29: never a Wi-Fi window unless the Wi-Fi icon is tapped. Nothing in the Wi-Fi code may open one or show a toast. */
class NoWifiPopupTest {
    @Test fun wifiCodeOpensNoWindows() {
        val dir = File("src/main/java/com/docunest/dock/home/core")
        val wifi = dir.listFiles()!!.filter { it.name.matches(Regex("(Wifi|Net|Link|Bt|Cellular|Drop|RootWifi).*\\.kt")) && !it.name.endsWith("Activity.kt") }
        assertTrue("found the Wi-Fi code", wifi.any { it.name == "WifiDoctor.kt" })
        wifi.forEach { f ->
            val s = f.readText()
            listOf("TYPE_APPLICATION_OVERLAY", ".addView(", "Toast.", "IMPORTANCE_HIGH", "startActivity(").forEach { assertFalse("${f.name}: $it", it in s) }
        }
    }
}
