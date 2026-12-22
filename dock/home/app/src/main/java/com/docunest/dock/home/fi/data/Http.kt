package com.docunest.dock.home.fi.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** [status] 0 = no answer. [message] is for the screen: it never contains the address, which holds the password. */
class HttpError(val status: Int, message: String) : Exception(message)

object Http {
    fun call(url: String, body: String? = null, bearer: String? = null, ms: Int = 25_000): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12_000; c.readTimeout = ms
            c.setRequestProperty("User-Agent", "FI/1.0")
            c.setRequestProperty("Accept", "application/json")
            if (bearer != null) c.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
            val s = c.responseCode
            return s to ((if (s < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } catch (e: IOException) {
            throw HttpError(0, "No answer. Check the internet connection.")
        } finally { c.disconnect() }
    }
}
