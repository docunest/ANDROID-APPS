package com.docunest.dock.home.core

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import java.util.zip.ZipFile

/**
 * The raw car messages without KSW's delay (owner, 2026-12-27: "read the data before KSW's slow part"). `canrelay` (dock/home/canrelay)
 * runs as root between the controller's port and KSW's service; here its lines are read and given to [CarFeed]. Starting it restarts
 * KSW's service, so only standing with the handbrake on; it gives the port back by itself after its time, when KSW stops reading or
 * when it dies. Proven on the car parked and rolling (2026-12-27: 428 messages/s, clock on pace), so it runs for the whole drive ([auto]).
 */
object Relay {
    private const val EARLY_MS = 90_000L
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

    private var tries = 0
    private var triedAt = 0L
    @Volatile private var starting = false

    /** When a start was last tried (since power-on): KSW's service restarts just after. */
    @Volatile var triedStartAt = 0L; private set
    @Volatile private var launched = false
    private var early = 0

    /**
     * Every second from the car page's worker. Right after power-on at once, unless the car is known to roll (switch "raw.early"); it
     * doesn't wait for the handbrake's message. Later: once the car surely stands. Three starts at most.
     */
    fun auto(app: Context, awake: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (now < EARLY_MS && !on && !starting && !launched && early < 20 && Switches.on("raw.relay") && Switches.on("raw.early") && CarFeed.rolling() == null) {
            // No root yet, or KSW hasn't opened the port: nothing was touched, so again in a second.
            starting = true; early++
            Thread({ try { val r = start(app, 12 * 3600, true); if (r == "started") { tries = 1; triedAt = now }; DebugLog.change("CARAPP", "early raw relay", r) } catch (e: Exception) { DebugLog.change("CARAPP", "early raw relay", "$e") } finally { starting = false } }, "relay-early").start()
            return
        }
        if (!awake || on || starting || tries >= 3 || now < 60_000 || tries > 0 && now - triedAt < 120_000 || !Switches.on("raw.relay") || CarFeed.moving() != null) return
        starting = true; tries++; triedAt = now
        Thread({ try { DebugLog.log("CARAPP", "raw relay for the drive: ${start(app, 12 * 3600)}") } catch (e: Exception) { DebugLog.log("CARAPP", "raw relay: $e") } finally { starting = false } }, "relay-auto").start()
    }

    /** Gives the port back now (the switch was turned off). */
    fun stop() { Root.run("for p in \$(pgrep -x canrelay); do kill \$p; done; true") }

    /** What to tell the owner: started, or why not. */
    fun start(app: Context, seconds: Int, early: Boolean = false): String {
        (if (early) CarFeed.rolling() else CarFeed.moving())?.let { return "not started: $it" }
        if (on) return "already running"
        val apk = app.applicationInfo.sourceDir
        triedStartAt = SystemClock.elapsedRealtime()
        val lib = ZipFile(apk).use { z -> z.entries().asSequence().map { it.name }.firstOrNull { it.endsWith("/libcanrelay.so") } } ?: return "not started: not in this build"
        val out = Root.output("rm -f $BIN; unzip -p '$apk' $lib > $BIN && chmod 700 $BIN && P=\$(pidof com.wits.pms) && T=\$(ls -l /proc/\$P/fd | grep -oE '/dev/tty[A-Za-z]+[0-9]+' | head -1) && [ -n \"\$T\" ] && " +
            "(setsid nohup $BIN -r -t $seconds -u ${app.applicationInfo.uid} -p com.wits.pms \$T > $LOG 2>&1 < /dev/null &) && sleep 2 && echo port \$T && cat $LOG")
        if (!early || out?.contains("port /dev/") == true) DebugLog.log("CARAPP", "raw relay: ${out?.trim()}")
        return if (out?.contains("port /dev/") == true) { launched = true; "started" } else "not started: ${out?.trim()?.take(200) ?: "no root"}"
    }
}
