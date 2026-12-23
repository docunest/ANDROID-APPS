package com.docunest.dock.home

import android.content.Context
import android.net.Uri
import android.os.Bundle

/**
 * Car home's only line to Dock (v1, com.docunest.dock): its HomeLink provider. Dock measures
 * Wi-Fi and GPS and has root; Car home asks instead of duplicating that. Every call is guarded:
 * if Dock is missing, old or busy, Car home keeps working and shows "unknown".
 */
object DockLink {
    private val uri = Uri.parse("content://com.docunest.dock.homelink")
    @Volatile var lastError: String? = null
        private set

    fun call(context: Context, method: String, arg: String? = null): Bundle? = try {
        // The "unstable" client on purpose: with the plain contentResolver.call Android closes Car home too whenever Dock is
        // closed in the middle of a call, so an update of Dock restarted the whole screen, twice (car, 2026-12-23).
        (context.contentResolver.acquireUnstableContentProviderClient(uri) ?: throw IllegalStateException("Dock isn't there"))
            .use { it.call(method, arg, null) }.also { lastError = null }
    } catch (e: Exception) {
        lastError = "${e.javaClass.simpleName}: ${e.message}"
        null
    }

    /** "visible": Car home is on screen, so Dock keeps its floating mini-map away. */
    fun status(context: Context): Bundle? = call(context, "status", "visible")

    /** One allowlisted root command (see Dock's HomeLink). Returns what it printed, or null. */
    fun root(context: Context, cmd: String): String? {
        val b = call(context, "root", cmd) ?: return null
        HomeLog.add("ROOT", "$cmd → ${if (b.getBoolean("ok")) "ok" else "failed: ${b.getString("out")}"}")
        return if (b.getBoolean("ok")) b.getString("out").orEmpty() else null
    }

    fun log(context: Context, line: String) {
        call(context, "log", line)
    }
}

/** Dock's HomeLink.DVR_COMMAND, the same text: the KSW launcher's DVR button (camera video). */
const val DVR_COMMAND = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":609}'"

/** Dock's HomeLink.MUSIC_COMMAND, the same text: "source = music", so the unit hands Android's sound to the car. */
const val MUSIC_COMMAND = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":604,\"jsonArg\":\"1\"}'"

/** Car home's own short log (newest last), shown on the Wi-Fi/GPS pages and copied to Dock's debug log. */
object HomeLog {
    private val lines = ArrayDeque<String>()
    private val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
    @Volatile var context: Context? = null

    fun add(tag: String, msg: String) {
        val line = "${fmt.format(java.util.Date())} $tag $msg"
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > 200) lines.removeFirst()
        }
        android.util.Log.i("CarHome", "$tag $msg")
        context?.let { c -> Thread { send(c, "$tag $msg", line.substringBefore(' ')) }.start() }
    }

    /** Lines Dock couldn't take yet (Car home starts before Dock after a restart): sent once it answers. */
    private val pending = ArrayDeque<String>()

    private fun send(c: Context, msg: String, at: String) {
        if (DockLink.call(c, "log", msg) == null) {
            synchronized(pending) { pending.addLast("[$at] $msg"); while (pending.size > 300) pending.removeFirst() }
            return
        }
        val late = synchronized(pending) { pending.toList().also { pending.clear() } }
        late.forEach { DockLink.call(c, "log", it) }
    }

    fun tail(n: Int): List<String> = synchronized(lines) { lines.toList().takeLast(n) }
}
