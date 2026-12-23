package com.docunest.dock.home.core

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Only to start early: at power-on Android binds accessibility services ~10 s before it tells apps "boot finished" (measured
 * on the car, 2026-12-22). Listens to nothing, reads nothing on the screen.
 */
class EarlyStart : AccessibilityService() {
    override fun onServiceConnected() {
        if (android.os.SystemClock.elapsedRealtime() < PowerOn.EARLY_MS && Prefs(this).startOnBoot) {
            runCatching { CoreService.start(this) }.onFailure { DebugLog.log("APP", "early start refused: ${it.message}") }
            Core.whenStarted { PowerOn.onIgnition(applicationContext, "early") }
        }
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
