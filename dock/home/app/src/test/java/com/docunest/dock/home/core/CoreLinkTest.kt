package com.docunest.dock.home.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Car home may run only these root commands through Dock — and nothing chained onto them. */
class HomeLinkTest {
    @Test fun allowsWhatCarHomeNeeds() {
        listOf(
            "settings put global enable_freeform_support 1",
            "settings put global force_resizable_activities 1",
            "settings put global hidden_api_policy 1",
            "pm grant com.docunest.dock.home android.permission.ACCESS_FINE_LOCATION",
            "appops set com.docunest.dock.home SYSTEM_ALERT_WINDOW allow",
            "dumpsys activity activities",
            "am stack list",
            "am start --windowingMode 5 -n com.waze/com.waze.FreeMapAppActivity",
            "am start -n com.waze/com.waze.FreeMapAppActivity",
            "am task resize 12 144 16 1320 704",
            "am stack move-task 12 3 true",
            "am start --display 7 -n com.waze/com.waze.FreeMapAppActivity",
            "am display move-stack 25 7",
            "wm set-fix-to-user-rotation -d 7 enabled",
            "wm set-user-rotation lock -d 7 0",
            CoreLink.DVR_COMMAND,
            "input -d 7 tap 100 200",
            "input -d 7 swipe 1 2 3 4 300",
            "am force-stop com.waze",
            "ime enable com.docunest.dock.home/.keyboard.DockKeyboard",
            "ime set com.docunest.dock.home/.keyboard.DockKeyboard",
            "dumpsys media.audio_flinger",
            // Exactly the text Car home sends (its MUSIC_COMMAND).
            "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":604,\"jsonArg\":\"1\"}'",
        ).forEach { assertTrue(it, CoreLink.rootAllowed(it)) }
    }

    @Test fun refusesAnythingElse() {
        listOf(
            "settings put global enable_freeform_support 1; rm -rf /sdcard",
            "settings put global enable_freeform_support 1 && reboot",
            "pm grant com.evil android.permission.ACCESS_FINE_LOCATION",
            "pm uninstall com.docunest.dock.home.core",
            "am start -n com.waze/com.waze.Main \$(reboot)",
            "am start -n com.waze/com.waze.Main`id`",
            "am task resize 12 1 2 3 4\nreboot",
            "reboot",
            "input -d 7 text hello",
            "am force-stop com.docunest.dock.home.core",
            "ime enable com.evil/.Keylogger",
            "ime set a/b; reboot",
            "am display move-stack 25 7; reboot",
            "wm set-fix-to-user-rotation -d 7 enabled; reboot",
            "wm size 100x100",
            CoreLink.DVR_COMMAND + "; reboot",
            CoreLink.MUSIC_COMMAND + "; reboot",
            "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":604,\"jsonArg\":\"15\"}'",
            "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":201}'",
            "wm set-user-rotation lock -d 0 1 && reboot",
            "",
        ).forEach { assertFalse(it, CoreLink.rootAllowed(it)) }
    }
}
