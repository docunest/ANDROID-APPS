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
 *   maybe/<date>/<time>.*          recordings with only non-family voices (TV): no transcript, deleted
 *                                  after [Settings.maybeDays] days unless "Keep" is tapped
 *   voices.json                    family voice fingerprints (see [VoiceId])
 *   trash/<date>/<time>.*          deleted through the API: purged after 7 days
 *   api-key.txt                    the key the Mac uses to change or delete (shown on the screen)
 *   spool/                         the rolling tape (only the last few minutes)
 */
class Dictaphone(private val ctx: Context, cfg: Config) {
    companion object {
        const val TAG = "dictaphone"
        const val RATE = 16000
        private const val MIN_FREE_MB = 300L
        private const val ENROLL_SPEECH_MS = 15_000L
        private const val ENROLL_MAX_MS = 90_000L
        private const val DAY_MS = 86_400_000L
    }

    data class Settings(val enabled: Boolean = true, val padMinutes: Double = 3.0, val denoise: Boolean = true, val language: String = "lt",
                        val voiceFilter: Boolean = true, val maybeDays: Int = 7) {
        fun json(): JSONObject = JSONObject().put("enabled", enabled).put("padMinutes", padMinutes).put("denoise", denoise).put("language", language)
            .put("voiceFilter", voiceFilter).put("maybeDays", maybeDays)
        companion object {
            fun from(j: JSONObject, base: Settings = Settings()) = Settings(
                enabled = j.optBoolean("enabled", base.enabled),
                padMinutes = j.optDouble("padMinutes", base.padMinutes).coerceIn(0.25, 30.0),
                denoise = j.optBoolean("denoise", base.denoise),
                language = j.optString("language", base.language).takeIf { it in listOf("lt", "en", "es", "pt", "ru") } ?: base.language,
                voiceFilter = j.optBoolean("voiceFilter", base.voiceFilter),
                maybeDays = j.optInt("maybeDays", base.maybeDays).coerceIn(1, 60),
            )
        }
    }

    val root = File(ctx.getExternalFilesDir(null), "dictaphone")
    private val recDir = File(root, "recordings")
    internal val pendingDir = File(root, "pending")
    private val stateFile = File(root, "state.json")
    private val settingsFile = File(root, "settings.json")
    private val maybeDir = File(root, "maybe")
    private val trashDir = File(root, "trash")
    private val keyFile = File(root, "api-key.txt")
    private val voicesFile = File(root, "voices.json")
    val speakers = Speakers(ctx.assets)
    @Volatile var voices: List<Voice> = runCatching {
        JSONArray(voicesFile.readText()).let { a -> (0 until a.length()).map { Voice.from(a.getJSONObject(it)) } }
    }.getOrDefault(emptyList()); private set

    /** Someone reading aloud to add their voice: speech-only samples collected live from the mic. */
    private class Enrollment(val name: String, val started: Long) {
        val pcm = java.io.ByteArrayOutputStream()
        @Volatile var speechMs = 0L
        @Volatile var result: String? = null
    }
    @Volatile private var enrolling: Enrollment? = null
    @Volatile private var lastEnroll: Enrollment? = null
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
    /** Armed mode (security/Security.kt) gets every hop's level; it also keeps the mic open with the dictaphone off. */
    @Volatile var levelListener: ((tMs: Long, levelDb: Double, floorDb: Double) -> Unit)? = null
    /** Listen without recording (armed while the dictaphone is switched off). */
    @Volatile var listenAlways = false
    /** A live call has the mic: capture stops until it is set back to false. */
    @Volatile var paused = false
        set(v) { field = v; if (v) stopCapture() }
    private val wanted get() = (settings.enabled || listenAlways) && !paused

    fun start() {
        listOf(recDir, pendingDir).forEach { it.mkdirs() }
        runCatching { planner.restore(JSONObject(stateFile.readText())) }.onFailure {
            spool.oldest()?.let { planner.cursor = it }
        }
        exec.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { Log.e(TAG, "tick", it); error = "export: ${it.message}" } }, 5, 10, TimeUnit.SECONDS)
        uploader.start()
        if (wanted) startCapture()
    }

    fun stop() {
        stopCapture()
        uploader.stop()
        exec.shutdown()
    }

    /** Called again when the kiosk comes to the front: on Android 11 the mic only opens from the foreground. */
    fun ensureCapturing() { if (wanted && capture?.isAlive != true) startCapture() }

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
            while (running && wanted) {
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
                val record = settings.enabled
                if (record) spool.append(bytes, bytes.size, now)
                enrolling?.let { e ->
                    if (sp && e.result == null) { e.pcm.write(bytes, 0, bytes.size); e.speechMs += hop * 1000L / RATE }
                    if (e.result == null && (e.speechMs >= ENROLL_SPEECH_MS || now - e.started > ENROLL_MAX_MS)) {
                        e.result = "working"; exec.execute { finishEnroll(e) }
                    }
                }
                if (sp && record) {
                    if (speechStart < 0) speechStart = now - 500     // the detector needs ~0.3 s to be sure
                    synchronized(lock) { planner.addSpeech(Span(speechStart, now)) }
                } else speechStart = -1
                speaking = sp; levelDb = enh.vad.levelDb; floorDb = enh.vad.floorDb; gainDb = enh.gainDb
                levelListener?.let { l -> runCatching { l(now, levelDb, floorDb) } }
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

    @Volatile private var lastMicRetry = 0L

    /** Every 10 s: let the planner decide, export finished conversations, drop the rest of the tape. */
    private fun tick() {
        // The mic can be missing for a while (audio service restarting, kiosk not in front yet): try again every minute.
        val now = System.currentTimeMillis()
        if (wanted && capture?.isAlive != true && freeMb() !in 0 until MIN_FREE_MB && now - lastMicRetry > 60_000) {
            lastMicRetry = now
            startCapture()
        }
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
        cleanMaybe()
    }

    private var lastClean = 0L

    /** Other-voice recordings are kept [Settings.maybeDays] days (the screen says so), then deleted. */
    private fun cleanMaybe() {
        val now = System.currentTimeMillis()
        if (now - lastClean < 3600_000L) return
        lastClean = now
        val limit = now - settings.maybeDays * DAY_MS
        trashDir.walkTopDown().filter { it.isFile && now - it.lastModified() > 7 * DAY_MS }.forEach { it.delete() }
        trashDir.listFiles()?.filter { it.isDirectory && it.list()?.isEmpty() == true }?.forEach { it.delete() }
        for (j in maybeDir.walkTopDown().filter { it.isFile && it.name.endsWith(".json") && it.parentFile?.name != "clips" }.toList()) {
            val start = runCatching { JSONObject(j.readText()).getLong("startMs") }.getOrDefault(now)
            if (start >= limit) continue
            val base = j.name.removeSuffix(".json")
            listOf("json", "m4a", "txt").forEach { File(j.parentFile, "$base.$it").delete() }
            val id = "${j.parentFile!!.name.replace("-", "")}-$base-"
            File(maybeDir, "clips").listFiles { f -> f.name.startsWith(id) }?.forEach { it.delete() }
            if (j.parentFile!!.list()?.isEmpty() == true) j.parentFile!!.delete()
            Log.i(TAG, "deleted other-voice recording ${j.parentFile!!.name}/$base (older than ${settings.maybeDays} days)")
        }
    }

    /** Fingerprints of a stretch of the tape (for one clip). */
    private fun fingerprints(from: Long, to: Long): List<FloatArray> = VoiceId.windows(to - from).mapNotNull { w ->
        val buf = java.io.ByteArrayOutputStream()
        spool.read(from + w.start, from + w.end) { b, n -> buf.write(b, 0, n) }
        val b = buf.toByteArray()
        if (b.size < RATE) null else speakers.fingerprint(FloatArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() / 32768f })
    }

    fun startEnroll(name: String): JSONObject {
        val n = Voice.cleanName(name) ?: return status().put("error", "Name: 1–24 letters")
        if (capture?.isAlive != true) return status().put("error", "The microphone is not recording")
        if (!speakers.available) return status().put("error", speakers.error ?: "voice model missing")
        enrolling = Enrollment(n, System.currentTimeMillis())
        return status()
    }

    fun cancelEnroll(): JSONObject { enrolling = null; return status() }

    private fun finishEnroll(e: Enrollment) {
        val b = e.pcm.toByteArray()
        val samples = FloatArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() / 32768f }
        val win = (VoiceId.WINDOW_MS * RATE / 1000).toInt()
        val prints = (0..samples.size - win step win).mapNotNull { a -> speakers.fingerprint(samples.copyOfRange(a, a + win)) }
        e.result = if (prints.size < 3) "Too little speech heard (${e.speechMs / 1000} s). Read the text again, a bit closer."
        else synchronized(lock) {
            val old = voices.firstOrNull { it.name.equals(e.name, ignoreCase = true) }
            // reading again adds to the voice (weighted by seconds), so a profile gets better over time
            val emb = if (old == null) VoiceId.mean(prints) else {
                val k = (old.seconds / 3).toInt().coerceIn(1, 20)
                VoiceId.mean(List(k) { old.embedding } + prints)
            }
            val v = Voice(old?.name ?: e.name, emb, (old?.seconds ?: 0.0) + prints.size * 3.0, System.currentTimeMillis())
            voices = voices.filter { it !== old } + v
            voicesFile.writeText(JSONArray(voices.map { it.json() }).toString())
            Log.i(TAG, "voice ${v.name}: ${prints.size} windows")
            "ok"
        }
        lastEnroll = e
        if (enrolling === e) enrolling = null
    }

    fun removeVoice(name: String): JSONObject = synchronized(lock) {
        voices = voices.filter { it.name != name }
        voicesFile.writeText(JSONArray(voices.map { it.json() }).toString())
        status()
    }

    /** "Keep" on an other-voice recording: back to recordings/ and its speech goes to the transcriber. */
    fun keep(id: String): JSONObject = synchronized(lock) {
        val rel = id.removePrefix("_maybe/")
        val jf = File(maybeDir, "$rel.json")
        if (!jf.exists()) return@synchronized status().put("error", "not found")
        val dst = File(recDir, rel).parentFile!!.apply { mkdirs() }
        val base = File(rel).name
        for (ext in listOf("m4a", "txt")) File(maybeDir, "$rel.$ext").takeIf { it.exists() }?.renameTo(File(dst, "$base.$ext"))
        val meta = JSONObject(jf.readText())
        meta.put("id", rel).put("audio", "$rel.m4a").put("kept", true).put("other", false); meta.remove("expires")
        val clips = meta.getJSONArray("clips")
        for (i in 0 until clips.length()) {
            val c = clips.getJSONObject(i)
            val cid = c.getString("id")
            val a = File(maybeDir, "clips/$cid.m4a"); val j = File(maybeDir, "clips/$cid.json")
            if (a.exists() && j.exists()) {
                a.renameTo(File(pendingDir, "$cid.m4a"))
                File(pendingDir, "$cid.json").writeText(JSONObject(j.readText()).put("recording", rel).toString()); j.delete()
                c.put("status", "pending")
            }
        }
        File(dst, "$base.json").writeText(meta.toString(1)); jf.delete()
        uploader.wake()
        status()
    }

    private val dayFmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFmt get() = SimpleDateFormat("HHmmss", Locale.US)
    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date(ms))

    private fun export(a: Planner.Action.Export) {
        val clips = clipsFor(a.speech, a.from, a.to)
        // Family or other? Only when voices are taught and the filter is on; otherwise everything is family.
        val filter = settings.voiceFilter && voices.isNotEmpty() && speakers.available
        val verdicts = clips.map { c -> if (filter) VoiceId.judge(fingerprints(a.from + c.start, a.from + c.end), voices) else VoiceId.Verdict(true, null, 0.0, 0) }
        val otherOnly = filter && clips.isNotEmpty() && verdicts.none { it.family }
        val dir = File(if (otherOnly) maybeDir else recDir, dayFmt.format(Date(a.from)))
        var base = timeFmt.format(Date(a.from)); var k = 1
        while (File(dir, "$base.m4a").exists()) base = timeFmt.format(Date(a.from)) + "-" + k++
        val m4a = File(dir, "$base.m4a")
        var secs = 0.0
        AacWriter(m4a).use { w -> spool.read(a.from, a.to) { b, n -> w.write(b, n) }; secs = w.seconds }
        if (!m4a.exists()) { Log.w(TAG, "nothing to export ${a.from}..${a.to}"); return }
        val rel = "${dir.name}/$base"
        val speechRel = a.speech.map { Span(it.start - a.from, it.end - a.from) }
        val clipArr = JSONArray()
        val clipsDir = if (otherOnly) File(maybeDir, "clips").apply { mkdirs() } else pendingDir
        for ((i, c) in clips.withIndex()) {
            val id = "${dir.name.replace("-", "")}-$base-$i"
            val v = verdicts[i]
            val status = when { otherOnly -> "other"; v.family -> "pending"; else -> "other" }
            // other voices inside a family conversation: no transcript (their audio stays in the recording)
            if (v.family || otherOnly) {
                AacWriter(File(clipsDir, "$id.m4a")).use { w -> spool.read(a.from + c.start, a.from + c.end) { b, n -> w.write(b, n) } }
                File(clipsDir, "$id.json").writeText(JSONObject().put("id", id).put("recording", rel).put("offsetMs", c.start)
                    .put("durationMs", c.length).put("recordedAt", iso(a.from + c.start)).put("language", settings.language)
                    .put("voice", v.voice ?: JSONObject.NULL).toString())
            }
            clipArr.put(JSONObject().put("id", id).put("offsetSec", c.start / 1000.0).put("durationSec", c.length / 1000.0).put("status", status)
                .put("voice", v.voice ?: JSONObject.NULL).put("voiceScore", if (filter) Math.round(v.score * 100) / 100.0 else JSONObject.NULL))
        }
        val meta = JSONObject()
            .put("id", rel).put("audio", "$rel.m4a").put("start", iso(a.from)).put("end", iso(a.to)).put("startMs", a.from)
            .put("durationSec", secs).put("session", iso(a.session)).put("final", a.final)
            .put("speech", JSONArray(speechRel.map { JSONArray().put(it.start / 1000.0).put(it.end / 1000.0) }))
            .put("speechSec", speechRel.sumOf { it.length } / 1000.0)
            .put("padMinutes", settings.padMinutes).put("enhanced", if (settings.denoise) "hp90+nr+agc+limiter" else "hp90+agc+limiter")
            .put("clips", clipArr).put("transcript", JSONObject().put("source", "ai").put("text", "").put("segments", JSONArray()))
            .put("voices", if (filter) JSONArray(verdicts.mapNotNull { it.voice }.distinct()) else JSONObject.NULL)
        if (otherOnly) meta.put("other", true).put("expires", iso(a.from + settings.maybeDays * DAY_MS))
        meta.put("updatedAt", System.currentTimeMillis())
        synchronized(lock) { File(dir, "$base.json").writeText(meta.toString(1)) }
        lastExport = rel
        Log.i(TAG, "saved ${if (otherOnly) "other-voice " else ""}$rel (${secs.toInt()} s, ${clips.size} clips)")
        uploader.wake()
    }

    /** Transcript of one clip arrived: merge into its recording's .json and rewrite the .txt. */
    internal fun mergeTranscript(clip: JSONObject, result: JSONObject) = synchronized(lock) {
        val rel = clip.getString("recording")
        val jf = File(recDir, "$rel.json")
        if (!jf.exists()) return@synchronized
        val meta = JSONObject(jf.readText())
        val off = clip.getLong("offsetMs") / 1000.0
        val voice = clip.opt("voice").takeIf { it is String }
        val tr = meta.getJSONObject("transcript")
        val all = tr.getJSONArray("segments").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.toMutableList()
        val segs = result.optJSONArray("segments") ?: JSONArray()
        for (i in 0 until segs.length()) segs.getJSONObject(i).let {
            all.add(JSONObject().put("start", off + it.optDouble("start")).put("end", off + it.optDouble("end")).put("text", it.optString("text"))
                .put("voice", voice ?: JSONObject.NULL))
        }
        all.sortBy { it.optDouble("start") }
        if (tr.optString("source", "ai") != "ai") return@synchronized   // a transcript pushed from the Mac wins
        tr.put("segments", JSONArray(all)).put("text", all.joinToString(" ") { it.optString("text") }.trim()).put("model", result.optString("model"))
        meta.put("updatedAt", System.currentTimeMillis())
        val clips = meta.getJSONArray("clips")
        for (i in 0 until clips.length()) clips.getJSONObject(i).let { if (it.optString("id") == clip.getString("id")) it.put("status", "done") }
        jf.writeText(meta.toString(1))
        val startMs = meta.getLong("startMs")
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        File(recDir, "$rel.txt").writeText(all.joinToString("\n") { s ->
            val who = s.opt("voice").takeIf { it is String }?.let { "$it: " } ?: ""
            "[${clock.format(Date(startMs + (s.optDouble("start") * 1000).toLong()))}] $who${s.optString("text")}"
        } + "\n")
    }

    internal fun markClipFailed(clip: JSONObject, why: String) = synchronized(lock) {
        val jf = File(recDir, clip.getString("recording") + ".json")
        if (!jf.exists()) return@synchronized
        val meta = JSONObject(jf.readText())
        val clips = meta.getJSONArray("clips")
        for (i in 0 until clips.length()) clips.getJSONObject(i).let { if (it.optString("id") == clip.getString("id")) it.put("status", "failed").put("error", why) }
        jf.writeText(meta.toString(1))
    }

    // ---------- REST API (Api.kt) ----------

    /** The Mac's key: made once on the Z1, shown on the Dictaphone screen. */
    val apiKey: String by lazy {
        runCatching { keyFile.readText().trim() }.getOrNull()?.takeIf { it.length >= 16 } ?: run {
            val k = java.security.SecureRandom().let { r -> (1..20).map { "abcdefghjkmnpqrstuvwxyz23456789"[r.nextInt(31)] }.joinToString("") }
            root.mkdirs(); keyFile.writeText(k); k
        }
    }

    fun apiKeyOk(k: String?): Boolean = k != null && java.security.MessageDigest.isEqual(k.toByteArray(), apiKey.toByteArray())

    fun find(id: String): Rec? {
        val (date, base) = Rec.split(id) ?: return null
        for ((dir, where) in listOf(recDir to "recordings", maybeDir to "maybe", trashDir to "trash")) {
            val d = File(dir, date)
            if (File(d, "$base.json").exists() || File(d, "$base.m4a").exists()) return Rec(id, d, base, where)
        }
        return null
    }

    private fun readMeta(r: Rec): JSONObject = synchronized(lock) { runCatching { JSONObject(r.json.readText()) }.getOrDefault(JSONObject()) }

    fun metaApi(r: Rec): JSONObject = readMeta(r).put("id", r.id).put("where", r.where)
        .put("audioBytes", r.audio.length()).put("audioUrl", "/api/dictaphone/v1/recordings/${r.id}/audio")
        .put("transcriptUrl", "/api/dictaphone/v1/recordings/${r.id}/transcript")

    /** Newest first. [other]: include | only | exclude other-voice (TV) recordings. Times: ISO or epoch ms. */
    fun listApi(since: String?, until: String?, other: String, limit: Int): JSONArray {
        fun ms(s: String?): Long? = s?.toLongOrNull() ?: s?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
        val a = ms(since) ?: Long.MIN_VALUE; val b = ms(until) ?: Long.MAX_VALUE
        val dirs = buildList {
            if (other != "only") add(recDir to "recordings")
            if (other != "exclude") add(maybeDir to "maybe")
        }
        val out = mutableListOf<JSONObject>()
        for ((dir, where) in dirs) for (d in dir.listFiles() ?: emptyArray()) {
            if (!d.isDirectory || d.name == "clips") continue
            for (f in d.listFiles { x -> x.name.endsWith(".json") } ?: emptyArray()) {
                val r = Rec(Rec.idOf(d.name, f.name.removeSuffix(".json")), d, f.name.removeSuffix(".json"), where)
                val m = readMeta(r)
                val start = m.optLong("startMs")
                if (start < a || start > b) continue
                val clips = m.optJSONArray("clips") ?: JSONArray()
                val st = (0 until clips.length()).map { clips.getJSONObject(it).optString("status") }
                out.add(JSONObject().put("id", r.id).put("where", where).put("start", m.optString("start")).put("startMs", start)
                    .put("end", m.optString("end")).put("durationSec", m.optDouble("durationSec")).put("speechSec", m.optDouble("speechSec"))
                    .put("voices", m.opt("voices") ?: JSONObject.NULL).put("expires", m.opt("expires") ?: JSONObject.NULL)
                    .put("transcript", JSONObject().put("source", m.optJSONObject("transcript")?.optString("source") ?: "ai")
                        .put("chars", m.optJSONObject("transcript")?.optString("text")?.length ?: 0)
                        .put("clips", st.size).put("done", st.count { it == "done" }).put("pending", st.count { it == "pending" }))
                    .put("custom", m.optJSONObject("custom") ?: JSONObject())
                    .put("updatedAt", m.optLong("updatedAt", f.lastModified())).put("audioBytes", r.audio.length()))
            }
        }
        return JSONArray(out.sortedByDescending { it.optLong("startMs") }.take(limit.coerceIn(1, 5000)))
    }

    /** Your own metadata (merged into "custom") and/or a replacement transcript (e.g. from the Mac). */
    fun patch(r: Rec, custom: JSONObject?, transcript: JSONObject?): JSONObject = synchronized(lock) {
        val m = readMeta(r)
        if (custom != null) mergeJson(m.optJSONObject("custom") ?: JSONObject().also { m.put("custom", it) }, custom)
        if (transcript != null) {
            val (segs, source) = parseTranscript(transcript) ?: throw IllegalArgumentException("transcript.segments: [{start, end, text}] in seconds")
            m.put("transcript", JSONObject().put("source", source).put("segments", segs)
                .put("text", (0 until segs.length()).joinToString(" ") { segs.getJSONObject(it).optString("text") }.trim()))
            val clock = SimpleDateFormat("HH:mm:ss", Locale.US); val startMs = m.optLong("startMs")
            r.txt.writeText((0 until segs.length()).joinToString("\n") { i -> val x = segs.getJSONObject(i)
                val who = x.opt("voice").takeIf { it is String }?.let { "$it: " } ?: ""
                "[${clock.format(Date(startMs + (x.optDouble("start") * 1000).toLong()))}] $who${x.optString("text")}" } + "\n")
        }
        m.put("updatedAt", System.currentTimeMillis())
        r.json.writeText(m.toString(1))
        metaApi(r)
    }

    /** To trash (kept 7 days) or, with [hard], gone now. Its waiting clips go too. */
    fun delete(r: Rec, hard: Boolean): JSONObject = synchronized(lock) {
        val prefix = "${r.dir.name.replace("-", "")}-${r.base}-"
        for (dir in listOf(pendingDir, File(maybeDir, "clips"))) dir.listFiles { f -> f.name.startsWith(prefix) }?.forEach { it.delete() }
        val files = listOf(r.json, r.audio, r.txt).filter { it.exists() }
        if (hard || r.where == "trash") files.forEach { it.delete() }
        else {
            val t = File(trashDir, r.dir.name).apply { mkdirs() }
            files.forEach { f -> f.renameTo(File(t, f.name)); File(t, f.name).setLastModified(System.currentTimeMillis()) }
        }
        if (r.dir.list()?.isEmpty() == true) r.dir.delete()
        JSONObject().put("ok", true).put("id", r.id).put("deleted", if (hard || r.where == "trash") "for good" else "to trash (7 days)")
    }

    /** "http://<z1-ip>:8080" for the screen's Mac-access box. */
    fun address(): String = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address }?.hostAddress?.let { "http://$it:8080" }
    }.getOrNull() ?: "http://<z1-ip>:8080"

    fun updateSettings(j: JSONObject): JSONObject {
        val s = Settings.from(j, settings)
        settings = s
        runCatching { root.mkdirs(); settingsFile.writeText(s.json().toString()) }
        if (s.enabled && error?.startsWith("Storage") == true) error = null
        if (wanted) startCapture() else stopCapture()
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
        .put("access", JSONObject().put("url", address()))
        .put("voices", JSONObject()
            .put("model", speakers.error ?: if (voices.isEmpty()) "not loaded yet" else if (speakers.available) "ok" else "missing")
            .put("list", JSONArray(voices.map { JSONObject().put("name", it.name).put("seconds", it.seconds) }))
            .put("enrolling", enrolling?.let { JSONObject().put("name", it.name).put("speechSec", it.speechMs / 1000).put("needSec", ENROLL_SPEECH_MS / 1000)
                .put("leftSec", ((ENROLL_MAX_MS - (System.currentTimeMillis() - it.started)) / 1000).coerceAtLeast(0)) } ?: JSONObject.NULL)
            .put("last", lastEnroll?.let { JSONObject().put("name", it.name).put("result", it.result) } ?: JSONObject.NULL))

    /** Newest recordings first, with the start of their transcript. */
    fun recordings(limit: Int = 40): JSONArray {
        fun list(base: File) = (base.listFiles() ?: emptyArray()).filter { it.isDirectory && it.name != "clips" }.sortedByDescending { it.name }
            .asSequence().flatMap { d -> (d.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedByDescending { it.name }.asSequence() }
            .take(limit).toList()
        val files = (list(recDir).map { it to "" } + list(maybeDir).map { it to "_maybe/" })
            .sortedByDescending { (f, _) -> f.parentFile!!.name + "/" + f.name }.take(limit)
        return JSONArray(files.mapNotNull { (f, prefix) ->
            runCatching {
                val m = JSONObject(synchronized(lock) { f.readText() })
                val clips = m.optJSONArray("clips") ?: JSONArray()
                val st = (0 until clips.length()).map { clips.getJSONObject(it).optString("status") }
                JSONObject().put("id", prefix + m.getString("id")).put("audio", prefix + m.getString("audio")).put("start", m.getString("start"))
                    .put("other", prefix.isNotEmpty()).put("expires", m.opt("expires") ?: JSONObject.NULL).put("voices", m.opt("voices") ?: JSONObject.NULL)
                    .put("durationSec", m.optDouble("durationSec")).put("speechSec", m.optDouble("speechSec"))
                    .put("text", m.getJSONObject("transcript").optString("text"))
                    .put("clips", st.size).put("done", st.count { it == "done" }).put("failed", st.count { it == "failed" })
            }.getOrNull()
        })
    }

    /** A file under recordings/ for the web UI (audio, .txt, .json), or null. */
    fun file(rel: String): File? {
        val base = if (rel.startsWith("_maybe/")) maybeDir else recDir
        val f = File(base, rel.removePrefix("_maybe/")).canonicalFile
        return if (f.path.startsWith(base.canonicalPath + File.separator) && f.isFile) f else null
    }
}
