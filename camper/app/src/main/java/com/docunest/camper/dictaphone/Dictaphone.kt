package com.docunest.camper.dictaphone

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.StatFs
import android.util.Log
import com.docunest.camper.Config
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Room dictaphone on the Z1: listens all the time, keeps [Settings.padMinutes] before and after
 * every bit of speech (the rest is dropped), saves each conversation as .m4a with a transcript.
 *
 * Files (adb pull /sdcard/Android/data/com.docunest.camper/files/dictaphone):
 *   recordings/<date>/<time>.m4a   the audio (cleaned up, see [Enhancer]); never deleted by the app
 *   recordings/<date>/<time>.json  times, speech spans, transcript segments (source "ai")
 *   recordings/<date>/<time>.txt   readable transcript with clock times
 *   pending/                       speech clips waiting for the transcriber (kept until it answers)
 *   spool/                         the rolling tape (only the last few minutes)
 */
class Dictaphone(private val ctx: Context, cfg: Config) {
    companion object {
        const val TAG = "dictaphone"
        const val RATE = 16000
        private const val MIN_FREE_MB = 300L
    }

    data class Settings(val enabled: Boolean = true, val padMinutes: Double = 3.0, val denoise: Boolean = true, val language: String = "lt") {
        fun json(): JSONObject = JSONObject().put("enabled", enabled).put("padMinutes", padMinutes).put("denoise", denoise).put("language", language)
        companion object {
            fun from(j: JSONObject, base: Settings = Settings()) = Settings(
                enabled = j.optBoolean("enabled", base.enabled),
                padMinutes = j.optDouble("padMinutes", base.padMinutes).coerceIn(0.25, 30.0),
                denoise = j.optBoolean("denoise", base.denoise),
                language = j.optString("language", base.language).takeIf { it in listOf("lt", "en", "es", "pt", "ru") } ?: base.language,
            )
        }
    }

    val root = File(ctx.getExternalFilesDir(null), "dictaphone")
    private val recDir = File(root, "recordings")
    internal val pendingDir = File(root, "pending")
    private val stateFile = File(root, "state.json")
    private val settingsFile = File(root, "settings.json")
    private val spool = Spool(File(root, "spool"))
    internal val lock = Object()

    @Volatile var settings: Settings = runCatching { Settings.from(JSONObject(settingsFile.readText())) }.getOrDefault(Settings()); private set
    private val planner = Planner((settings.padMinutes * 60_000).toLong(), System.currentTimeMillis())
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "dictaphone-export").apply { isDaemon = true } }
    val uploader = Uploader(this, cfg["DICTAPHONE_URL"] ?: cfg["CAMPER_REMOTE_URL"], cfg["DICTAPHONE_TOKEN"])

    @Volatile private var capture: Thread? = null
    @Volatile private var running = false
    @Volatile var error: String? = null; private set
    @Volatile private var speaking = false
    @Volatile private var levelDb = -120.0
    @Volatile private var floorDb = -120.0
    @Volatile private var gainDb = 0.0
    @Volatile private var mic = ""
    @Volatile private var lastExport: String? = null

    fun start() {
        listOf(recDir, pendingDir).forEach { it.mkdirs() }
        runCatching { planner.restore(JSONObject(stateFile.readText())) }.onFailure {
            spool.oldest()?.let { planner.cursor = it }
        }
        exec.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { Log.e(TAG, "tick", it); error = "export: ${it.message}" } }, 5, 10, TimeUnit.SECONDS)
        uploader.start()
        if (settings.enabled) startCapture()
    }

    fun stop() {
        stopCapture()
        uploader.stop()
        exec.shutdown()
    }

    /** Called again when the kiosk comes to the front: on Android 11 the mic only opens from the foreground. */
    fun ensureCapturing() { if (settings.enabled && capture?.isAlive != true) startCapture() }

    private fun startCapture() {
        if (capture?.isAlive == true) return
        running = true
        capture = Thread({ runCatching { captureLoop() }.onFailure { Log.e(TAG, "capture", it); error = "microphone: ${it.message}" }; speaking = false },
            "dictaphone-mic").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    private fun stopCapture() {
        running = false
        capture?.join(2000)
        capture = null
        spool.close()
        speaking = false
    }

    @SuppressLint("MissingPermission")
    private fun captureLoop() {
        if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            error = "No microphone permission. Tap Allow on the screen, or: adb shell pm grant com.docunest.camper android.permission.RECORD_AUDIO"
            return
        }
        // Both Z1 microphones if the phone offers them (averaged: less room noise), else one.
        var rec: AudioRecord? = null
        var channels = 2
        for ((src, ch) in listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION to 2, MediaRecorder.AudioSource.VOICE_RECOGNITION to 1, MediaRecorder.AudioSource.MIC to 1)) {
            val mask = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(RATE, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val r = runCatching { AudioRecord(src, RATE, mask, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2 * ch)) }.getOrNull()
            if (r?.state == AudioRecord.STATE_INITIALIZED) {
                rec = r; channels = ch
                mic = (if (src == MediaRecorder.AudioSource.MIC) "mic" else "voice") + if (ch == 2) ", 2 mics" else ", 1 mic"
                break
            }
            r?.release()
        }
        if (rec == null) { error = "Microphone could not be opened"; return }
        val enh = Enhancer(RATE, denoise = settings.denoise)
        val hop = Enhancer.HOP
        val raw = ShortArray(hop * channels)
        val mono = ShortArray(hop)
        val out = ShortArray(hop)
        val bytes = ByteArray(hop * 2)
        var speechStart = -1L
        var silentSince = System.currentTimeMillis()
        var lastSave = 0L
        rec.startRecording()
        error = null
        Log.i(TAG, "recording ($mic)")
        try {
            while (running && settings.enabled) {
                var got = 0
                while (got < raw.size) {
                    val n = rec.read(raw, got, raw.size - got)
                    if (n < 0) throw IllegalStateException("read error $n")
                    got += n
                }
                val now = System.currentTimeMillis()
                var peak = 0
                for (i in 0 until hop) {
                    val v = if (channels == 2) (raw[2 * i] + raw[2 * i + 1]) / 2 else raw[i].toInt()
                    mono[i] = v.toShort(); peak = maxOf(peak, abs(v))
                }
                if (peak > 0) silentSince = now
                else if (now - silentSince > 15_000) error = "Microphone gives pure silence (Android blocks it in the background?). Open the camper screen once."
                enh.denoise = settings.denoise
                val sp = enh.process(mono, out)
                for (i in 0 until hop) { bytes[2 * i] = out[i].toInt().toByte(); bytes[2 * i + 1] = (out[i].toInt() shr 8).toByte() }
                spool.append(bytes, bytes.size, now)
                if (sp) {
                    if (speechStart < 0) speechStart = now - 500     // the detector needs ~0.3 s to be sure
                    synchronized(lock) { planner.addSpeech(Span(speechStart, now)) }
                } else speechStart = -1
                speaking = sp; levelDb = enh.vad.levelDb; floorDb = enh.vad.floorDb; gainDb = enh.gainDb
                if (now - lastSave > 5000) { lastSave = now; saveState() }
            }
        } finally {
            runCatching { rec.stop() }; rec.release()
            spool.close()
            saveState()
            Log.i(TAG, "recording stopped")
        }
    }

    private fun saveState() = synchronized(lock) { runCatching { stateFile.writeText(planner.json().toString()) } }

    private fun freeMb() = runCatching { StatFs(root.path).availableBytes / 1_000_000 }.getOrDefault(-1L)

    /** Every 10 s: let the planner decide, export finished conversations, drop the rest of the tape. */
    private fun tick() {
        if (freeMb() in 0 until MIN_FREE_MB && running) {
            error = "Storage almost full (${freeMb()} MB free): recording paused. Copy recordings off the Z1."
            stopCapture()
        }
        val actions = synchronized(lock) {
            planner.padMs = (settings.padMinutes * 60_000).toLong()
            planner.step(System.currentTimeMillis(), speaking)
        }
        for (a in actions) when (a) {
            is Planner.Action.Discard -> spool.deleteBefore(a.until)
            is Planner.Action.Export -> {
                runCatching { export(a) }.onFailure { Log.e(TAG, "export", it); error = "export: ${it.message}" }
                spool.deleteBefore(a.to)
            }
        }
        if (actions.isNotEmpty()) saveState()
    }

    private val dayFmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFmt get() = SimpleDateFormat("HHmmss", Locale.US)
    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date(ms))

    private fun export(a: Planner.Action.Export) {
        val dir = File(recDir, dayFmt.format(Date(a.from)))
        var base = timeFmt.format(Date(a.from)); var k = 1
        while (File(dir, "$base.m4a").exists()) base = timeFmt.format(Date(a.from)) + "-" + k++
        val m4a = File(dir, "$base.m4a")
        var secs = 0.0
        AacWriter(m4a).use { w -> spool.read(a.from, a.to) { b, n -> w.write(b, n) }; secs = w.seconds }
        if (!m4a.exists()) { Log.w(TAG, "nothing to export ${a.from}..${a.to}"); return }
        val rel = "${dir.name}/$base"
        val speechRel = a.speech.map { Span(it.start - a.from, it.end - a.from) }
        val clips = clipsFor(a.speech, a.from, a.to)
        val clipArr = JSONArray()
        for ((i, c) in clips.withIndex()) {
            val id = "${dir.name.replace("-", "")}-$base-$i"
            AacWriter(File(pendingDir, "$id.m4a")).use { w -> spool.read(a.from + c.start, a.from + c.end) { b, n -> w.write(b, n) } }
            File(pendingDir, "$id.json").writeText(JSONObject().put("id", id).put("recording", rel).put("offsetMs", c.start)
                .put("durationMs", c.length).put("recordedAt", iso(a.from + c.start)).put("language", settings.language).toString())
            clipArr.put(JSONObject().put("id", id).put("offsetSec", c.start / 1000.0).put("durationSec", c.length / 1000.0).put("status", "pending"))
        }
        val meta = JSONObject()
            .put("id", rel).put("audio", "$rel.m4a").put("start", iso(a.from)).put("end", iso(a.to)).put("startMs", a.from)
            .put("durationSec", secs).put("session", iso(a.session)).put("final", a.final)
            .put("speech", JSONArray(speechRel.map { JSONArray().put(it.start / 1000.0).put(it.end / 1000.0) }))
            .put("speechSec", speechRel.sumOf { it.length } / 1000.0)
            .put("padMinutes", settings.padMinutes).put("enhanced", if (settings.denoise) "hp90+nr+agc+limiter" else "hp90+agc+limiter")
            .put("clips", clipArr).put("transcript", JSONObject().put("source", "ai").put("text", "").put("segments", JSONArray()))
        synchronized(lock) { File(dir, "$base.json").writeText(meta.toString(1)) }
        lastExport = rel
        Log.i(TAG, "saved $rel (${secs.toInt()} s, ${clips.size} clips)")
        uploader.wake()
    }

    /** Transcript of one clip arrived: merge into its recording's .json and rewrite the .txt. */
    internal fun mergeTranscript(clip: JSONObject, result: JSONObject) = synchronized(lock) {
        val rel = clip.getString("recording")
        val jf = File(recDir, "$rel.json")
        if (!jf.exists()) return@synchronized
        val meta = JSONObject(jf.readText())
        val off = clip.getLong("offsetMs") / 1000.0
        val tr = meta.getJSONObject("transcript")
        val all = tr.getJSONArray("segments").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.toMutableList()
        val segs = result.optJSONArray("segments") ?: JSONArray()
        for (i in 0 until segs.length()) segs.getJSONObject(i).let {
            all.add(JSONObject().put("start", off + it.optDouble("start")).put("end", off + it.optDouble("end")).put("text", it.optString("text")))
        }
        all.sortBy { it.optDouble("start") }
        tr.put("segments", JSONArray(all)).put("text", all.joinToString(" ") { it.optString("text") }.trim()).put("model", result.optString("model"))
        val clips = meta.getJSONArray("clips")
        for (i in 0 until clips.length()) clips.getJSONObject(i).let { if (it.optString("id") == clip.getString("id")) it.put("status", "done") }
        jf.writeText(meta.toString(1))
        val startMs = meta.getLong("startMs")
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        File(recDir, "$rel.txt").writeText(all.joinToString("\n") { "[${clock.format(Date(startMs + (it.optDouble("start") * 1000).toLong()))}] ${it.optString("text")}" } + "\n")
    }

    internal fun markClipFailed(clip: JSONObject, why: String) = synchronized(lock) {
        val jf = File(recDir, clip.getString("recording") + ".json")
        if (!jf.exists()) return@synchronized
        val meta = JSONObject(jf.readText())
        val clips = meta.getJSONArray("clips")
        for (i in 0 until clips.length()) clips.getJSONObject(i).let { if (it.optString("id") == clip.getString("id")) it.put("status", "failed").put("error", why) }
        jf.writeText(meta.toString(1))
    }

    fun updateSettings(j: JSONObject): JSONObject {
        val s = Settings.from(j, settings)
        settings = s
        runCatching { root.mkdirs(); settingsFile.writeText(s.json().toString()) }
        if (s.enabled) { if (error?.startsWith("Storage") == true) error = null; startCapture() } else stopCapture()
        return status()
    }

    fun status(): JSONObject = JSONObject()
        .put("settings", settings.json())
        .put("recording", capture?.isAlive == true)
        .put("speaking", speaking)
        .put("levelDb", levelDb.toInt()).put("floorDb", floorDb.toInt()).put("gainDb", gainDb.toInt())
        .put("mic", mic)
        .put("error", error ?: JSONObject.NULL)
        .put("tapeSec", spool.seconds())
        .put("freeMb", freeMb())
        .put("pendingClips", (pendingDir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).size)
        .put("lastSaved", lastExport ?: JSONObject.NULL)
        .put("transcriber", uploader.status())

    /** Newest recordings first, with the start of their transcript. */
    fun recordings(limit: Int = 40): JSONArray {
        val files = (recDir.listFiles() ?: emptyArray()).filter { it.isDirectory }.sortedByDescending { it.name }
            .asSequence().flatMap { d -> (d.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedByDescending { it.name }.asSequence() }
            .take(limit).toList()
        return JSONArray(files.mapNotNull { f ->
            runCatching {
                val m = JSONObject(synchronized(lock) { f.readText() })
                val clips = m.optJSONArray("clips") ?: JSONArray()
                val st = (0 until clips.length()).map { clips.getJSONObject(it).optString("status") }
                JSONObject().put("id", m.getString("id")).put("audio", m.getString("audio")).put("start", m.getString("start"))
                    .put("durationSec", m.optDouble("durationSec")).put("speechSec", m.optDouble("speechSec"))
                    .put("text", m.getJSONObject("transcript").optString("text"))
                    .put("clips", st.size).put("done", st.count { it == "done" }).put("failed", st.count { it == "failed" })
            }.getOrNull()
        })
    }

    /** A file under recordings/ for the web UI (audio, .txt, .json), or null. */
    fun file(rel: String): File? {
        val f = File(recDir, rel).canonicalFile
        return if (f.path.startsWith(recDir.canonicalPath + File.separator) && f.isFile) f else null
    }
}
