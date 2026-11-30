package com.docunest.camper.dictaphone

import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sends speech clips (only speech, never the silent padding) to MapPal's /api/dictaphone/transcribe and
 * merges the answers. Clips wait in pending/ until the server answers, through any outage: offline
 * roads, the free tier's hourly limit, a missing key. A clip the server rejects stays in failed/.
 */
class Uploader(private val d: Dictaphone, private val base: String?, private val token: String?) {
    @Volatile private var running = false
    private val lock = Object()
    @Volatile var lastOk = 0L; private set
    @Volatile var lastError: String? = null; private set
    @Volatile private var nextTry = 0L
    @Volatile private var done = 0

    fun start() {
        running = true
        Thread({ loop() }, "dictaphone-upload").apply { isDaemon = true; start() }
    }

    fun stop() { running = false; wake() }
    fun wake() = synchronized(lock) { lock.notifyAll() }

    fun status(): JSONObject = JSONObject()
        .put("configured", base != null && token != null)
        .put("lastOk", if (lastOk > 0) lastOk else JSONObject.NULL)
        .put("lastError", lastError ?: JSONObject.NULL)
        .put("nextTry", if (nextTry > System.currentTimeMillis()) nextTry else JSONObject.NULL)
        .put("doneSinceStart", done)

    private fun loop() {
        while (running) {
            if (base == null || token == null) lastError = "Transcripts off: add DICTAPHONE_TOKEN (and CAMPER_REMOTE_URL) to camper.env"
            else if (System.currentTimeMillis() >= nextTry) runCatching { drain() }.onFailure { Log.e(Dictaphone.TAG, "upload", it) }
            synchronized(lock) { runCatching { lock.wait(60_000) } }
        }
    }

    private fun drain() {
        val clips = (d.pendingDir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedBy { it.name }
        for (jf in clips) {
            if (!running) return
            val clip = JSONObject(jf.readText())
            val audio = File(d.pendingDir, clip.getString("id") + ".m4a")
            if (!audio.exists()) { jf.delete(); continue }
            val bytes = audio.readBytes()
            val c = URL(base!!.trimEnd('/') + "/api/dictaphone/transcribe").openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 15_000; c.readTimeout = 70_000
                c.setFixedLengthStreamingMode(bytes.size)
                c.setRequestProperty("Authorization", "Bearer $token")
                c.setRequestProperty("Content-Type", "audio/mp4")
                c.setRequestProperty("X-Recorded-At", clip.getString("recordedAt"))
                c.setRequestProperty("X-Duration-Sec", (clip.getLong("durationMs") / 1000.0).toString())
                c.setRequestProperty("X-Clip-Id", clip.getString("id"))
                c.setRequestProperty("X-Language", clip.optString("language", "lt"))
                c.outputStream.use { it.write(bytes) }
                val code = c.responseCode
                val body = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() }.getOrNull() ?: ""
                when {
                    code == 200 -> {
                        d.mergeTranscript(clip, JSONObject(body))
                        audio.delete(); jf.delete()
                        lastOk = System.currentTimeMillis(); lastError = null; done++
                    }
                    code == 503 || code == 429 || code >= 500 -> {
                        val wait = c.getHeaderField("Retry-After")?.toLongOrNull() ?: 900
                        lastError = "server: " + (runCatching { JSONObject(body).optString("error") }.getOrNull() ?: "HTTP $code")
                        nextTry = System.currentTimeMillis() + wait.coerceIn(60, 6 * 3600) * 1000
                        return
                    }
                    code == 401 -> { lastError = "token rejected (DICTAPHONE_TOKEN)"; nextTry = System.currentTimeMillis() + 3600_000; return }
                    else -> {
                        // 400/413: this clip can't be transcribed. Keep it (failed/) so nothing is lost.
                        val why = runCatching { JSONObject(body).optString("error") }.getOrNull() ?: "HTTP $code"
                        d.markClipFailed(clip, why)
                        val failed = File(d.pendingDir.parentFile, "failed").apply { mkdirs() }
                        audio.renameTo(File(failed, audio.name)); jf.renameTo(File(failed, jf.name))
                        lastError = "clip rejected: $why"
                    }
                }
            } catch (e: Exception) {
                lastError = "offline: ${e.message}"
                nextTry = System.currentTimeMillis() + 120_000
                return
            } finally { c.disconnect() }
        }
    }
}
