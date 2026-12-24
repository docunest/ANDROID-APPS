package com.docunest.dock.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Is an unknown YouTube channel big and old enough for the podcasts? Numbers from our server (/api/dock/channels). */
object ChannelCheck {
    val HANDLE = Regex("[\\p{L}\\p{N}_.·-]{2,60}")

    /** AI-made channels took off in 2023: before that a middling channel will do, later only a big one. */
    fun fine(subs: Long, since: Int): Boolean = when {
        since <= 2015 -> subs >= 10_000
        since <= 2022 -> subs >= 50_000
        else -> subs >= 1_000_000
    }

    /** Which of [handles] are fine. Not on the main thread. */
    fun good(context: Context, handles: List<String>): List<String> {
        val api = DockLink.call(context, "api") ?: error("no server address")
        val c = URL(api.getString("url") + "/api/dock/channels").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10_000; c.readTimeout = 30_000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-dock-token", api.getString("token"))
            c.outputStream.use { it.write(JSONObject().put("handles", JSONArray(handles)).toString().toByteArray()) }
            if (c.responseCode != 200) error("HTTP ${c.responseCode} ${c.errorStream?.bufferedReader()?.readText()?.take(100)}")
            return read(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }

    fun read(json: String): List<String> {
        val o = JSONObject(json).getJSONObject("channels")
        return o.keys().asSequence().filter { k -> o.optJSONObject(k)?.let { fine(it.optLong("subs"), it.optInt("since", 9999)) } == true }.toList()
    }
}
