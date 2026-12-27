package com.docunest.dock.home.core

import android.content.Context
import android.media.MediaRecorder
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Claude on the unit (owner, 2026-12-26: "click a button, say my prompt, pass all the context to Claude CLI, show the result").
 * Claude Code 2.1.112 runs in Termux with the owner's Claude login (the last version that runs on Android). One Claude process
 * stays open ([BRIDGE], started 1 min after power-on like FindPenguins): starting it takes ~12 s on this CPU, an answer ~1–3 s.
 * Prompts go in through a pipe ([DIR]/in), answers come back as JSON lines ([DIR]/out). Lean: no file or shell tools, only the
 * MapPal connector (if [MCP] is there) and web search. Voice: recorded here, written out by MapPal (Whisper), then asked.
 */
object ClaudeCar {
    const val DIR = "/data/local/tmp/claude"
    private const val TX = "/data/data/com.termux/files"
    private const val MCP = "$TX/home/car-mcp.json"
    const val MAX_LISTEN_MS = 20_000L

    // What the panel shows: idle · listening · hearing (writing out the words) · thinking · done · error
    @Volatile var state = "idle"; private set
    @Volatile var heard = ""; private set
    @Volatile var say = ""; private set
    @Volatile var places = JSONArray(); private set
    @Volatile var error = ""; private set
    @Volatile var since = 0L; private set
    @Volatile var tookMs = 0L; private set
    /** Places saved so far, what it's doing now, is it an index run. */
    @Volatile private var stream = ClaudeStream()
    @Volatile private var index = false
    @Volatile private var savedBefore = 0
    val saves get() = savedBefore + stream.saves
    private var context = JSONObject()
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    fun json(): String = JSONObject().put("state", state).put("heard", heard).put("say", say).put("places", places).put("error", error)
        .put("secs", if (since > 0) (SystemClock.elapsedRealtime() - since) / 1000 else 0).put("tookMs", tookMs).put("ready", talkedAt > 0).put("warming", warming)
        .put("index", index).put("activity", stream.activity).put("found", stream.found()).toString()

    private fun set(s: String) { state = s; since = SystemClock.elapsedRealtime() }

    // ---------- The Claude process ----------
    private fun termuxUid(c: Context) = runCatching { c.packageManager.getApplicationInfo("com.termux", 0).uid }.getOrNull()

    fun installed(c: Context) = termuxUid(c) != null && Root.output("[ -x $TX/usr/bin/claude ] && echo y; true")?.trim() == "y"

    @Volatile private var up = false
    private val version by lazy { Integer.toHexString((SYSTEM + BRIDGE).hashCode()) }

    /**
     * How many run, and with which start files. By its start script: Claude renames its own process, so looking for its options
     * found none and every ask started one more (three were running, 2026-12-27). Null = root didn't answer: unknown, not "none".
     * "[c]laude": the pattern doesn't match the shell that runs pgrep.
     */
    private fun count(): Pair<Int, String>? = Root.output("echo \"\$(pgrep -f '[c]laude/bridge.sh' | wc -l) \$(cat $DIR/version 2>/dev/null)\"")?.trim()?.split(' ')
        ?.let { p -> p[0].toIntOrNull()?.let { it to p.getOrElse(1) { "" } } }

    /** Ends every Claude this app started (its script and the script's child), nothing else of Termux. */
    private fun stopAll() { up = false; talkedAt = 0; Root.run("for p in \$(pgrep -f '[c]laude/bridge.sh'); do k=\$(pgrep -P \$p); kill \$p \$k; done; sleep 0.5; true") }

    /** Starts the resident Claude (detached, as Termux's user), unless exactly one with today's start files runs. Background thread. */
    @Synchronized fun start(c: Context): Boolean {
        val n = (1..4).firstNotNullOfOrNull { count() ?: run { Thread.sleep(1_000); null } }
            ?: return false.also { DebugLog.log("CLAUDE", "not started: root didn't answer, so it isn't known whether one runs") }
        if (n.first == 1 && n.second == version) { up = true; return true }
        val uid = termuxUid(c) ?: return false.also { DebugLog.log("CLAUDE", "Termux isn't installed") }
        if (n.first > 0) { DebugLog.log("CLAUDE", "${n.first} running${if (n.second != version) " with old start files" else ""}: ended first"); stopAll() }
        Root.run("mkdir -p $DIR", "chmod 777 $DIR", "rm -f $DIR/in", "mkfifo $DIR/in", "chmod 666 $DIR/in", ": > $DIR/out", "chmod 666 $DIR/out")
        // Old copies may belong to root (written by hand, 2026-12-27): the app couldn't overwrite them, and Claude never started.
        Root.run("rm -f $DIR/system.txt $DIR/bridge.sh $DIR/version")
        runCatching { File("$DIR/system.txt").writeText(SYSTEM); File("$DIR/bridge.sh").writeText(BRIDGE); File("$DIR/version").writeText(version) }
            .onFailure { return false.also { _ -> DebugLog.log("CLAUDE", "couldn't write its start files: ${it.message}") } }
        // Claude runs as Termux's user: it must be able to read them (the app writes them private, 2026-12-27).
        Root.run("chmod 644 $DIR/system.txt $DIR/bridge.sh $DIR/version")
        val env = "HOME=$TX/home PREFIX=$TX/usr PATH=$TX/usr/bin TMPDIR=$TX/usr/tmp LANG=en_US.UTF-8 LD_PRELOAD=$TX/usr/lib/libtermux-exec.so DISABLE_AUTOUPDATER=1"
        val ok = Root.run("trap '' HUP; (setsid su $uid /system/bin/env -i $env $TX/usr/bin/bash $DIR/bridge.sh </dev/null >/dev/null 2>&1 &); sleep 0.3")
        // Really up? (Before, "started" was logged while bash couldn't even read its script.)
        up = ok && (1..10).any { Thread.sleep(500); (count()?.first ?: 0) > 0 }
        DebugLog.log("CLAUDE", "resident Claude ${if (up) "started" else "couldn't start" + (Root.output("tail -c 300 $DIR/err; true")?.trim()?.takeIf { it.isNotEmpty() }?.let { ": $it" } ?: "")} (${SystemClock.elapsedRealtime() / 1000} s after power-on)")
        return up
    }

    /** 1 min after power-on (Upkeep), if Claude is installed. */
    fun startLate(c: Context) = runCatching { if (installed(c)) start(c) else DebugLog.log("CLAUDE", "not installed on the unit: not started") }
        .onFailure { DebugLog.log("CLAUDE", "start failed: ${it.javaClass.simpleName} ${it.message}") }

    // ---------- Warming up ----------
    /** One message at a time: a question asked during the warm-up waits for its answer. */
    private val talk = Any()
    @Volatile private var talkedAt = 0L
    @Volatile private var warming = false
    private const val WARM_MS = 4 * 60_000L

    /**
     * The Claude tab was opened (owner, 2026-12-27): a tiny question without the car's context, so that Claude is started, connected and
     * has its instructions at hand before the first real one, which brings the context. Not again within 4 min of the last answer.
     */
    fun warm(c: Context) {
        if (busy.get() || warming || talkedAt > 0 && SystemClock.elapsedRealtime() - talkedAt < WARM_MS) return
        warming = true
        Thread({
            try {
                val t0 = SystemClock.elapsedRealtime()
                val (r, err) = exchange(c, "What is 1+1? Use no tools. Reply only: {\"say\":\"2\",\"places\":[]}", 45_000L, 60_000L, ClaudeStream())
                DebugLog.log("CLAUDE", if (r != null) "warmed up in ${(SystemClock.elapsedRealtime() - t0) / 1000} s" else "warm-up: $err")
            } catch (e: Exception) { DebugLog.log("CLAUDE", "warm-up: ${e.javaClass.simpleName} ${e.message}") } finally { warming = false }
        }, "claude-warm").start()
    }

    // ---------- Asking ----------
    /** A typed or ready-made prompt ("index now", …). [ctx]: what the page knows (rig, page). Returns at once; the panel polls. */
    fun ask(c: Context, prompt: String, ctx: JSONObject) {
        if (!busy.compareAndSet(false, true)) return
        heard = prompt; context = ctx
        Thread({ try { run(c, prompt) } finally { busy.set(false) } }, "claude-ask").start()
    }

    fun listen(c: Context, ctx: JSONObject) {
        if (busy.get() || state == "listening") return
        context = ctx; heard = ""; fresh(false)
        val f = File(c.cacheDir, "claude-voice.m4a").also { it.delete() }
        val r = runCatching {
            @Suppress("DEPRECATION") MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setAudioSamplingRate(16_000); setAudioEncodingBitRate(32_000)
                setAudioChannels(1); setMaxDuration(MAX_LISTEN_MS.toInt()); setOutputFile(f.path)
                setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stopListening(c) }
                prepare(); start()
            }
        }.getOrElse { fail("The microphone didn't start: ${it.message}"); return }
        recorder = r; file = f; set("listening")
        // The answer comes faster when Claude is already up: start it now if it isn't.
        warm(c)
    }

    fun stopListening(c: Context) {
        val r = recorder ?: return; recorder = null
        runCatching { r.stop() }; r.release()
        val f = file ?: return
        if (!busy.compareAndSet(false, true)) return
        set("hearing")
        Thread({
            try {
                val text = transcribe(c, f).trim()
                if (text.isEmpty()) { fail("Nothing was heard. Try again a little closer to the microphone."); return@Thread }
                heard = text; run(c, text)
            } catch (e: Exception) { fail("Couldn't write out what was said: ${e.message}") } finally { busy.set(false) }
        }, "claude-voice").start()
    }

    fun cancel() { recorder?.let { runCatching { it.stop() }; it.release() }; recorder = null; if (state == "listening") set("idle") }

    private fun fail(msg: String) { error = msg; set("error"); DebugLog.log("CLAUDE", "error: $msg") }

    private fun transcribe(c: Context, f: File): String {
        val prefs = Prefs(c)
        val conn = URL(prefs.serverUrl.trimEnd('/') + "/api/dock/transcribe").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"; conn.connectTimeout = 10_000; conn.readTimeout = 40_000; conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer ${prefs.token}"); conn.setRequestProperty("Content-Type", "audio/mp4")
            conn.outputStream.use { o -> f.inputStream().use { it.copyTo(o) } }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw java.io.IOException(runCatching { JSONObject(body).optString("error") }.getOrNull()?.ifEmpty { null } ?: "server $code")
            return JSONObject(body).optString("text")
        } finally { conn.disconnect() }
    }

    private fun fresh(isIndex: Boolean) { savedBefore += stream.saves; stream = ClaudeStream(); index = isIndex; say = ""; places = JSONArray(); error = "" }

    private fun run(c: Context, request: String) {
        val longJob = Regex("(?i)index|indeks").containsMatchIn(request)
        fresh(longJob); set("thinking")
        val t0 = SystemClock.elapsedRealtime()
        DebugLog.log("CLAUDE", "asked: ${request.take(200)}")
        val (r, err) = exchange(c, prompt(request, fullContext(c)), if (longJob) 5 * 60_000L else 180_000L, if (longJob) 60 * 60_000L else 10 * 60_000L, stream)
        if (r == null) return fail(err ?: "no answer")
        tookMs = SystemClock.elapsedRealtime() - t0
        val a = Answer.parse(r.optString("result"))
        say = a.say; places = a.places; set("done")
        DebugLog.log("CLAUDE", "answered in ${tookMs / 1000} s: ${a.say.take(200)} (${a.places.length()} places, ${stream.saves} saved to Explore)")
    }

    /**
     * Sends one user message to the resident Claude and follows its stream until the result line. It may take long while something
     * keeps coming (an area index: up to an hour); only silence ends it early.
     */
    private fun exchange(c: Context, content: String, silenceMs: Long, maxMs: Long, stream: ClaudeStream): Pair<JSONObject?, String?> = synchronized(talk) { converse(c, content, silenceMs, maxMs, stream) }

    private fun converse(c: Context, content: String, silenceMs: Long, maxMs: Long, stream: ClaudeStream): Pair<JSONObject?, String?> {
        val t0 = SystemClock.elapsedRealtime()
        if (!start(c)) return null to "Claude didn't start on the unit. Try again in a moment."
        val out = File("$DIR/out")
        var seen = out.length()
        val msg = JSONObject().put("type", "user").put("message", JSONObject().put("role", "user").put("content", content))
        runCatching { java.io.FileOutputStream("$DIR/in").use { it.write((msg.toString() + "\n").toByteArray()) } }
            .onFailure { return null to "Couldn't reach Claude: ${it.message}" }
        val part = java.io.ByteArrayOutputStream(); var heardAt = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime().let { it - t0 < maxMs && it - heardAt < silenceMs }) {
            Thread.sleep(400)
            val len = out.length(); if (len < seen) { seen = 0; part.reset() } // emptied when it had grown too big
            if (len == seen) continue
            val chunk = runCatching { java.io.RandomAccessFile(out, "r").use { f -> f.seek(seen); ByteArray((len - seen).toInt()).also { f.readFully(it) } } }.getOrNull() ?: continue
            seen = len; heardAt = SystemClock.elapsedRealtime()
            // Whole lines only, cut as bytes: a letter like "ñ" may be split between two reads.
            var from = 0
            for (i in chunk.indices) if (chunk[i] == '\n'.code.toByte()) {
                part.write(chunk, from, i - from); from = i + 1
                val r = stream.line(part.toString("UTF-8")); part.reset()
                if (r != null) return if (r.optBoolean("is_error").also { if (!it) talkedAt = SystemClock.elapsedRealtime() }) null to "Claude: ${r.optString("result").take(300)}" else r to null
            }
            part.write(chunk, from, chunk.size - from)
        }
        // Ended, so that its late answer isn't taken for the next question's.
        stopAll()
        val n = stream.saves
        return null to if (n > 0) "Claude stopped answering. What it found until then is saved." else "Claude didn't answer in time"
    }

    /** The car's side of the context: where, where to, time. The page adds the camper's size and what's on screen. */
    private fun fullContext(c: Context): JSONObject {
        val o = JSONObject(context.toString())
        Locator.last?.let { l -> o.put("position", JSONObject().put("lat", Math.round(l.latitude * 1e5) / 1e5).put("lng", Math.round(l.longitude * 1e5) / 1e5).put("speedKmh", Math.round(l.speed * 3.6))) }
        Trip.dest?.let { d -> o.put("destination", JSONObject().put("name", d.title).put("lat", d.lat).put("lng", d.lng)) }
        o.put("localTime", java.text.SimpleDateFormat("EEE yyyy-MM-dd HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()))
        o.put("tripStatus", Trip.status)
        return o
    }

    fun prompt(request: String, ctx: JSONObject) = "Car context (JSON): $ctx\n\nRequest (said or chosen in the car; answer in English): $request"

    /** Claude's reply → what the panel shows. Pure: tested. */
    class Answer(val say: String, val places: JSONArray) {
        companion object {
            fun parse(result: String): Answer {
                val s = result.indexOf('{'); val e = result.lastIndexOf('}')
                val j = if (s >= 0 && e > s) runCatching { JSONObject(result.substring(s, e + 1)) }.getOrNull() else null
                if (j == null) return Answer(result.trim().take(1200), JSONArray())
                val ps = JSONArray()
                val raw = j.optJSONArray("places") ?: JSONArray()
                for (i in 0 until raw.length()) {
                    val p = raw.optJSONObject(i) ?: continue
                    val lat = p.optDouble("lat"); val lng = p.optDouble("lng")
                    if (p.optString("name").isBlank() || lat.isNaN() || lng.isNaN() || lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
                    ps.put(JSONObject().put("name", p.optString("name")).put("lat", lat).put("lng", lng).put("note", p.optString("note")))
                }
                return Answer(j.optString("say").ifBlank { result.take(600) }, ps)
            }
        }
    }

    private val SYSTEM = """
You are the assistant inside "Car home", the app on the head unit of a family's camper van that lives on the road in Spain and Portugal.
The person talking to you is the driver or a passenger: be brief, practical and safe. ALWAYS write in English, whatever language the request, the places or the web pages are in: the answer, every note and every summary you save. Only names of places stay as they are locally.
Tools: the MapPal connector (place index, Explore, travel state, rules) and web search. Never invent places, coordinates or opening hours: look them up, and say when something is unchecked.
The camper is big (see the context: height, width, length, weight): mind narrow streets, low bridges and parking.
For "index now" / "index this area": call MapPal's explore_brief (mode "now" = 20 km around the car, "area" = 100 km around the destination) and do what it asks.
The person watches the places appear one by one. So whatever the brief says about batches: as soon as 1 to 3 places are checked, save them with explore_push, then go on with the next ones. Never collect more than 3. Start with the most useful: open now and close by.
At the end only say how it went in one or two sentences ("places" empty): the screen already lists and counts them.
For any other request that finds places to stop at (sights, food, shops, fuel, parking, water): save each one with explore_push the same way as soon as it is checked, if it fits one of its categories, and also give them in "places".
Reply with ONLY one JSON object, nothing else: {"say": "<at most 3 short sentences>", "places": [{"name": "...", "lat": 0.0, "lng": 0.0, "note": "<why it fits, hours if known>"}]}. "places" may be empty; at most 8.
""".trimIndent()

    private val BRIDGE = """
#!/data/data/com.termux/files/usr/bin/bash
# Car home's resident Claude (ClaudeCar.kt): one process, prompts in through $DIR/in, answers out to $DIR/out.
D=$DIR; H=${'$'}HOME
cd ${'$'}H
while true; do
  [ ${'$'}(stat -c %s ${'$'}D/out 2>/dev/null || echo 0) -gt 20000000 ] && : > ${'$'}D/out
  MCP=""; [ -s $MCP ] && MCP="--mcp-config $MCP"
  exec 3<>${'$'}D/in
  claude -p --input-format stream-json --output-format stream-json --verbose --strict-mcp-config ${'$'}MCP \
    --system-prompt "${'$'}(cat ${'$'}D/system.txt)" \
    --allowedTools mcp__mappal WebSearch WebFetch \
    --disallowedTools Bash Edit Write Read Glob Grep NotebookEdit TodoWrite Task <&3 >> ${'$'}D/out 2>> ${'$'}D/err
  exec 3<&-
  sleep 3
done
""".trimIndent() + "\n"
}
