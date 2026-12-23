package com.docunest.dock.home.core

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File

/**
 * Taking over from the old Dock app (com.docunest.dock), once: its root key (so the unit doesn't ask "Allow USB debugging?"
 * again), then its settings and files, copied with root. Then Dock is told ([ready], through CoreLink's `ping`) to go to
 * standby, and only when it has, this side starts: two of them would fight over Wi-Fi, GPS and Waze.
 * Dock stays installed as a backup: no answer to `ping` for 3 minutes, and it works again by itself.
 */
object Core {
    private const val DOCK = "com.docunest.dock"
    private val dockLink by lazy { Uri.parse("content://com.docunest.dock.homelink") }
    /** Handed over: Dock may go to standby. */
    @Volatile var ready = false; private set
    /** Everything runs here. */
    @Volatile var started = false; private set
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val waiting = ArrayList<() -> Unit>()
    @Volatile private var running = false

    fun whenStarted(what: () -> Unit) { main.post { if (started) what() else waiting += what } }

    private fun sp(c: Context) = c.getSharedPreferences("core_state", Context.MODE_PRIVATE)
    private fun dockThere(c: Context) = runCatching { c.packageManager.getApplicationInfo(DOCK, 0).enabled }.getOrDefault(false)
    private fun dock(c: Context, method: String): Bundle? = runCatching {
        c.contentResolver.acquireUnstableContentProviderClient(dockLink)?.use { it.call(method, null, null) }
    }.getOrNull()

    /** [start] runs on the main thread, when it's this side's turn. */
    fun takeOver(c: Context, start: () -> Unit) {
        if (running) return
        running = true
        Thread({
            var said = ""
            fun say(s: String) { if (s != said) { said = s; android.util.Log.i("CarHome", "CORE $s") } }
            while (!sp(c).getBoolean("moved", false)) {
                if (!dockThere(c)) { sp(c).edit().putBoolean("moved", true).commit(); break }
                if (move(c, ::say)) {
                    sp(c).edit().putBoolean("moved", true).commit()
                    // Android keeps settings files it has read in memory: a fresh process reads the copied ones.
                    CoreService.start(c); SystemClock.sleep(300)
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
                SystemClock.sleep(5_000)
            }
            ready = true
            // Dock answers "standby: false" while it still works. No answer = it isn't running.
            while (dockThere(c) && dock(c, "standby")?.let { it.containsKey("standby") && !it.getBoolean("standby") } == true) { say("waiting for Dock to step back"); SystemClock.sleep(1_000) }
            main.post { start(); started = true; waiting.forEach { it() }; waiting.clear() }
        }, "core-takeover").start()
    }

    private fun move(c: Context, say: (String) -> Unit): Boolean {
        val h = dock(c, "handover"); val priv = h?.getByteArray("priv"); val pub = h?.getByteArray("pub")
        if (priv == null || pub == null) { say("Dock can't hand over yet (its update comes first)"); return false }
        val dir = File(c.coreFiles, "adb").apply { mkdirs() }
        File(dir, "adbkey").writeBytes(priv); File(dir, "adbkey.x509").writeBytes(pub)
        AdbShell.init(c); AdbShell.warmUp()
        if (Root.via().startsWith("none") && Root.output("id")?.contains("uid=0") != true) { say("no root yet"); return false }
        val ok = Root.output(moveScript("/data/data/$DOCK", c.applicationInfo.dataDir))?.contains("MOVED") == true
        say(if (ok) "Dock's settings and files are here" else "copying Dock's files failed")
        return ok
    }

    /** Dock's X.xml → core_X.xml, files/ → files/core/, owned by this app. The key files are the same ones. */
    internal fun moveScript(from: String, to: String): String =
        "mkdir -p $to/shared_prefs $to/files/core && for f in $from/shared_prefs/*.xml; do n=\$(basename \$f); [ \$n = osmdroid.xml ] || cp \$f $to/shared_prefs/core_\$n; done; " +
            "cp -r $from/files/. $to/files/core/ && o=\$(stat -c %u:%g $to) && chown -R \$o $to/files/core $to/shared_prefs && chmod 660 $to/shared_prefs/core_*.xml && " +
            "restorecon -R $to/files/core $to/shared_prefs; [ -f $to/shared_prefs/core_dock.xml ] && echo MOVED"
}
