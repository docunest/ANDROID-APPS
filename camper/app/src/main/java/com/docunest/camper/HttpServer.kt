package com.docunest.camper

import android.content.res.AssetManager
import android.util.Log
import org.json.JSONObject
import com.docunest.camper.dictaphone.Api
import com.docunest.camper.dictaphone.Dictaphone
import java.io.BufferedInputStream
import java.io.File
import java.io.RandomAccessFile
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Minimal HTTP/1.1 server: the bundled UI (assets/web) plus the JSON API the UI uses.
 *   GET  /api/state  -> controller snapshot
 *   GET  /api/devices -> self-description of every device: readings, controls (ranges/options), actions
 *   POST /api/cmd    -> controller command ({"action":"set"|"act",...} for any device, see Devices.kt)
 *   GET  /api/dictaphone[?list=1]  -> room recorder status (+ newest recordings)
 *   POST /api/dictaphone/settings  -> {"enabled", "padMinutes", "denoise", "language"}
 *   POST /api/dictaphone/voices    -> {"action":"enroll"|"cancel"|"remove", "name"}: family voices
 *   POST /api/dictaphone/keep      -> {"id":"_maybe/<date>/<time>"}: keep an other-voice recording
 *   GET|POST /api/update           -> app version / check for a new release now (Updater.kt)
 *   POST /api/pause                -> hand the Z1 to the hike app (Pause.kt); refused while the diesel heater runs
 *   /api/dictaphone/v1/...         -> REST API for the Mac (dictaphone/Api.kt)
 *   GET  /dictaphone/<date>/<file> -> a recording's .m4a (with Range, for seeking), .txt or .json
 * Serves the Z1's own kiosk (127.0.0.1) and phones on the camper Wi-Fi.
 */
class HttpServer(private val assets: AssetManager, private val controller: Controller,
                 private val dictaphone: Dictaphone? = null,
                 private val security: com.docunest.camper.security.Security? = null, private val port: Int = 8080) {
    private val pool = Executors.newCachedThreadPool()
    private val api = dictaphone?.let { Api(it) }
    private var server: ServerSocket? = null

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        server = ss
        Thread({
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: continue
                pool.execute { handle(c) }
            }
        }, "camper-http").apply { isDaemon = true }.start()
        Log.i(Controller.TAG, "UI on port $port")
    }

    fun stop() {
        runCatching { server?.close() }
        pool.shutdownNow()
    }

    private fun query(rawPath: String, key: String): String? = rawPath.substringAfter("?", "").split("&")
        .firstOrNull { it.substringBefore("=") == key }?.substringAfter("=")?.let { java.net.URLDecoder.decode(it, "UTF-8") }

    private fun handle(c: Socket) = c.use {
        runCatching {
            c.soTimeout = 15000
            val input = BufferedInputStream(c.getInputStream())
            val requestLine = readLine(input) ?: return@runCatching
            val (method, rawPath) = requestLine.split(" ").let { it.getOrElse(0) { "" } to it.getOrElse(1) { "/" } }
            var length = 0
            var range: String? = null
            var auth: String? = null
            while (true) {
                val h = readLine(input) ?: break
                if (h.isEmpty()) break
                if (h.lowercase().startsWith("content-length:")) length = h.substringAfter(":").trim().toIntOrNull() ?: 0
                if (h.lowercase().startsWith("range:")) range = h.substringAfter(":").trim()
                if (h.lowercase().startsWith("authorization:")) auth = h.substringAfter(":").trim()
            }
            length = length.coerceAtMost(8_000_000)
            val body = ByteArray(length).also { var r = 0; while (r < length) { val n = input.read(it, r, length - r); if (n < 0) break; r += n } }
            val path = rawPath.substringBefore("?")
            val out = c.getOutputStream()
            when {
                method == "GET" && path == "/api/state" -> send(out, 200, "application/json", controller.snapshot().toString().toByteArray())
                method == "GET" && path == "/api/devices" -> send(out, 200, "application/json",
                    JSONObject().put("devices", org.json.JSONArray(controller.devices().map { it.json() })).toString(1).toByteArray())
                method == "GET" && path == "/api/ble" -> send(out, 200, "application/json",
                    org.json.JSONArray(controller.heater.heard.values.sortedByDescending { it.optInt("rssi") }).toString(1).toByteArray())
                method == "GET" && path == "/api/ble/scan" -> send(out, 200, "application/json",
                    controller.survey.scan(query(rawPath, "s")?.toIntOrNull() ?: 20).toString(1).toByteArray())
                method == "GET" && path == "/api/ble/gatt" -> {
                    val writes = (query(rawPath, "write") ?: "").split(",").filter { it.contains(":") }.map { w ->
                        java.util.UUID.fromString(w.substringBefore(":")) to w.substringAfter(":").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    }
                    send(out, 200, "application/json", controller.survey.gatt(query(rawPath, "addr") ?: "", query(rawPath, "s")?.toIntOrNull() ?: 10, writes).toString(1).toByteArray())
                }
                // camera test view (camper Wi-Fi only): page, sensor info, MJPEG stream; the stream holds the socket open
                method == "GET" && path == "/camera" -> send(out, 200, "text/html; charset=utf-8", assets.open("web/camera.html").readBytes())
                method == "GET" && path == "/api/camera/info" -> send(out, 200, "application/json",
                    (security?.camera?.info()?.put("selected", security.facing)?.put("rotate", security.rotate)?.put("live", security.live.state) ?: JSONObject().put("error", "camera not running")).toString().toByteArray())
                // the page's video: a WebRTC call answered here (no MapPal); body {sdp, camera} -> {sdp} or {error}
                method == "POST" && path == "/api/live" -> {
                    val r = runCatching {
                        val j = JSONObject(String(body, Charsets.UTF_8))
                        val cam = j.optString("camera").takeIf { it == "front" || it == "back" } ?: security!!.facing
                        val (session, sdp) = security!!.answerLocal(j.getString("sdp"), cam)
                        JSONObject().put("sdp", sdp).put("session", session)
                    }.getOrElse { JSONObject().put("error", it.message ?: it.toString()) }
                    send(out, 200, "application/json", r.toString().toByteArray())
                }
                method == "POST" && path == "/api/live/end" -> {
                    val session = runCatching { JSONObject(String(body, Charsets.UTF_8)).optString("session") }.getOrNull()
                    if (!session.isNullOrEmpty()) security?.live?.end("test page closed", session)
                    send(out, 200, "application/json", "{\"ok\":true}".toByteArray())
                }
                // photo fallback: the newest JPEG after ?after=<ms>; the page asks again only after showing it
                method == "GET" && path == "/api/camera/frame" -> {
                    val cam = security?.camera
                    val f = if (cam == null || security.live.active) null
                        else cam.frame(query(rawPath, "cam") ?: security.facing, query(rawPath, "after")?.toLongOrNull() ?: 0)
                    if (f == null) send(out, 503, "text/plain", "camera busy (live call) or not running".toByteArray())
                    else {
                        out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.first.size}\r\nX-Frame-Time: ${f.second}\r\n" +
                            "Access-Control-Expose-Headers: X-Frame-Time\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
                        out.write(f.first); out.flush()
                    }
                }
                method == "GET" && path == "/api/saved" -> send(out, 200, "application/json", controller.saved().toByteArray())
                method == "POST" && path == "/api/cmd" -> {
                    // 127.0.0.1 = the wall screen itself, anything else = a phone on the camper Wi-Fi
                    Log.i(Controller.TAG, "command from ${c.inetAddress.hostAddress}")
                    val r = runCatching { controller.command(JSONObject(String(body, Charsets.UTF_8))) }
                        .getOrElse { JSONObject().put("ok", false).put("error", it.message ?: it.toString()) }
                    send(out, 200, "application/json", r.toString().toByteArray())
                }
                path.startsWith("/api/dictaphone/v1/") || path == "/api/dictaphone/v1" -> {
                    val r = dictaphone?.let { api?.handle(method, rawPath, auth, body) } ?: Api.Resp(503, body = "{\"error\":\"dictaphone not running\"}".toByteArray())
                    if (method != "GET") Log.i(Controller.TAG, "dictaphone api $method $path from ${c.inetAddress.hostAddress}: ${r.code}")
                    if (r.file != null) sendFile(out, r.file, range) else send(out, r.code, r.type, r.body)
                }
                path == "/api/update" -> {
                    if (method == "POST") Updater.checkSoon()
                    send(out, 200, "application/json", Updater.json().toString().toByteArray())
                }
                method == "POST" && path == "/api/pause" -> {
                    val h = controller.heater   // its last status says nothing once the link is gone
                    val r = if (!h.connected && query(rawPath, "force") != "1") "Can't reach the diesel heater: check that it is off, then POST /api/pause?force=1"
                        else Pause.start(controller.appContext, h.connected && h.status?.running == true)
                    send(out, 200, "application/json", (if (r == null) JSONObject().put("ok", true) else JSONObject().put("ok", false).put("error", r)).toString().toByteArray())
                }
                method == "GET" && path == "/api/dictaphone" -> send(out, 200, "application/json", (dictaphone?.let {
                    val st = if (rawPath.contains("list=1")) it.status().put("recordings", it.recordings()) else it.status()
                    // the Mac key only to the wall screen itself, never to other devices on the network
                    if (c.inetAddress.isLoopbackAddress) st.getJSONObject("access").put("key", it.apiKey)
                    st } ?: JSONObject().put("error", "dictaphone not running")).toString().toByteArray())
                method == "POST" && path == "/api/dictaphone/settings" -> {
                    val r = dictaphone?.let { d -> runCatching { d.updateSettings(JSONObject(String(body, Charsets.UTF_8))) }
                        .getOrElse { JSONObject().put("error", it.message) } } ?: JSONObject().put("error", "dictaphone not running")
                    Log.i(Controller.TAG, "dictaphone settings from ${c.inetAddress.hostAddress}")
                    send(out, 200, "application/json", r.toString().toByteArray())
                }
                method == "POST" && (path == "/api/dictaphone/voices" || path == "/api/dictaphone/keep") -> {
                    val r = dictaphone?.let { d -> runCatching {
                        val j = JSONObject(String(body, Charsets.UTF_8))
                        if (path.endsWith("/keep")) d.keep(j.getString("id"))
                        else when (j.optString("action")) {
                            "enroll" -> d.startEnroll(j.optString("name"))
                            "cancel" -> d.cancelEnroll()
                            "remove" -> d.removeVoice(j.optString("name"))
                            else -> JSONObject().put("error", "unknown action")
                        }
                    }.getOrElse { JSONObject().put("error", it.message) } } ?: JSONObject().put("error", "dictaphone not running")
                    send(out, 200, "application/json", r.toString().toByteArray())
                }
                method == "GET" && path.startsWith("/dictaphone/") -> {
                    val f = dictaphone?.file(java.net.URLDecoder.decode(path.removePrefix("/dictaphone/"), "UTF-8"))
                    if (f == null) send(out, 404, "text/plain", "not found".toByteArray()) else sendFile(out, f, range)
                }
                method == "GET" -> {
                    val name = if (path == "/" || path.isEmpty()) "index.html" else path.trimStart('/')
                    if (name.contains("..")) return@runCatching send(out, 404, "text/plain", "not found".toByteArray())
                    val bytes = runCatching { assets.open("web/$name").use { it.readBytes() } }.getOrNull()
                    if (bytes == null) send(out, 404, "text/plain", "not found".toByteArray())
                    else send(out, 200, mime(name), bytes)
                }
                else -> send(out, 405, "text/plain", "method not allowed".toByteArray())
            }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val x = input.read()
            if (x < 0) return if (b.size() == 0) null else b.toString("UTF-8")
            if (x == '\n'.code) return b.toString("UTF-8").trimEnd('\r')
            b.write(x)
            if (b.size() > 8192) return null
        }
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val reason = mapOf(200 to "OK", 400 to "Bad Request", 401 to "Unauthorized", 404 to "Not Found", 405 to "Method Not Allowed", 503 to "Service Unavailable")[code] ?: "Error"
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(body)
        out.flush()
    }

    /** Streams a file; honours "Range: bytes=a-b" so the browser's audio player can seek. */
    private fun sendFile(out: OutputStream, f: File, range: String?) {
        val size = f.length()
        var a = 0L; var b = size - 1; var partial = false
        Regex("bytes=(\\d*)-(\\d*)").find(range ?: "")?.let { m ->
            val (x, y) = m.destructured
            if (x.isNotEmpty()) { a = x.toLong(); if (y.isNotEmpty()) b = minOf(y.toLong(), size - 1) }
            else if (y.isNotEmpty()) a = maxOf(0, size - y.toLong())
            partial = a in 0..b
        }
        if (!partial) { a = 0; b = size - 1 }
        val type = when (f.extension) { "m4a" -> "audio/mp4"; "txt" -> "text/plain; charset=utf-8"; "json" -> "application/json"; else -> "application/octet-stream" }
        out.write(((if (partial) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $a-$b/$size\r\n" else "HTTP/1.1 200 OK\r\n") +
            "Content-Type: $type\r\nContent-Length: ${b - a + 1}\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
        RandomAccessFile(f, "r").use { r ->
            r.seek(a)
            val buf = ByteArray(64 * 1024)
            var left = b - a + 1
            while (left > 0) {
                val n = r.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n <= 0) break
                out.write(buf, 0, n); left -= n
            }
        }
        out.flush()
    }

    private fun mime(name: String) = when (name.substringAfterLast('.')) {
        "html" -> "text/html; charset=utf-8"
        "js" -> "application/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }
}
