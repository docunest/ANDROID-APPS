package com.docunest.dock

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
    private const val HOME_ACTIVITY = "${HomeLink.HOME_PACKAGE}/.HomeActivity"
    @Volatile private var lastRunAt = -1L

    fun onIgnition(context: Context, why: String) {
        val app = context.applicationContext
        if (runCatching { app.packageManager.getPackageInfo(HomeLink.HOME_PACKAGE, 0) }.isFailure) return
        val now = SystemClock.elapsedRealtime()
        // Once per power-on (boot, quick-boot and power can all arrive for the same one).
        if (lastRunAt >= 0 && now - lastRunAt < 10 * 60_000L) return
        lastRunAt = now
        Thread({
            AdbShell.init(app)
            // Root (adb as root) comes up some seconds after boot.
            var waited = 0
            while (Root.via().startsWith("none") && waited < 120_000) { Thread.sleep(500); waited += 500 }
            val off = Root.run(ANDROID_MODE)
            // Already in front: starting it again only makes the screen blink.
            val front = Root.output("dumpsys activity activities | grep mResumedActivity").orEmpty().contains(HomeLink.HOME_PACKAGE)
            val home = front || Root.run("am start -n $HOME_ACTIVITY")
            val up = SystemClock.elapsedRealtime() / 1000
            DebugLog.log("APP", "power-on ($why): DVR view off ${if (off) "✓" else "✗"} · Car home ${if (home) "✓" else "✗"} (root after ${waited / 1000} s, $up s after the start)")
            // The camera view can come up late: once more, but only when this was early (each time the picture may go black for a moment).
            if (up < 50) { Thread.sleep((52 - up) * 1000); Root.run(ANDROID_MODE) }
        }, "power-on").start()
    }
}
