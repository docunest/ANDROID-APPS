package com.docunest.dock.home.radio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.KeyEvent
import com.docunest.dock.home.BuildConfig
import com.docunest.dock.home.HomeActivity
import com.docunest.dock.home.DockLink
import com.docunest.dock.home.HomeLog
import com.docunest.dock.home.MUSIC_COMMAND
import com.docunest.dock.home.Sound
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Recordings for dead zones (SPEC §11): every song played from live radio is written while it
 * plays (no extra data). Kept when listened 3+ min on a music station, else dropped. Over the
 * storage cap (default 4 GB) the oldest go first. Recordings never leave the unit.
 */
class Library(context: Context) {
    val dir = File(context.filesDir, "radio/rec").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    // Read every second by the page (another thread) while songs are added and removed: copy-on-write, never a half-changed list.
    val items: MutableList<JSONObject> = java.util.concurrent.CopyOnWriteArrayList(runCatching {
        val a = JSONArray(indexFile.readText()); (0 until a.length()).map { a.getJSONObject(it) }
    }.getOrDefault(emptyList()))

    class Segment(val file: File, val station: Station, val title: String?, val startedAt: Long) {
        val out = FileOutputStream(file)
        @Volatile var bytes = 0L
        /** Wall time this segment was actually heard (playing, not paused). */
        @Volatile var heardMs = 0L
        @Volatile var complete = false
    }

    fun start(station: Station, title: String?, contentType: String): Segment {
        val ext = when { "aac" in contentType || "mp4" in contentType -> "aac"; "ogg" in contentType -> "ogg"; else -> "mp3" }
        return Segment(File(dir, "${System.currentTimeMillis()}.$ext"), station, title, System.currentTimeMillis())
    }

    /** Returns true when kept. */
    @Synchronized
    fun finish(seg: Segment, recordingOn: Boolean, capBytes: Long, background: Boolean = false): Boolean {
        runCatching { seg.out.close() }
        val music = Taste.isMusic(seg.station)
        // Background recording (unmetered Wi-Fi, nobody listening): a whole song between two title changes.
        val keep = recordingOn && seg.bytes > 0 && if (background) (music && seg.complete && System.currentTimeMillis() - seg.startedAt >= 150_000) else LibraryRule.keep(seg.heardMs, music)
        if (!keep) { seg.file.delete(); return false }
        items += JSONObject().put("file", seg.file.name).put("station", seg.station.name).put("stationId", seg.station.id)
            .put("title", seg.title ?: seg.station.name).put("bytes", seg.file.length()).put("at", seg.startedAt)
            .put("ms", System.currentTimeMillis() - seg.startedAt).put("bg", background)
        LibraryRule.evict(items.map { LibraryRule.Rec(it.getString("file"), it.optLong("bytes"), it.optLong("at")) }, capBytes).forEach { r ->
            File(dir, r.file).delete(); items.removeAll { it.getString("file") == r.file }
        }
        save()
        return true
    }

    @Synchronized fun remove(file: String) { File(dir, file).delete(); items.removeAll { it.getString("file") == file }; save() }
    fun totalBytes() = items.sumOf { it.optLong("bytes") }
    private fun save() = runCatching { indexFile.writeText(JSONArray(items).toString()) }
}

/**
 * Car home's internet radio (SPEC §10–11). One engine for the widget, the directory page, the
 * steering wheel (media session) and the background recorder. Lives in [RadioService] while it plays.
 */
object Radio {
    private lateinit var app: Context
    private val ui = Handler(Looper.getMainLooper())
    private val io = Handler(HandlerThread("radio").apply { start() }.looper)
    private val ua = "DockCarHome/${BuildConfig.VERSION_NAME} (+https://github.com/docunest/ANDROID-APPS)"
    lateinit var dir: Directory
    lateinit var lib: Library
    @Volatile var taste = Taste()
    private lateinit var prefs: android.content.SharedPreferences
    private val server by lazy { LocalServer() }

    // What plays
    @Volatile var station: Station? = null
    @Volatile var title: String? = null
    @Volatile var playing = false
    @Volatile var mode = "online" // online | offline
    @Volatile var autoOffline = false
    @Volatile var streamOnline = false
    @Volatile var streamWhy = ""
    @Volatile var offlineItem: JSONObject? = null
    private var player: MediaPlayer? = null
    /** Live MP3/AAC, i.e. nearly every station; [player] has saved songs and rarer formats. */
    private var livePlayer: LivePlayer? = null
    /** Failed connections in a row, for the page. */
    @Volatile private var fails = 0
    /** Why the chosen station can't play at all; cleared by the next play. */
    @Volatile private var unplayable: String? = null
    /** The player really moves on: sound goes out of the unit (the volume may still be down). */
    @Volatile private var sounding = false
    @Volatile private var internet = true
    /** The Wi-Fi doctor's own measurement: Android keeps saying "internet" for a while on a hotspot without signal. Null = not known. */
    @Volatile var netSays: Boolean? = null
    /** This play already told the unit that music comes from Android. */
    @Volatile private var sourceTold = false
    private var lastPos = -1; private var movedAt = 0L
    private var live: Live? = null
    private val reader get() = live?.reader
    private var segment: Library.Segment? = null
    private var stationStartedAt = 0L
    private var lastTick = 0L
    private var sourcesAt = 0L
    private var offlineDownSince = 0L
    var queue: List<Station> = emptyList()
    @Volatile var position: Pair<Double, Double>? = null
    /** Keys the steering wheel sent (learning page). */
    val keysSeen = ArrayDeque<String>()
    var session: MediaSession? = null
    private var bg: LiveReader? = null
    private var bgSeg: Library.Segment? = null
    @Volatile var bgStatus = "off"

    val recording get() = prefs.getBoolean("rec", true)
    val capBytes get() = prefs.getLong("capMb", 4096L) * 1024 * 1024

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("radio", Context.MODE_PRIVATE)
        dir = Directory(app, ua)
        dir.bad = { prefs.getStringSet("badUrls", emptySet()).orEmpty() }
        lib = Library(app)
        taste = Taste.fromJson(runCatching { JSONObject(prefs.getString("taste", "{}")!!) }.getOrNull())
        prefs.getString("station", null)?.let { s -> station = runCatching { Station.fromJson(JSONObject(s)) }.getOrNull() }
        Sound.onChange = { io.post { applyLevel() } }
        io.post(tickLoop)
        io.postDelayed({ resumeAfterUpdate() }, 2_500)
        io.postDelayed(syncSoon, 8_000) // taste from MapPal after a reinstall, or ours up to it
        io.postDelayed(object : Runnable { override fun run() { syncSoon.run(); io.postDelayed(this, 3_600_000L) } }, 3_600_000L)
    }

    /** An update closed Car home while the radio played: it goes on by itself (owner, 2026-12-23). Only after an update. */
    private fun resumeAfterUpdate() {
        val was = prefs.getInt("ranVersion", 0); val ago = System.currentTimeMillis() - prefs.getLong("playingAt", 0L)
        prefs.edit().putInt("ranVersion", BuildConfig.VERSION_CODE).apply()
        if (was != 0 && was != BuildConfig.VERSION_CODE && ago in 0..90_000 && !playing) { HomeLog.add("RADIO", "goes on after the update"); playNow() }
    }

    private fun saveTaste() {
        prefs.edit().putString("taste", taste.toJson().toString()).putLong("tasteAt", System.currentTimeMillis()).apply()
        io.removeCallbacks(syncSoon)
        io.postDelayed(syncSoon, 10_000) // a burst of stars/blocks goes up as one
    }

    // ---- Taste sync with MapPal (/api/dock/radio): survives a reinstall; newest version wins ----
    private val syncSoon = Runnable { Thread { runCatching { syncTaste() }.onFailure { HomeLog.add("RADIO", "taste sync: ${it.javaClass.simpleName}") } }.start() }

    private fun syncTaste() {
        val api = DockLink.call(app, "api") ?: return
        val base = api.getString("url")?.trimEnd('/') ?: return
        val token = api.getString("token") ?: return
        fun open(method: String, url: String) = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Content-Type", "application/json")
        }
        var localAt = prefs.getLong("tasteAt", 0L)
        // The head unit is "car"; an emulator or test phone keeps its own row and never touches the car's.
        val device = if (android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.PRODUCT.contains("sdk")) "emulator" else "car"
        // Never synced but already has a taste (Car home was used before syncing existed): ours goes up.
        if (prefs.getLong("tasteSyncedAt", 0L) == 0L && (taste.favourites.isNotEmpty() || taste.stationScore.isNotEmpty() || taste.blockedKinds.isNotEmpty())) {
            localAt = System.currentTimeMillis()
            prefs.edit().putLong("tasteAt", localAt).apply()
        }
        val c = open("GET", "$base/api/dock/radio?device=$device")
        val remote = try { if (c.responseCode == 200) JSONObject(c.inputStream.bufferedReader().readText()) else null } finally { c.disconnect() } ?: return
        val remoteAt = remote.optLong("updatedAt")
        when {
            remoteAt > localAt && !remote.isNull("data") -> {
                taste = Taste.fromJson(remote.getJSONObject("data"))
                prefs.edit().putString("taste", taste.toJson().toString()).putLong("tasteAt", remoteAt).apply()
                HomeLog.add("RADIO", "taste from MapPal (${taste.favourites.size} favourites)")
            }
            localAt > remoteAt -> {
                val put = open("PUT", "$base/api/dock/radio")
                put.doOutput = true
                put.outputStream.use { it.write(JSONObject().put("device", device).put("updatedAt", localAt).put("data", taste.toJson()).toString().toByteArray()) }
                val code = try { put.responseCode } finally { put.disconnect() }
                HomeLog.add("RADIO", "taste to MapPal: HTTP $code")
            }
        }
        prefs.edit().putLong("tasteSyncedAt", System.currentTimeMillis()).apply()
    }

    // ---- No double audio: a video pauses the radio, closing it brings the radio back ----
    @Volatile private var pausedByVideo = false
    /** Quieter while a timer or alarm rings. */
    @Volatile private var ducked = false
    fun duck(on: Boolean) = io.post { ducked = on; applyLevel() }.let { }

    // ---- Loudness next to navigation (owner, 2026-12-23): Waze speaks at -10 dB, stations are mastered loud ----
    /** The radio's own level in dB, 0 = as loud as the station sends it. */
    val levelDb get() = prefs.getInt("levelDb", -8)
    fun setLevelDb(db: Int) = io.post { prefs.edit().putInt("levelDb", db.coerceIn(-20, 0)).apply(); applyLevel() }.let { }
    /** Something speaks (Waze, our own directions): much quieter meanwhile. */
    @Volatile private var speech = false
    private val speechOver = Runnable { speech = false; applyLevel() }

    private fun volume(): Float = LivePlayer.loudness(minOf(levelDb, -Sound.musicBoost()), ducked, speech)
    private fun applyLevel() { val v = volume(); livePlayer?.level(v); player?.runCatching { setVolume(v, v) } }

    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener({ change ->
                io.removeCallbacks(speechOver)
                speech = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                // Should the "it's over" never come: not quiet for ever.
                if (speech) io.postDelayed(speechOver, 20_000)
                applyLevel()
            }, io).build()
    }
    private val audio get() = app.getSystemService(AudioManager::class.java)

    fun resumeAfterVideo() = io.post { if (pausedByVideo && !playing) playNow(); pausedByVideo = false }
    /** Wheel test: every media button that reaches the radio's session. */
    @Volatile var buttonListener: ((String) -> Unit)? = null

    // ---------------- Controls ----------------

    fun toggle() = io.post { pausedByVideo = false; if (playing) pauseNow() else playNow() }
    /** Something else plays (a YouTube video, a browser): no double audio. Remembered so it can come back. */
    fun pause() = io.post { if (playing) { pausedByVideo = true; pauseNow() } }
    /**
     * While a video plays in Car home, the steering wheel's keys go to it instead of the radio.
     * Returns true when it handled the key.
     */
    @Volatile var keyHook: ((Int) -> Boolean)? = null
    fun next() = io.post { step(1) }
    fun prev() = io.post { step(-1) }
    fun play(id: String) = io.post { all().firstOrNull { it.id == id }?.let { startLive(it, user = true) } }
    fun playRecording(file: String) = io.post { lib.items.firstOrNull { it.getString("file") == file }?.let { startOffline(it, auto = false) } }
    fun setRecording(on: Boolean) { prefs.edit().putBoolean("rec", on).apply() }
    fun setCapMb(mb: Long) { prefs.edit().putLong("capMb", mb.coerceIn(256, 64 * 1024)).apply() }

    fun favourite(id: String, on: Boolean) = io.post { all().firstOrNull { it.id == id }?.let { taste.favourite(it, on); saveTaste(); refreshSources() } }
    fun block(id: String) = io.post {
        all().firstOrNull { it.id == id }?.let { s -> taste.block(s); saveTaste(); if (station?.id == id) step(1) }
    }
    /** "lang:russian" or "cc:RU": that whole kind never shows again. */
    fun blockKind(kind: String) = io.post { taste.blockedKinds += kind; saveTaste(); station?.let { if (taste.isBlocked(it)) step(1) } }
    fun unblockKind(kind: String) = io.post { taste.blockedKinds -= kind; saveTaste() }

    /** Steering wheel / media keys. Unknown keys are kept for the learning page. */
    fun mediaKey(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return isMedia(e.keyCode)
        keyHook?.let { hook -> if (isMedia(e.keyCode) && hook(e.keyCode)) { HomeLog.add("KEY", "media key ${KeyEvent.keyCodeToString(e.keyCode)} → video"); return true } }
        synchronized(keysSeen) {
            keysSeen.addLast("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())} ${KeyEvent.keyCodeToString(e.keyCode)} (${e.keyCode})")
            while (keysSeen.size > 12) keysSeen.removeFirst()
        }
        HomeLog.add("KEY", "media key ${KeyEvent.keyCodeToString(e.keyCode)} (${e.keyCode})")
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> prev()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> io.post { if (!playing) playNow() }
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> io.post { if (playing) pauseNow() }
            else -> return false
        }
        return true
    }

    private fun isMedia(k: Int) = k in listOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_HEADSETHOOK,
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)

    // ---------------- Lists ----------------

    /** Every station Car home knows, for lookups. */
    private fun all(): List<Station> = (queue + dir.lithuanian() + dir.global() + dir.local(position?.first, position?.second) + listOfNotNull(station)).distinctBy { it.id }

    /** One directory section, ranked by taste, blocked ones removed. */
    fun section(name: String): List<Station> = when (name) {
        "Favourites" -> taste.rank(all().filter { it.id in taste.favourites })
        "Lithuanian" -> taste.rank(dir.lithuanian())
        "Local" -> taste.rank(dir.local(position?.first, position?.second))
        else -> taste.rank(dir.global())
    }

    // ---------------- Source mode (owner, 2026-12-20) ----------------
    // Like a player's repeat/shuffle button: one tap = the next source, long press = a menu with each
    // source's most played stations. Next/previous and the wheel keys flick through the chosen source.

    val SOURCES = listOf("fav" to "Starred", "lt" to "LT", "global" to "Global")
    val source: String get() = prefs.getString("source", null) ?: if (taste.favourites.isNotEmpty()) "fav" else "lt"
    /** For the page: [{id, label, count, top}], refreshed on the radio thread (lists are read from disk). */
    @Volatile var sourcesJson = JSONArray()
        private set

    private fun sourceList(src: String): List<Station> = when (src) {
        "fav" -> taste.rank(all().filter { it.id in taste.favourites })
        "global" -> taste.rank(dir.global()).filter { Taste.isMusic(it) || it.id in taste.favourites }
        else -> {
            val first = taste.favourites.isEmpty() && taste.stationScore.isEmpty()
            (if (first) taste.rank(dir.vilnius()) + taste.rank(dir.lithuanian()) else taste.rank(dir.lithuanian()))
                .distinctBy { it.id }.filter { Taste.isMusic(it) || it.id in taste.favourites }
        }
    }

    /** What next/previous flick through: the chosen source (Starred with no stars yet: LT). */
    private fun buildQueue(): List<Station> =
        sourceList(source).take(60).ifEmpty { if (source == "fav") sourceList("lt").take(60) else emptyList() }

    private fun refreshSources() {
        sourcesJson = JSONArray(SOURCES.map { (id, label) ->
            val list = runCatching { sourceList(id) }.getOrDefault(emptyList())
            val top = taste.mostPlayed(list, 3).map { it.name }
            JSONObject().put("id", id).put("label", label).put("count", list.size)
                .put("top", if (top.isNotEmpty()) top.joinToString(" · ") else if (list.isEmpty()) (if (id == "fav") "Nothing starred yet: tap ☆ on a station" else "No stations yet (needs signal once)") else "Not played yet · ${list.size} stations")
        })
    }

    /** "" = the next source. Starts that source's most played station (else its best ranked). */
    fun setSource(src: String) = io.post {
        val ids = SOURCES.map { it.first }
        val next = if (src.isBlank()) ids[(ids.indexOf(source) + 1) % ids.size] else src.takeIf { it in ids } ?: return@post
        prefs.edit().putString("source", next).apply()
        queue = buildQueue()
        HomeLog.add("RADIO", "source → $next (${queue.size} stations)")
        refreshSources()
        val pick = taste.mostPlayed(queue, 1).firstOrNull() ?: queue.firstOrNull() ?: return@post
        if (pick.id != station?.id || !playing || mode != "online") startLive(pick, user = false)
    }

    /** The like button: star / unstar what plays now. */
    fun like() = io.post {
        val s = station ?: return@post
        taste.favourite(s, s.id !in taste.favourites)
        saveTaste()
        refreshSources()
    }

    /** Listening time for "most played": counted when the station changes or the radio pauses. */
    private var countFrom = 0L
    private fun countListening() {
        val s = station
        if (s != null && countFrom > 0 && mode == "online") taste.listened(s, System.currentTimeMillis() - countFrom)
        countFrom = 0L
    }

    // ---------------- Playback ----------------

    private fun playNow() {
        ensureService()
        if (mode == "offline" && offlineItem != null) { startOffline(offlineItem!!, autoOffline); return }
        val s = station ?: buildQueue().also { queue = it }.firstOrNull() ?: run { streamWhy = "no stations yet (needs signal once)"; return }
        startLive(s, user = false)
    }

    private fun pauseNow() {
        countListening()
        endSegment(skipped = false)
        // Released, not paused: a pause before the stream finished connecting left it playing (handover bug 2).
        // Play starts the stream again anyway (the reader stops here).
        releasePlayers()
        stopReader()
        dropWarm()
        runCatching { audio.abandonAudioFocusRequest(focus) }
        io.removeCallbacks(speechOver); speech = false
        playing = false; sounding = false; unplayable = null
        prefs.edit().remove("playingAt").apply()
        updateSession()
    }

    private fun step(d: Int) {
        if (mode == "offline") {
            val list = lib.items.sortedBy { it.optLong("at") }
            if (list.isEmpty()) return
            val i = list.indexOfFirst { it.getString("file") == offlineItem?.optString("file") }
            startOffline(list[((if (i < 0) 0 else i + d) + list.size) % list.size], autoOffline)
            return
        }
        if (queue.isEmpty() || station?.let { s -> queue.none { it.id == s.id } } == true) queue = buildQueue()
        if (queue.isEmpty()) return
        val i = queue.indexOfFirst { it.id == station?.id }
        val at = ((if (i < 0) 0 else i + d) + queue.size) % queue.size
        // The one after it gets ready meanwhile, for a minute after the last tap (owner, 2026-12-23).
        warmNext = queue[(at + d + queue.size) % queue.size].takeIf { it.id != queue[at].id }
        warmUntil = System.currentTimeMillis() + WARM_MS
        startLive(queue[at], user = true)
    }

    private fun startLive(s: Station, user: Boolean) {
        ensureService()
        audio.requestAudioFocus(focus)
        // Changing before 3 minutes = "not this kind" (SPEC §11); the song in progress is dropped.
        station?.let { old -> if (old.id != s.id && stationStartedAt > 0) taste.heard(old, System.currentTimeMillis() - stationStartedAt, skipped = user); saveTaste() }
        countListening()
        endSegment(skipped = user)
        stopReader()
        mode = "online"
        offlineItem = null
        station = s
        countFrom = System.currentTimeMillis()
        title = null
        stationStartedAt = System.currentTimeMillis()
        prefs.edit().putString("station", s.toJson().toString()).apply()
        fails = 0; unplayable = null; streamOnline = false; streamWhy = ""
        val ready = warm?.takeIf { it.s.id == s.id && it.s.url == s.url && it.online && it.dead == null }
        if (ready != null) warm = null else dropWarm()
        val l = ready ?: connect(s)
        live = l
        liveUrl = l.url; liveAlt = l.alt; liveBr = l.br
        streamOnline = l.online
        HomeLog.add("RADIO", "play ${s.name} (${s.codec} ${l.br} kbit/s)" + (if (l.alt.isNotBlank()) " — better stream than the listed one" else "") + if (ready != null) " — was ready" else "")
        if (l.url == s.url) probeHigher(s)
        segment = lib.start(s, null, l.reader.contentType)
        playing = true
        playLive(l)
        logPlay(s, null)
        l.title?.let { onTitle(it) }
        updateSession()
    }

    /** One station's connection: the one that plays, or the next one getting ready ([warm]). */
    private class Live(val s: Station, val url: String, val alt: String, val br: Int) {
        val buffer = Buffer()
        lateinit var reader: LiveReader
        @Volatile var title: String? = null
        @Volatile var online = false
        /** Why it can never play. */
        @Volatile var dead: String? = null
    }

    private var warm: Live? = null
    private var warmNext: Station? = null
    @Volatile private var warmUntil = 0L
    private fun dropWarm() { warm?.reader?.stop(); warm = null }

    private fun connect(s: Station): Live {
        // Best stream (owner: good quality): a higher variant found earlier, else the directory's best.
        val up = upgradeOf(s.url)
        val url = up?.first ?: Hls.audioOnly(s.url)
        // The directory's number is the video's when we play the audio list instead.
        val l = Live(s, url, if (up != null) s.url else s.alt, up?.second ?: if (url == s.url) s.bitrate else 0)
        l.reader = LiveReader(url, ua, l.buffer,
            onTitle = { t -> io.post { l.title = t; if (live === l) onTitle(t) } },
            onState = { on, why ->
                l.online = on
                if (live === l) {
                    if (!on) { fails++; if (why != streamWhy) HomeLog.add("RADIO", "${s.name}: $why") } else if (l.buffer.written > 32 * 1024) fails = 0
                    streamOnline = on; streamWhy = why
                    if (!on && internet && netSays != false && RadioStatus.dead(why, fails)) io.post { if (live === l && playing) cantPlay(s, url, RadioStatus.reason(why)) }
                    // The better stream doesn't answer right at the start: back to the listed one.
                    if (!on && liveAlt.isNotBlank() && liveUrl == url && System.currentTimeMillis() - stationStartedAt < 15_000) io.post { fallBack(s, url, why, forGood = why.contains("HTTP 4")) }
                }
            },
            tee = { bytes, n -> if (live === l) segment?.let { seg -> runCatching { seg.out.write(bytes, 0, n); seg.bytes += n } } },
            onUnplayable = { why -> l.dead = why; io.post { if (live === l) cantPlay(s, url, why) } })
        l.reader.start()
        return l
    }

    private fun playLive(l: Live) {
        releasePlayers()
        sounding = false; lastPos = -1; movedAt = 0L
        val t0 = stationStartedAt
        val p = LivePlayer(l.buffer, maxOf(0L, l.buffer.written - LivePlayer.BEHIND), volume(),
            onStart = { io.post { if (live === l) { HomeLog.add("RADIO", "${l.s.name} sounds after ${System.currentTimeMillis() - t0} ms"); warmUp() } } },
            // Ogg, FLAC…: Android's own player.
            onUnsupported = { why -> io.post { if (live === l && playing) { HomeLog.add("RADIO", "${l.s.name}: $why, Android's player instead"); playUrl(server.publish(l.buffer) { l.reader.contentType }) } } },
            onSession = { Sound.radioSession(it) })
        livePlayer = p
        p.start()
        // Sound comes in but none goes out: Android's own player gets a try.
        io.postDelayed({ if (livePlayer === p && playing && !sounding && l.buffer.written > 96 * 1024) {
            HomeLog.add("RADIO", "${l.s.name}: our player stays silent, Android's player instead"); playUrl(server.publish(l.buffer) { l.reader.contentType }) } }, 8_000)
        // Connected but silent: nothing reported an error.
        if (l.alt.isNotBlank()) io.postDelayed({ if (live === l && playing && !sounding) fallBack(l.s, l.url, "no sound in 25 s", forGood = false) }, 25_000)
    }

    /** Connects the next station once this one sounds (not before: they'd share the hotspot). */
    private fun warmUp() {
        val n = warmNext ?: return
        if (warm != null || !playing || mode != "online" || System.currentTimeMillis() > warmUntil) return
        warm = connect(n)
    }

    private fun releasePlayers() {
        livePlayer?.release(); livePlayer = null
        player?.runCatching { release() }; player = null
    }

    /** This station never will: stop and say so, instead of trying for ever behind a yellow dot. */
    private fun cantPlay(s: Station, url: String, why: String) {
        if (liveAlt.isNotBlank() && liveUrl == url) { fallBack(s, url, why); return }
        HomeLog.add("RADIO", "${s.name} can't play: $why")
        pauseNow()
        unplayable = why
    }

    private fun startOffline(item: JSONObject, auto: Boolean) {
        ensureService()
        audio.requestAudioFocus(focus)
        dropWarm()
        countListening()
        endSegment(skipped = false)
        stopReader()
        mode = "offline"; unplayable = null
        autoOffline = auto
        offlineItem = item
        title = item.optString("title")
        playUrl(File(lib.dir, item.getString("file")).absolutePath, onDone = { io.post { onOfflineDone() } })
        HomeLog.add("RADIO", "offline: ${item.optString("title")}")
    }

    private fun onOfflineDone() {
        if (autoOffline && hasInternet()) { // signal back: live again (SPEC §11)
            autoOffline = false
            mode = "online"
            station?.let { startLive(it, user = false) }
            return
        }
        step(1)
    }

    private fun playUrl(url: String, onDone: (() -> Unit)? = null) {
        releasePlayers()
        sounding = false; lastPos = -1; movedAt = 0L
        val p = MediaPlayer()
        player = p
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        // Paused (or another station chosen) while this one was still connecting: don't start it anyway.
        p.setOnPreparedListener { if (player === p && playing) { Sound.radioSession(it.audioSessionId); val v = volume(); it.setVolume(v, v); it.start(); updateSession() } else runCatching { it.release() } }
        p.setOnErrorListener { _, what, extra -> HomeLog.add("RADIO", "player error $what/$extra"); io.post { onPlayerError() }; true }
        p.setOnCompletionListener { onDone?.invoke() ?: io.post { onPlayerError() } }
        runCatching { p.setDataSource(url); p.prepareAsync() }.onFailure { HomeLog.add("RADIO", "can't play: ${it.message}") }
        playing = true
        updateSession()
    }

    // ---------------- Best stream ----------------

    @Volatile private var liveUrl = ""
    @Volatile private var liveAlt = ""
    @Volatile var liveBr = 0
        private set

    /** A higher variant of [url] that answered before: (url, kbit/s). */
    private fun upgradeOf(url: String): Pair<String, Int>? = runCatching {
        val o = JSONObject(prefs.getString("upgrades", "{}")!!).optJSONObject(url) ?: return null
        val u = o.getString("url")
        val br = o.getInt("br")
        if (br > Quality.CAP || u in prefs.getStringSet("badUrls", emptySet()).orEmpty()) null else u to br
    }.getOrNull()

    /** The URL carries its bit rate (zipfm128.mp3): try up to the 192 cap once a week; switch at once if one answers. */
    private fun probeHigher(s: Station) {
        if (!Quality.wantsProbe(s)) return
        val tries = Quality.betterVariants(s.url, s.bitrate).filter { it.first !in prefs.getStringSet("badUrls", emptySet()).orEmpty() }
        if (tries.isEmpty()) return
        val probed = runCatching { JSONObject(prefs.getString("probed192", "{}")!!) }.getOrDefault(JSONObject())
        if (System.currentTimeMillis() - probed.optLong(s.url) < 7 * Directory.DAY) return
        Thread {
            val hit = tries.firstOrNull { (u, br) -> answers(u, br) }
            io.post {
                val p = runCatching { JSONObject(prefs.getString("probed192", "{}")!!) }.getOrDefault(JSONObject())
                prefs.edit().putString("probed192", p.put(s.url, System.currentTimeMillis()).toString()).apply()
                if (hit == null) return@post
                val ups = runCatching { JSONObject(prefs.getString("upgrades", "{}")!!) }.getOrDefault(JSONObject())
                prefs.edit().putString("upgrades", ups.put(s.url, JSONObject().put("url", hit.first).put("br", hit.second)).toString()).apply()
                HomeLog.add("RADIO", "better stream for ${s.name}: ${hit.second} kbit/s (${hit.first})")
                if (playing && mode == "online" && station?.id == s.id && liveUrl == s.url) startLive(s, user = false)
            }
        }.start()
    }

    /** A live audio stream at [url] (HTTP 200, audio, not a lower rate than promised). */
    private fun answers(url: String, br: Int): Boolean = runCatching {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.setRequestProperty("User-Agent", ua)
            c.connectTimeout = 5000; c.readTimeout = 5000
            val type = c.contentType.orEmpty().lowercase()
            val icy = c.getHeaderField("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull()
            c.responseCode == 200 && (type.startsWith("audio") || "ogg" in type || "mpeg" in type || "aac" in type) && (icy == null || icy >= br * 9 / 10)
        } finally { c.disconnect() }
    }.getOrDefault(false)

    /** The better stream failed: remember it as bad and play the listed one. */
    private fun fallBack(s: Station, failed: String, why: String, forGood: Boolean = true) {
        if (liveUrl != failed || liveAlt.isBlank() || station?.id != s.id) return
        HomeLog.add("RADIO", "better stream failed ($why): back to the listed one for ${s.name}")
        // Weak signal is no reason to play the worse stream for ever: only for now.
        if (forGood) prefs.edit().putStringSet("badUrls", prefs.getStringSet("badUrls", emptySet()).orEmpty() + failed).apply()
        startLive(s.copy(url = liveAlt, alt = ""), user = false)
    }

    /** Live stream gave up: dead zone → Offline (saved songs), else try the next station. */
    private fun onPlayerError() {
        if (mode == "offline") { step(1); return }
        // A better stream the player can't decode (e.g. Opus) or that died at once: the listed one instead.
        station?.let { s -> if (liveAlt.isNotBlank() && System.currentTimeMillis() - stationStartedAt < 30_000) { fallBack(s, liveUrl, "player error"); return } }
        if (!hasInternet() && lib.items.isNotEmpty()) {
            val pick = lib.items.shuffled().first()
            startOffline(pick, auto = true)
            return
        }
        station?.let { s -> io.postDelayed({ if (playing && station?.id == s.id && mode == "online") startLive(s, user = false) }, 3000) }
    }

    private fun onTitle(t: String?) {
        if (t == title) return
        // A new song: the previous one is complete.
        segment?.complete = true
        endSegment(skipped = false)
        title = t
        station?.let { s -> segment = lib.start(s, t, reader?.contentType ?: "audio/mpeg"); logPlay(s, t) }
        updateSession()
    }

    private fun endSegment(skipped: Boolean) {
        val seg = segment ?: return
        segment = null
        val kept = lib.finish(seg, recording, capBytes)
        if (seg.title != null) logHeard(seg, kept, skipped)
    }

    private fun tellSource() {
        val c = HomeLog.context ?: return
        Thread { HomeLog.add("RADIO", if (DockLink.root(c, MUSIC_COMMAND) != null) "told the unit: source = music" else "couldn't tell the unit the source") }.start()
    }

    private fun stopReader() {
        live?.reader?.stop(); live = null
    }

    /** Once a second: time heard, no-title stations split every 15 min, Offline switch, background recorder. */
    private val tickLoop = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val dt = if (lastTick > 0) now - lastTick else 0
            lastTick = now
            if (playing && mode == "online") segment?.let { it.heardMs += dt }
            // Does the player's position move? The only sure sign of sound from here.
            val pos = if (playing) livePlayer?.position() ?: player?.runCatching { if (isPlaying) currentPosition else -1 }?.getOrNull() ?: -1 else -1
            if (pos >= 0 && lastPos >= 0 && pos != lastPos) movedAt = now
            lastPos = pos
            sounding = playing && movedAt > 0 && now - movedAt in 0..2_500
            // The unit starts with source "car": Android then plays to nobody (car, 2026-12-23). Once per play, so a source
            // chosen on the BMW later stays.
            if (!playing) sourceTold = false else if (sounding && !sourceTold) { sourceTold = true; tellSource() }
            internet = hasInternet()
            if (warm != null && now > warmUntil) dropWarm()
            if (sounding && now - prefs.getLong("playingAt", 0L) !in 0..20_000) prefs.edit().putLong("playingAt", now).apply()
            // Stations that send no song titles: a new recording every 15 min (silence splitting: later).
            segment?.let { seg ->
                if (seg.title == null && mode == "online" && now - seg.startedAt > 15 * 60_000L) {
                    endSegment(skipped = false)
                    station?.let { s -> segment = lib.start(s, null, reader?.contentType ?: "audio/mpeg") }
                }
            }
            // Stream down for 20 s while live: Offline, if there are saved songs.
            if (playing && mode == "online" && !streamOnline) {
                if (offlineDownSince == 0L) offlineDownSince = now
                if (now - offlineDownSince > 20_000 && lib.items.isNotEmpty() && !hasInternet()) { offlineDownSince = 0; startOffline(lib.items.shuffled().first(), auto = true) }
            } else offlineDownSince = 0
            backgroundRecorder()
            if (now - sourcesAt > 60_000L) { sourcesAt = now; runCatching { refreshSources() } }
            io.postDelayed(this, 1000)
        }
    }

    /**
     * Extra recording of favourite music stations — only on unmetered Wi-Fi (Starlink, campsite),
     * never on the iPhone hotspot, and only while nothing live plays (SPEC §11).
     */
    private fun backgroundRecorder() {
        val want = prefs.getBoolean("bgRec", true) && recording && !(playing && mode == "online") && unmetered() && taste.favourites.isNotEmpty()
        if (!want) { if (bg != null) { bg?.stop(); bg = null; bgSeg?.let { lib.finish(it, false, capBytes, background = true) }; bgSeg = null }; bgStatus = if (prefs.getBoolean("bgRec", true)) "waiting for unmetered Wi-Fi" else "off"; return }
        if (bg != null) return
        val s = taste.rank(all().filter { it.id in taste.favourites && Taste.isMusic(it) }).shuffled().firstOrNull() ?: return
        bgStatus = "recording ${s.name}"
        val b = Buffer(64 * 1024)
        var r: LiveReader? = null
        r = LiveReader(Hls.audioOnly(s.url), ua, b,
            onTitle = { t -> io.post {
                bgSeg?.let { it.complete = true; lib.finish(it, recording, capBytes, background = true) }
                bgSeg = if (t != null) lib.start(s, t, r?.contentType ?: "audio/mpeg").also { it.complete = false } else null
            } },
            onState = { _, _ -> },
            tee = { bytes, n -> bgSeg?.let { seg -> runCatching { seg.out.write(bytes, 0, n); seg.bytes += n } } })
        bg = r
        r.start()
        // Change station every 30 min for variety.
        io.postDelayed({ if (bg === r) { r.stop(); bg = null; bgSeg?.let { lib.finish(it, false, capBytes, background = true) }; bgSeg = null } }, 30 * 60_000L)
    }

    private fun hasInternet(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Unmetered Wi-Fi, and not an iPhone hotspot (Android can't always tell those are metered). */
    private fun unmetered(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return false
        @Suppress("DEPRECATION")
        val ssid = runCatching { (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo.ssid.orEmpty() }.getOrDefault("")
        return !ssid.contains("iPhone", ignoreCase = true) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    // ---------------- What plays: log for taste ----------------

    private val playLog by lazy { File(app.filesDir, "radio/plays.jsonl") }

    private fun logPlay(s: Station, t: String?) = runCatching {
        playLog.appendText(JSONObject().put("at", System.currentTimeMillis()).put("station", s.name).put("id", s.id).put("title", t ?: JSONObject.NULL).put("tags", JSONArray(s.tags)).toString() + "\n")
        if (playLog.length() > 4_000_000) playLog.writeText(playLog.readLines().takeLast(10_000).joinToString("\n") + "\n")
    }

    private fun logHeard(seg: Library.Segment, kept: Boolean, skipped: Boolean) = runCatching {
        playLog.appendText(JSONObject().put("at", System.currentTimeMillis()).put("heard", seg.heardMs).put("station", seg.station.name).put("id", seg.station.id)
            .put("title", seg.title).put("kept", kept).put("skipped", skipped).toString() + "\n")
    }

    /** Liked and disliked songs/artists from the log (3+ min = like, < 1 min and skipped = dislike). */
    fun learned(): JSONObject {
        val likes = HashMap<String, Int>()
        val dislikes = HashMap<String, Int>()
        runCatching {
            playLog.readLines().takeLast(5000).forEach { l ->
                val o = runCatching { JSONObject(l) }.getOrNull() ?: return@forEach
                if (!o.has("heard") || o.isNull("title")) return@forEach
                val artist = o.getString("title").substringBefore(" - ").trim()
                if (o.optLong("heard") >= Taste.KEEP_MS) likes[artist] = (likes[artist] ?: 0) + 1
                else if (o.optBoolean("skipped") && o.optLong("heard") < 60_000) dislikes[artist] = (dislikes[artist] ?: 0) + 1
            }
        }
        val top = { m: Map<String, Int> -> JSONArray(m.entries.sortedByDescending { it.value }.take(5).map { it.key }) }
        return JSONObject().put("likes", top(likes)).put("dislikes", top(dislikes))
            .put("tags", JSONArray(taste.tagScore.entries.sortedByDescending { it.value }.take(5).map { it.key }))
    }

    // ---------------- State for the page ----------------

    private fun status() = RadioStatus.of(playing, mode == "offline", sounding, unplayable, internet && netSays != false, streamOnline, fails)

    /** Seconds without sound since play was pressed or the sound stopped. */
    private fun silentS() = if (!playing || sounding) 0L else (System.currentTimeMillis() - maxOf(stationStartedAt, movedAt)).coerceAtLeast(0) / 1000

    /** What really comes in, measured; else what the directory or the station says. */
    private fun realBr(): Int = livePlayer?.kbps?.takeIf { it > 0 } ?: liveBr.takeIf { it > 0 } ?: reader?.bitrate ?: 0

    fun state(): JSONObject = JSONObject().also { o -> val s = status(); o.put("status", s.name.lowercase()).put("say", RadioStatus.text(s, unplayable, fails, streamWhy, silentS())) }
        .put("station", station?.name ?: JSONObject.NULL).put("stationId", station?.id ?: JSONObject.NULL)
        .put("title", title ?: JSONObject.NULL).put("playing", playing).put("mode", mode).put("auto", autoOffline)
        .put("online", streamOnline).put("why", streamWhy).put("rec", recording)
        .put("quality", station?.takeIf { mode == "online" }?.let { st -> (st.codec.uppercase().takeIf { it.isNotBlank() && it != "UNKNOWN" } ?: if (liveUrl != st.url) "AAC" else "MP3") + if (realBr() > 0) " ${realBr()} kbit/s" else "" } ?: "")
        .put("levelDb", levelDb)
        .put("fav", station?.let { it.id in taste.favourites } ?: false)
        .put("source", source).put("sources", sourcesJson)
        .put("lib", JSONObject().put("count", lib.items.size).put("mb", lib.totalBytes() / 1_048_576).put("capMb", capBytes / 1_048_576))
        .put("bg", bgStatus)
        .put("keys", JSONArray(synchronized(keysSeen) { keysSeen.toList() }))
        .put("kinds", JSONArray(taste.blockedKinds.toList()))

    fun sectionJson(name: String): String {
        if (name == "Saved") return JSONArray(lib.items.sortedByDescending { it.optLong("at") }.take(300).map {
            JSONObject().put("file", it.getString("file")).put("name", it.optString("title")).put("info", it.optString("station") + " · " + (it.optLong("ms") / 60000) + " min")
        }).toString()
        return JSONArray(section(name).take(150).map { s ->
            s.toJson().put("info", s.info()).put("fav", s.id in taste.favourites)
        }).toString()
    }

    // ---------------- Media session (steering wheel, Bluetooth, lock screen) ----------------

    private fun ensureService() {
        ui.post {
            runCatching {
                val i = Intent(app, RadioService::class.java)
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
            }.onFailure { HomeLog.add("RADIO", "service: ${it.message}") }
        }
    }

    private const val WARM_MS = 60_000L

    fun makeSession(context: Context): MediaSession {
        session?.let { return it }
        val s = MediaSession(context, "CarHomeRadio")
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { io.post { if (!playing) playNow() } }
            override fun onPause() { io.post { if (playing) pauseNow() } }
            override fun onStop() { io.post { if (playing) pauseNow() } }
            override fun onSkipToNext() { next() }
            override fun onSkipToPrevious() { prev() }
            override fun onMediaButtonEvent(i: Intent): Boolean {
                @Suppress("DEPRECATION")
                val e = i.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return super.onMediaButtonEvent(i)
                if (e.action == KeyEvent.ACTION_DOWN) buttonListener?.invoke("media button ${KeyEvent.keyCodeToString(e.keyCode)} (${e.keyCode})")
                return mediaKey(e) || super.onMediaButtonEvent(i)
            }
        })
        s.isActive = true
        session = s
        updateSession()
        return s
    }

    private fun updateSession() {
        val s = session ?: return
        ui.post {
            s.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
            s.setMetadata(android.media.MediaMetadata.Builder()
                .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, title ?: station?.name ?: "Radio")
                .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, if (mode == "offline") "Saved · offline" else station?.name ?: "")
                .build())
            RadioService.refresh(app)
        }
    }
}

/** Keeps the radio playing while other apps are in front; owns the media session. */
class RadioService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Radio.init(this)
        Radio.makeSession(this)
        startForegroundCompat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val n = notification(this)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
    }

    companion object {
        private const val ID = 7
        private const val CH = "radio"

        fun notification(c: Context): Notification {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "Radio", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(c, 0, Intent(c, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH) else @Suppress("DEPRECATION") Notification.Builder(c)
            b.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(Radio.station?.name ?: "Radio")
                .setContentText(Radio.title ?: if (Radio.mode == "offline") "Offline: saved songs" else "Live").setContentIntent(open).setOngoing(true)
            Radio.session?.let { b.setStyle(Notification.MediaStyle().setMediaSession(it.sessionToken)) }
            return b.build()
        }

        fun refresh(c: Context) = runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, notification(c)) }
    }
}
