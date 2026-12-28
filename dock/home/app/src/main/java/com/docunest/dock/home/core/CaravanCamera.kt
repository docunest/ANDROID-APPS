package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import com.docunest.dock.home.core.car.CaravanCam
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** [CaravanCam] on the unit: hears the camera come on, asks the picture back as root, and logs what the unit did (tag CARAVAN). */
object CaravanCamera {
    private val cam = CaravanCam()
    private val io = Executors.newSingleThreadScheduledExecutor()
    private fun now() = SystemClock.elapsedRealtime()
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("core_dock", Context.MODE_PRIVATE)

    /** Car home's background part restarted: the 20 minutes go on. After a reboot the time since power-on is smaller, so it doesn't. */
    fun start(c: Context) = io.execute { cam.restore(sp(c).getLong("caravanDvrAt", -1), now()) }

    fun dvrOpened(c: Context) = io.execute {
        cam.dvr(now()); sp(c).edit().putLong("caravanDvrAt", cam.dvrAt).apply()
        DebugLog.log("CARAVAN", "DVR opened: the reversing camera is hidden for 20 min")
    }

    /** The car was switched on: a new session. */
    fun newSession(c: Context) = io.execute { cam.off(); sp(c).edit().remove("caravanDvrAt").apply() }

    fun message(type: String, data: String) {
        if (type != "11" && !data.startsWith("1A")) return
        val t = now()
        io.execute {
            val since = cam.cameraAt
            val back = cam.message(type, data, t)
            if (!cam.armed(t)) return@execute
            DebugLog.log("CARAVAN", "unit says $type $data" + if (since >= 0 && cam.cameraAt < 0) ": camera off after ${t - since} ms" else "")
            if (back == null) return@execute
            ask(back)
            io.schedule({ cam.again(now())?.let { ask(it) } }, 1200, TimeUnit.MILLISECONDS)
        }
    }

    private fun ask(back: CaravanCam.Back) {
        if (!Switches.on("caravan.camera")) return
        val t = now()
        val ok = Root.run(if (back == CaravanCam.Back.DVR) CoreLink.DVR_COMMAND else PowerOn.ANDROID_MODE)
        DebugLog.log("CARAVAN", "camera on → asked for ${if (back == CaravanCam.Back.DVR) "the DVR" else "Android"} ${if (ok) "✓" else "✗"} (${now() - t} ms)")
    }
}
