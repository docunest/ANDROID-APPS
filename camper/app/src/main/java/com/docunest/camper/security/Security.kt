package com.docunest.camper.security

import android.content.Context
import android.util.Log
import com.docunest.camper.Control
import com.docunest.camper.Device
import com.docunest.camper.History
import com.docunest.camper.Option
import com.docunest.camper.Reading
import com.docunest.camper.dictaphone.Dictaphone
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Camera and away mode, as one self-describing device ("security"):
 * - Armed: the mic listens (even with the dictaphone switched off, then nothing is recorded) and [BarkDetector]
 *   raises an alarm on sustained loud noise. The alarm is an event in the history, a reading rules can use, and a
 *   push notification on the phones (MapPal POST /api/camper/alarm).
 * - Camera: which one the camera test page and live calls use (front keeps the wall screen usable).
 * - Live calls ([LiveCall]): commands "live" {session, sdp, camera} and "live_end" from the remote page.
 * - Camera test page on the camper Wi-Fi ([CameraStream], http://<z1>:8080/camera).
 */
class Security(
    private val ctx: Context,
    private val history: History,
    private val dictaphone: Dictaphone?,
    private val remoteUrl: String?,
    private val remoteToken: String?,
) : com.docunest.camper.Plugin {
    companion object { private const val TAG = "camper-security"; private const val ALARM_SHOWN_MS = 15 * 60_000L }

    private val file = File(ctx.filesDir, "security.json")
    private val s: JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    private val io = Executors.newSingleThreadExecutor()
    val detector = BarkDetector()
    val camera = CameraStream(ctx)
    val live = LiveCall(ctx, { rotate }) { st -> onCallState(st) }
    @Volatile private var lastAlarm: BarkDetector.Alarm? = null
    @Volatile private var level = -120.0

    init {
        applySettings()
        dictaphone?.levelListener = { t, db, floor -> onLevel(t, db, floor) }
    }

    private val armed get() = s.optBoolean("armed", false)
    val facing get() = s.optString("camera", "front")
    /** Degrees the picture is turned for viewers: depends on how the Z1 hangs. */
    val rotate get() = s.optString("rotate", "0").toIntOrNull() ?: 0

    private fun applySettings() {
        detector.marginDb = s.optDouble("margin_db", 20.0)
        detector.loudSec = s.optDouble("loud_sec", 2.0)
        detector.windowSec = s.optDouble("window_sec", 10.0)
        detector.reset()
        dictaphone?.listenAlways = armed
        if (armed) dictaphone?.ensureCapturing()
    }

    private fun save() { runCatching { file.writeText(s.toString()) }; applySettings() }

    private fun onLevel(t: Long, db: Double, floor: Double) {
        level = db
        if (!armed || live.active) return
        val a = detector.feed(t, 16, db, floor) ?: return
        lastAlarm = a
        val what = "Loud noise for %.1f s (%.0f dB, room %.0f dB)".format(Locale.US, a.loudSec, a.peakDb, a.floorDb)
        Log.w(TAG, "ALARM: $what")
        history.event("security", "alarm", what, "armed")
        io.execute { postAlarm(a, what) }
    }

    private fun postAlarm(a: BarkDetector.Alarm, text: String) {
        val r = post("/api/camper/alarm", JSONObject().put("t", a.tMs / 1000).put("loudSec", a.loudSec)
            .put("peakDb", a.peakDb).put("floorDb", a.floorDb).put("text", text))
        Log.i(TAG, "alarm sent: $r")
    }

    /** The phone's offer → our answer, posted back to MapPal for the phone to pick up. */
    private fun startCall(session: String, offer: String, cam: String) = io.execute {
        val body = JSONObject().put("session", session)
        try {
            camera.stopAll()
            dictaphone?.paused = true // the call needs the mic
            body.put("sdp", live.answer(session, offer, cam))
        } catch (e: Exception) {
            Log.e(TAG, "call", e); body.put("error", e.message ?: e.toString())
            dictaphone?.paused = false
        }
        Log.i(TAG, "answer posted: ${post("/api/camper/live/answer", body)}")
    }

    /**
     * Camera test page on the camper Wi-Fi: the same live call, answered straight back to the browser
     * (POST /api/live on the Z1, no MapPal). Blocks until the answer is ready.
     */
    fun answerLocal(offer: String, cam: String): Pair<String, String> {
        camera.stopAll()
        dictaphone?.paused = true
        val id = "local-" + System.currentTimeMillis()
        return try { id to live.answer(id, offer, cam, stun = false) }
        catch (e: Exception) { dictaphone?.paused = false; throw e }
    }

    private fun onCallState(st: String) {
        if (st.startsWith("ended")) { dictaphone?.paused = false; dictaphone?.ensureCapturing() }
        history.event("security", "live", st, null)
    }

    /** Commands this device takes besides "set": null = not ours. */
    override fun command(cmd: JSONObject): JSONObject? = when (cmd.optString("action")) {
        "live" -> {
            val session = cmd.optString("session"); val sdp = cmd.optString("sdp")
            if (session.isEmpty() || sdp.isEmpty()) JSONObject().put("ok", false).put("error", "live: session and sdp needed")
            else { startCall(session, sdp, cmd.optString("camera").takeIf { it == "front" || it == "back" } ?: facing); JSONObject().put("ok", true) }
        }
        "live_end" -> { live.end("phone hung up", cmd.optString("session")); JSONObject().put("ok", true) }
        else -> null
    }

    override fun device(): Device {
        val a = lastAlarm
        val recent = a != null && System.currentTimeMillis() - a.tMs < ALARM_SHOWN_MS
        val hhmm = a?.let { SimpleDateFormat("HH:mm", Locale.US).format(Date(it.tMs)) }
        val status = buildString {
            append(if (armed) "Armed: listening for barking" else "Not armed")
            if (live.active) append(" · LIVE (${live.state})")
            if (recent) append(" · ALARM at $hhmm")
            if (armed && dictaphone == null) append(" · no microphone")
        }
        fun write(key: String): (Any) -> Unit = { v -> synchronized(s) { s.put(key, v) }; save() }
        return Device("security", "Camera & away mode", "security", online = true, status = status,
            readings = listOf(
                Reading("alarm", "Alarm (last 15 min)", recent, log = false),
                Reading("last_alarm", "Last alarm", a?.let { "$hhmm · %.1f s loud".format(Locale.US, it.loudSec) }, log = false),
                Reading("noise", "Noise level", if (level > -119) Math.round(level).toInt() else null, "dB", log = false),
                Reading("loud_now", "Loud in last window", "%.1f".format(Locale.US, detector.lastLoudSec).toDouble(), "s", log = false),
                Reading("live", "Live view", live.state, log = false),
            ),
            controls = listOf(
                Control("armed", "Armed (we're away)", Control.Type.TOGGLE, armed, raw = false, write = write("armed")),
                Control("camera", "Camera", Control.Type.CHOICE, facing, raw = false,
                    options = listOf(Option("front", "Front (screen side)"), Option("back", "Back"))) { v ->
                    write("camera")(v); if (live.active) live.switchTo(v.toString())
                },
                Control("rotate", "Turn picture", Control.Type.CHOICE, rotate.toString(), raw = false,
                    options = listOf(Option("0", "0°"), Option("90", "90°"), Option("180", "180°"), Option("270", "270°")), write = write("rotate")),
                Control("margin_db", "Loud = above room by", Control.Type.NUMBER, detector.marginDb, 6.0, 40.0, 1.0, "dB", raw = false, write = write("margin_db")),
                Control("loud_sec", "Alarm after loud for", Control.Type.NUMBER, detector.loudSec, 0.5, 10.0, 0.5, "s", raw = false, write = write("loud_sec")),
                Control("window_sec", "…within", Control.Type.NUMBER, detector.windowSec, 5.0, 60.0, 5.0, "s", raw = false, write = write("window_sec")),
            ),
            note = "Live view and talk: the Live button on the remote page. Camera test on the camper Wi-Fi: http://<Z1>:8080/camera",
        )
    }

    private fun post(path: String, body: JSONObject): String {
        val base = remoteUrl ?: return "no CAMPER_REMOTE_URL"
        return runCatching {
            val c = URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("Content-Type", "application/json")
            remoteToken?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            try {
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                "${c.responseCode}"
            } finally { c.disconnect() }
        }.getOrElse { "failed: ${it.message}" }
    }
}
