package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import com.docunest.dock.home.core.car.ReverseCount

/** [ReverseCount] on the unit, for the test "reverse" ([Tests]). Runs the raw data for the test only, whatever its switch says. */
object ReverseTest {
    @Volatile private var count: ReverseCount? = null
    private fun now() = SystemClock.elapsedRealtime()

    fun start(c: Context): String {
        val r = Relay.start(c, 15 * 60)
        if (r != "started" && !Relay.on) return r
        count = ReverseCount()
        return r
    }

    fun message(type: String, data: String) {
        val t = count ?: return
        synchronized(t) { if (type == "A1" && data.startsWith("1D")) t.raw(now()) else t.message(type, data, now()) }
        if (type == "11") DebugLog.log("REVERSE", "$type $data · ${t.good} good, ${t.skipped} not counted, raw went on for up to ${t.worstStop} ms")
    }

    /** What to show now; null = the test isn't running. */
    fun say(): String? = count?.let { t -> synchronized(t) { t.tick(now()); t.say(now()) } }
    val over get() = count?.over ?: true

    /** The verdict. The port goes back to KSW unless the raw data is wanted anyway and the camera behaved. */
    fun end(): String {
        val t = count ?: return ""
        val s = if (t.over) t.say(now()) else "stopped at ${t.good}: not enough to say"
        count = null
        if (t.stuckAt >= 0 || !Switches.on("raw.relay")) Relay.stop()
        DebugLog.log("REVERSE", s)
        return s
    }
}
