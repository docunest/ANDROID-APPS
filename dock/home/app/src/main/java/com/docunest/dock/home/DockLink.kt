package com.docunest.dock.home

import android.content.Context
import android.net.Uri
import android.os.Bundle

/**
 * Car home's line to its own background part (core/, a process of its own): root, Wi-Fi and GPS, places, trip, updates, logs.
 * Until that has taken over from the old Dock app (once, core/Core.kt), and should it ever stop, Dock answers the same calls.
 * Every call is guarded: no answer, and Car home keeps working and shows "unknown".
 */
object DockLink {
    private val core = Uri.parse("content://com.docunest.dock.home.core")
    private val dock = Uri.parse("content://com.docunest.dock.homelink")
    @Volatile var lastError: String? = null
        private set
    /** The background part does the work (else: Dock). */
    @Volatile var own = false
        private set
    @Volatile private var askedAt = -10_000L

    private fun ask(context: Context, uri: Uri, method: String, arg: String?): Bundle? =
        // The "unstable" client on purpose: with the plain contentResolver.call Android closes Car home too whenever the other
        // process is closed in the middle of a call, so an update of Dock restarted the whole screen, twice (car, 2026-12-23).
        (context.contentResolver.acquireUnstableContentProviderClient(uri) ?: throw IllegalStateException("not there")).use { it.call(method, arg, null) }

    private fun target(context: Context): Uri {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!own && now - askedAt > 1000) {
            askedAt = now
            own = runCatching { ask(context, core, "ping", null)?.getBoolean("started") }.getOrNull() == true
            if (!own) runCatching { com.docunest.dock.home.core.CoreService.start(context.applicationContext) }
        }
        return if (own) core else dock
    }

    fun call(context: Context, method: String, arg: String? = null): Bundle? {
        val to = target(context)
        return try {
            BootTrace.wait("asking the background part: $method${arg?.let { " " + it.take(70) } ?: ""}") { ask(context, to, method, arg) }.also { lastError = null }
        } catch (e: Exception) {
            if (to == core) own = false
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            null
        }
    }

    /** "visible": Car home is on screen. */
    fun status(context: Context): Bundle? = call(context, "status", "visible")

    /** One allowlisted root command (see core/CoreLink). Returns what it printed, or null. */
    fun root(context: Context, cmd: String): String? {
        val b = call(context, "root", cmd) ?: return null
        HomeLog.add("ROOT", "$cmd → ${if (b.getBoolean("ok")) "ok" else "failed: ${b.getString("out")}"}")
        return if (b.getBoolean("ok")) b.getString("out").orEmpty() else null
    }

    fun log(context: Context, line: String) {
        call(context, "log", line)
    }
}

/** CoreLink.DVR_COMMAND, the same text: the KSW launcher's DVR button (camera video). */
const val DVR_COMMAND = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":609}'"

/** CoreLink.MUSIC_COMMAND, the same text: "source = music", so the unit hands Android's sound to the car. */
const val MUSIC_COMMAND = "service call wits_pms 1 s16 '{\"command\":1,\"subCommand\":604,\"jsonArg\":\"1\"}'"

/** Car home's own short log (newest last), shown on the Wi-Fi/GPS pages and copied to the debug log. */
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

    /** Lines the background part couldn't take yet (it starts a moment later): sent once it answers. */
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
