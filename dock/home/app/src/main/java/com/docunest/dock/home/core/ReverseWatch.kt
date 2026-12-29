package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import com.docunest.dock.home.core.car.ReverseBox
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * [ReverseBox] on the unit. Each reverse becomes `files/core/reverse/<ms>.log` with the relay's own log behind it. When the BMW's camera
 * stays while driving, it asks for Android's screen back: KSW's own "show Android" (602), then by way of the BMW's screen (601, 602).
 * Whether the unit listens isn't known yet: the answer is in the file too (tag REVERSE).
 */
object ReverseWatch {
    private val box = ReverseBox()
    private val io = Executors.newSingleThreadScheduledExecutor()
    private var dir: File? = null
    /** The reversing camera is on, as the unit says: don't ask for another screen. */
    @Volatile var cameraOn = false; private set

    fun start(c: Context) {
        dir = File(c.applicationContext.coreFiles, "reverse")
        io.scheduleWithFixedDelay({ runCatching { save() } }, 5, 5, TimeUnit.SECONDS)
    }

    fun message(type: String, data: String) {
        val stuck = synchronized(box) { box.message(SystemClock.elapsedRealtime(), type, data).also { cameraOn = box.camera && !box.stuck } }
        if (type == "11") DebugLog.log("REVERSE", "unit says 11 $data · raw ${if (Relay.on) "on" else "off"}")
        if (stuck) { DebugLog.log("REVERSE", "STUCK: driving, but the camera is still on. Asking for Android"); io.execute { back(1) } }
    }

    private fun back(step: Int) {
        if (!synchronized(box) { box.stuck }) { note("camera off before try $step"); return }
        val cmd = if (step == 1) PowerOn.ANDROID_MODE else PowerOn.ANDROID_MODE.replace("602", "601") + "; sleep 1; " + PowerOn.ANDROID_MODE
        note("try $step ${if (Root.run(cmd)) "sent" else "failed"}")
        if (step < 3) io.schedule({ back(step + 1) }, 6, TimeUnit.SECONDS)
    }

    private fun note(s: String) { synchronized(box) { box.note(SystemClock.elapsedRealtime(), s) }; DebugLog.log("REVERSE", s) }

    private fun save() {
        val text = synchronized(box) { box.done(SystemClock.elapsedRealtime()) } ?: return
        val d = dir ?: return
        if (d.usableSpace.let { it in 1..500_000_000L }) return
        d.mkdirs()
        val f = File(d, "${System.currentTimeMillis()}.log")
        f.writeText(text + "--- relay\n" + (Root.output("tail -n 200 ${Relay.LOG}; true") ?: ""))
        DebugLog.log("REVERSE", "black box: ${f.name}, ${text.length / 1000} KB")
    }
}
