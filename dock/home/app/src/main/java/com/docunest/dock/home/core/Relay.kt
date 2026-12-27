package com.docunest.dock.home.core

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import java.util.zip.ZipFile

/**
 * The raw car messages without KSW's delay (owner, 2026-12-27: "read the data before KSW's slow part"). `canrelay` (dock/home/canrelay)
 * runs as root between the controller's port and KSW's service; here its lines are read and given to [CarFeed]. Starting it restarts
 * KSW's service, so only standing with the handbrake on; it gives the port back by itself after its time or when it dies.
 */
object Relay {
    private const val BIN = "/data/local/tmp/canrelay"
    const val LOG = "/data/local/tmp/canrelay.log"
    @Volatile var on = false; private set
    private var started = false

    @Synchronized fun follow() {
        if (started) return
        started = true
        Thread({
            while (true) {
                runCatching {
                    LocalSocket().use { s ->
                        s.connect(LocalSocketAddress("canrelay", LocalSocketAddress.Namespace.ABSTRACT))
                        on = true
                        DebugLog.log("CARAPP", "raw feed: connected")
                        s.inputStream.bufferedReader().forEachLine { CarFeed.raw(it) }
                    }
                }
                if (on) { on = false; DebugLog.log("CARAPP", "raw feed: ended") }
                SystemClock.sleep(3_000)
            }
        }, "can-relay").start()
    }

    /** What to tell the owner: started, or why not. */
    fun start(app: Context, seconds: Int): String {
        CarFeed.moving()?.let { return "not started: $it" }
        if (on) return "already running"
        val apk = app.applicationInfo.sourceDir
        val lib = ZipFile(apk).use { z -> z.entries().asSequence().map { it.name }.firstOrNull { it.endsWith("/libcanrelay.so") } } ?: return "not started: not in this build"
        val out = Root.output("rm -f $BIN; unzip -p '$apk' $lib > $BIN && chmod 700 $BIN && P=\$(pidof com.wits.pms) && T=\$(ls -l /proc/\$P/fd | grep -oE '/dev/tty[A-Za-z]+[0-9]+' | head -1) && [ -n \"\$T\" ] && " +
            "(setsid nohup $BIN -r -t $seconds -u ${app.applicationInfo.uid} -p com.wits.pms \$T > $LOG 2>&1 < /dev/null &) && sleep 2 && echo port \$T && cat $LOG")
        DebugLog.log("CARAPP", "raw relay: ${out?.trim()}")
        return if (out?.contains("port /dev/") == true) "started" else "not started: ${out?.trim()?.take(200) ?: "no root"}"
    }
}
