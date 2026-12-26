package com.docunest.camper

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Remote log: the app's own logcat (filtered by [LogFilter]), crashes and why Android ended earlier runs go to
 * MapPal `/api/camper/logs` every minute, so problems can be looked into without a cable. Android lets an app read
 * its own lines without a permission, including those of a run that crashed. Lines wait on the phone while the
 * internet is down (newest [MAX] kept). Nothing said in the room is ever logged. Off without CAMPER_REMOTE_*.
 */
class LogShip(ctx: Context, private val base: String, private val token: String, secrets: Collection<String>) {
    companion object {
        private const val TAG = "camper-log"
        private const val MAX = 5000
        private const val BATCH = 500
    }

    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("logship", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "log-pending.jsonl")
    private val filter = LogFilter(secrets)
    private val pending = ArrayDeque<JSONObject>()
    private var seq = 0L
    @Volatile private var readTo = sp.getLong("readTo", 0L)
    @Volatile private var running = false
    @Volatile private var logcat: Process? = null
    private var sender: Thread? = null

    fun start() {
        running = true
        synchronized(pending) {
            runCatching { file.readLines().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.takeLast(MAX).forEach { pending.add(it) } }
            seq = pending.lastOrNull()?.optLong("seq") ?: 0L
        }
        Thread({ readLoop() }, "camper-log-read").apply { isDaemon = true }.start()
        sender = Thread({ sendLoop() }, "camper-log-send").apply { isDaemon = true; start() }
        Log.i(TAG, "app ${BuildConfig.VERSION_NAME} started · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}")
        runCatching { logExits() }
    }

    fun stop() { running = false; logcat?.destroy(); sender?.interrupt() }

    /** Why earlier runs ended (crash, low memory, not responding …), each reported once. */
    private fun logExits() {
        if (Build.VERSION.SDK_INT < 30) return
        val from = sp.getLong("exitsTo", 0L)
        val exits = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
            .filter { it.timestamp > from }.sortedBy { it.timestamp }
        for (e in exits) Log.w(TAG, "earlier run ended ${java.util.Date(e.timestamp)}: reason ${e.reason}, ${e.description ?: "no description"}, memory ${e.pss / 1024} MB")
        exits.lastOrNull()?.let { sp.edit().putLong("exitsTo", it.timestamp).apply() }
    }

    private fun add(l: LogLine) = synchronized(pending) {
        // time-based, so numbers stay unique even after the app's data is wiped
        seq = maxOf(seq + 1, System.currentTimeMillis() * 1000)
        val o = JSONObject().put("seq", seq).put("at", l.at).put("level", l.level).put("tag", l.tag.take(40)).put("msg", l.msg)
        pending.add(o)
        if (pending.size > MAX + MAX / 10) { while (pending.size > MAX) pending.removeFirst(); rewrite() }
        else runCatching { file.appendText("$o\n") }
    }

    private fun rewrite() {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(pending.joinToString("") { "$it\n" })
            tmp.renameTo(file)
        }
    }

    private fun readLoop() {
        while (running) {
            runCatching {
                // a saved time ahead of the clock (the clock was corrected) would skip everything: start over
                if (readTo > System.currentTimeMillis() + 60_000) readTo = 0
                val from = readTo
                val cmd = mutableListOf("logcat", "-v", "threadtime", "-v", "epoch")
                if (from > 0) cmd += listOf("-T", "${from / 1000}.${(from % 1000).toString().padStart(3, '0')}")
                val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                logcat = p
                p.inputStream.bufferedReader().useLines { lines ->
                    for (raw in lines) {
                        if (!running) break
                        val (at, kept) = filter.accept(raw) ?: continue
                        if (at <= from) continue
                        readTo = at
                        kept.forEach { add(it) }
                    }
                }
                p.destroy()
            }
            if (running) runCatching { Thread.sleep(10_000) }
        }
    }

    private fun sendLoop() {
        var pause = 15_000L
        while (running) {
            try { Thread.sleep(pause) } catch (_: InterruptedException) { return }
            pause = try { if (send()) 2_000L else 60_000L } catch (_: Exception) { (pause * 2).coerceIn(60_000L, 600_000L) }
        }
    }

    /** Sends one batch; true if more is waiting. */
    private fun send(): Boolean {
        sp.edit().putLong("readTo", readTo).apply()
        val batch = synchronized(pending) { pending.take(BATCH) }
        if (batch.isEmpty()) return false
        val body = JSONObject().put("version", BuildConfig.VERSION_NAME).put("lines", JSONArray(batch))
        val c = URL(base.trimEnd('/') + "/api/camper/logs").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 15_000; c.readTimeout = 30_000; c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
        } finally { c.disconnect() }
        val lastSent = batch.last().getLong("seq")
        return synchronized(pending) {
            while (pending.isNotEmpty() && pending.first().getLong("seq") <= lastSent) pending.removeFirst()
            rewrite()
            pending.isNotEmpty()
        }
    }
}
