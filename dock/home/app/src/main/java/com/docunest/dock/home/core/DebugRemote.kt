package com.docunest.dock.home.core

import com.docunest.dock.home.BuildConfig
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Remote debugging (owner, 2026-12-20): Claude queues a root shell command or `#screenshot` on
 * MapPal (`/api/dock/debug`, agent token or MapPal login only), Dock fetches it with its dock token,
 * runs it as root and posts the output back. Lets Claude check Waze's window, `am stack list`,
 * `dumpsys` etc. on the real head unit while the car is on, without the owner pressing anything.
 *
 * Polls every 20 s while online; every 3 s for 3 min after a command (an interactive session).
 * Commands not fetched within 10 min expire on the server, so nothing runs hours later.
 */
object DebugRemote {
    @Volatile private var started = false
    @Volatile private var lastCmdAt = 0L

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        Thread({
            Thread.sleep(15_000)
            while (true) {
                val wait = runCatching { pollOnce(app) }.fold(
                    { if (System.currentTimeMillis() - lastCmdAt < 180_000) 3_000L else 20_000L },
                    { 30_000L },
                )
                Thread.sleep(wait)
            }
        }, "debug-remote").apply { isDaemon = true }.start()
    }

    private fun pollOnce(app: Context) {
        val api = Api(app)
        val cmds = api.call("GET", "/api/dock/debug/next", readTimeoutMs = 20_000).optJSONArray("commands") ?: return
        for (i in 0 until cmds.length()) {
            val c = cmds.getJSONObject(i)
            val id = c.getString("id")
            val cmd = c.getString("cmd")
            lastCmdAt = System.currentTimeMillis()
            DebugLog.log("REMOTE", "run: ${cmd.take(300)}")
            val body = JSONObject().put("device", "${Build.MANUFACTURER} ${Build.MODEL} · build ${BuildConfig.VERSION_CODE}")
            runCatching {
                if (cmd.trim() == "#screenshot") screenshot(body) else shell(cmd, body)
            }.onFailure { body.put("ok", false).put("output", "Car home error: ${it.javaClass.simpleName}: ${it.message}") }
            api.call("POST", "/api/dock/debug/$id", body)
            DebugLog.log("REMOTE", "done: ok=${body.optBoolean("ok")} · ${body.optString("output").length} chars${if (body.has("image")) " + image" else ""}")
            lastCmdAt = System.currentTimeMillis()
        }
    }

    /** As root; stdout+stderr and the exit code, even when the command fails. */
    private fun shell(cmd: String, body: JSONObject) {
        val out = Root.output("( $cmd ) 2>&1; echo __RC:\$?")
        if (out == null) { body.put("ok", false).put("output", "root refused (via ${Root.via()})"); return }
        val rc = Regex("__RC:(\\d+)").findAll(out).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
        body.put("ok", rc == 0).put("output", out.replace(Regex("\\r?\\n?__RC:\\d+\\s*$"), "") + "\n[exit $rc]")
    }

    /** The whole screen as a half-size JPEG. */
    private fun screenshot(body: JSONObject) {
        val path = "/data/local/tmp/dock_debug_shot.png"
        val ok = Root.run("screencap -p $path", "chmod 644 $path")
        var bmp: Bitmap? = if (ok) runCatching { BitmapFactory.decodeFile(path) }.getOrNull() else null
        if (bmp == null) {
            // The app may not read /data/local/tmp: take it through the root shell instead.
            val b64 = Root.output("screencap -p | base64 | tr -d '\\n'")
            if (b64 != null) bmp = runCatching { Base64.decode(b64.trim(), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
        }
        runCatching { Root.run("rm -f $path") }
        if (bmp == null) { body.put("ok", false).put("output", "screencap failed (root via ${Root.via()})"); return }
        val small = Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true)
        val jpg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
        body.put("ok", true).put("output", "screen ${bmp.width}×${bmp.height}, jpeg ${jpg.size} bytes")
            .put("image", Base64.encodeToString(jpg, Base64.NO_WRAP))
    }
}
