package com.docunest.dock.home.core

import android.content.Context
import android.os.Build
import com.docunest.dock.home.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** MapPal /api/dock calls. Blocking — call off the main thread. */
class Api(context: Context) {
    private val prefs = Prefs(context)
    private val deviceId = idOf(android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID))

    class HttpError(val code: Int, message: String) : IOException(message)

    fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        readTimeoutMs: Int = 40_000,
        onOpen: ((HttpURLConnection) -> Unit)? = null,
    ): JSONObject {
        val base = prefs.serverUrl.trimEnd('/')
        if (base.isBlank()) throw IOException("Server address not set (Settings)")
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = readTimeoutMs
            onOpen?.invoke(conn)
            conn.setRequestProperty("Authorization", "Bearer ${prefs.token}")
            conn.setRequestProperty("Accept", "application/json")
            // Which device this is, so a remote command reaches exactly the one it's for (MapPal lib/dock/devices.ts).
            conn.setRequestProperty("X-Device-Id", deviceId)
            conn.setRequestProperty("X-Device", ascii("${Build.MANUFACTURER} ${Build.MODEL}"))
            conn.setRequestProperty("X-Build", BuildConfig.VERSION_CODE.toString())
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).opt("error")?.toString() }.getOrNull() ?: text.take(200)
                throw HttpError(code, if (code == 401) "Token rejected — check Settings" else "Server $code: $msg")
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** The same after an update or a reinstall; not Android's own number, which stays on the device. */
        fun idOf(androidId: String?): String = java.security.MessageDigest.getInstance("SHA-256").digest("carhome:${androidId.orEmpty()}".toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        /** A header can't hold other letters. */
        fun ascii(s: String) = s.filter { it in ' '..'~' }.trim().take(100)
    }
}
