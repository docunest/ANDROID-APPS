package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock

/**
 * Ignition on: the car starts in Car home, not in the DVR camera view (owner, 2026-12-21: "for weeks
 * straight to DVR"). The KSW unit switches its screen to the camera video in hardware (wits_pms
 * command 1/609, OPEN_CVBSDVR); 1/602 (ANDROID_MODE) gives the screen back to Android, as the DVR
 * view's own back button does (tested on the car). Then Car home comes to the front.
 */
object PowerOn {
    const val ANDROID_MODE = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":602}'"
    private const val HOME_ACTIVITY = "${CoreLink.HOME_PACKAGE}/.HomeActivity"
    /** The unit's own launcher: it may come up after an early start and cover Car home. */
    private const val KSW = "com.wits.ksw/"
    /** Up to this long after power-on, [EarlyStart]'s start counts as the power-on itself. */
    const val EARLY_MS = 90_000L
    @Volatile private var lastRunAt = -1L

    fun onIgnition(context: Context, why: String) {
        val app = context.applicationContext
        if (runCatching { app.packageManager.getPackageInfo(CoreLink.HOME_PACKAGE, 0) }.isFailure) return
        val now = SystemClock.elapsedRealtime()
        // Once per power-on (boot, quick-boot and power can all arrive for the same one).
        if (lastRunAt >= 0 && now - lastRunAt < 10 * 60_000L) {
            // Started early, and now Android says "boot finished": the KSW launcher may have come up over Car home since.
            if (now < EARLY_MS) Thread({
                val top = Root.output("dumpsys activity activities | grep mResumedActivity").orEmpty()
                val covered = top.contains(KSW)
                if (covered) Root.run("am start -n $HOME_ACTIVITY")
                DebugLog.log("APP", "power-on ($why), ${now / 1000} s: ${if (covered) "KSW launcher was in front → Car home" else "nothing to do"}")
            }, "power-on-2").start()
            return
        }
        lastRunAt = now
        CaravanCamera.newSession(app)
        Thread({
            AdbShell.init(app)
            // Root (adb as root) comes up some seconds after boot.
            var waited = 0
            while (Root.via().startsWith("none") && waited < 120_000) { Thread.sleep(500); waited += 500 }
            // In reverse already: the camera's picture is wanted now.
            val off = ReverseWatch.cameraOn || Root.run(ANDROID_MODE)
            // Already in front: starting it again only makes the screen blink.
            val front = Root.output("dumpsys activity activities | grep mResumedActivity").orEmpty().contains(CoreLink.HOME_PACKAGE)
            val home = front || Root.run("am start -n $HOME_ACTIVITY")
            val up = SystemClock.elapsedRealtime() / 1000
            DebugLog.log("APP", "power-on ($why): DVR view off ${if (off) "✓" else "✗"} · Car home ${if (home) "✓" else "✗"} (root after ${waited / 1000} s, $up s after the start)")
            // The camera view can come up late: once more, but only when this was early (each time the picture may go black for a moment).
            if (up < 50) { Thread.sleep((52 - up) * 1000); if (!ReverseWatch.cameraOn) Root.run(ANDROID_MODE) }
        }, "power-on").start()
    }
}
