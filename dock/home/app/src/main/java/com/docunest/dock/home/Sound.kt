package com.docunest.dock.home

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.Equalizer
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONArray
import org.json.JSONObject

/**
 * Equalizer with presets, one for music and one for movies (owner, 2026-12-23). What plays decides which one works:
 * the radio and saved songs = music, every other media sound (Video, a cast phone, Chrome) = movies. Set per sound
 * (audio session), so Waze's voice stays as it is. Other apps' sessions are only in Android's own sound report, read
 * through Dock when something starts or stops playing.
 */
object Sound {
    enum class Kind { MUSIC, MOVIE }

    /** dB at 60, 230, 910, 3600 and 14000 Hz. */
    class Preset(val id: String, val label: String, val db: List<Int>)

    val MUSIC = listOf(
        Preset("flat", "Flat", listOf(0, 0, 0, 0, 0)),
        Preset("warm", "Warm", listOf(3, 2, 0, -1, -2)),
        Preset("rock", "Rock", listOf(4, 1, -2, 2, 3)),
        Preset("pop", "Pop", listOf(-1, 1, 3, 2, 0)),
        Preset("dance", "Dance", listOf(5, 2, -1, 1, 3)),
        Preset("talk", "Talk", listOf(-6, -1, 2, 3, -1)),
    )
    val MOVIE = listOf(
        Preset("movie", "Movie", listOf(3, 0, 1, 2, 1)),
        Preset("voices", "Clear voices", listOf(-4, -2, 2, 3, 0)),
        Preset("night", "Night", listOf(-8, -3, 1, 2, -3)),
        Preset("flat", "Flat", listOf(0, 0, 0, 0, 0)),
    )
    private val HZ = listOf(60, 230, 910, 3600, 14000)

    fun presets(k: Kind) = if (k == Kind.MUSIC) MUSIC else MOVIE

    /** Preset plus the bass and treble buttons. Movies play at full level, so their curve goes down where it would pass +3. Pure. */
    fun curve(k: Kind, preset: String, bass: Int, treble: Int): List<Int> {
        val p = presets(k).firstOrNull { it.id == preset } ?: presets(k).first()
        val c = listOf(p.db[0] + bass, p.db[1] + bass / 2, p.db[2], p.db[3] + treble / 2, p.db[4] + treble)
        val over = if (k == Kind.MOVIE) maxOf(0, c.max() - 3) else 0
        return c.map { (it - over).coerceIn(-12, 12) }
    }

    /** The curve at any frequency (the unit's equalizer has its own bands): straight between the points, in octaves. Pure. */
    fun at(curve: List<Int>, hz: Int): Double {
        if (hz <= HZ.first()) return curve.first().toDouble()
        val i = HZ.indexOfFirst { it >= hz }; if (i < 0) return curve.last().toDouble()
        val f = Math.log(hz.toDouble() / HZ[i - 1]) / Math.log(HZ[i].toDouble() / HZ[i - 1])
        return curve[i - 1] + f * (curve[i] - curve[i - 1])
    }

    private val track = Regex("""^\s+(?:[A-Z]+\s+\d*\s+)?\d+\s+(yes|no)\s+\d+\s+(\d+)\s+\d+\s+\w+\s+0x\w+\s+\w+\s+\w+\s+\d+\s+\w+\s+(\w+)\s""")

    /** Media sounds in `dumpsys media.audio_flinger`: session → plays now. Usage 1 = media; Waze's voice is c. Pure. */
    fun sessions(report: String): Map<Int, Boolean> {
        val out = LinkedHashMap<Int, Boolean>()
        for (l in report.lineSequence()) {
            val m = track.find(l) ?: continue
            if (m.groupValues[3] != "1") continue
            val s = m.groupValues[2].toInt(); if (s > 0) out[s] = out[s] == true || m.groupValues[1] == "yes"
        }
        return out
    }

    // ---------------- On the unit ----------------
    const val REPORT = "dumpsys media.audio_flinger"
    private val io by lazy { Handler(HandlerThread("sound").apply { start() }.looper) }
    private lateinit var app: Context
    private val prefs by lazy { app.getSharedPreferences("sound", Context.MODE_PRIVATE) }
    private val on = HashMap<Int, Equalizer>()
    @Volatile private var radio = 0
    @Volatile private var playsMovie = false
    @Volatile private var error = ""
    private var seen = -1
    /** The radio's level depends on the curve (room for the boost). */
    @Volatile var onChange: () -> Unit = {}

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        am.registerAudioPlaybackCallback(object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(l: MutableList<AudioPlaybackConfiguration>) {
                val media = l.count { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
                if (media == seen) return
                seen = media
                // Soon, and again for players that open their sound a little later.
                io.removeCallbacks(scan)
                if (media == 0) { playsMovie = false; return }
                io.postDelayed(scan, 300); io.postDelayed(scan, 2_500)
            }
        }, io)
    }

    private fun bass(k: Kind) = prefs.getInt("bass$k", 0)
    private fun treble(k: Kind) = prefs.getInt("treble$k", 0)
    private fun preset(k: Kind) = prefs.getString("preset$k", null) ?: presets(k).first().id
    private fun curve(k: Kind) = curve(k, preset(k), bass(k), treble(k))
    /** How much the music curve lifts at most: the radio plays at least this much below full level. */
    fun musicBoost(): Int = if (::app.isInitialized) maxOf(0, curve(Kind.MUSIC).max()) else 0

    /** From the page: preset|bass|treble, for "MUSIC" or "MOVIE". */
    fun set(kind: String, what: String, value: String) = io.post {
        val k = runCatching { Kind.valueOf(kind) }.getOrNull() ?: return@post
        val e = prefs.edit()
        when (what) {
            "preset" -> if (presets(k).any { it.id == value }) e.putString("preset$k", value).putInt("bass$k", 0).putInt("treble$k", 0)
            "bass", "treble" -> value.toIntOrNull()?.let { e.putInt("$what$k", it.coerceIn(-6, 6)) }
        }
        e.apply()
        HomeLog.add("SOUND", "$k: ${preset(k)}, bass ${bass(k)}, treble ${treble(k)}")
        if (k == Kind.MUSIC) onChange()
        on.forEach { (s, q) -> apply(q, if (s == radio) Kind.MUSIC else Kind.MOVIE) }
        if (radio > 0) attach(radio)
        if (k == Kind.MOVIE && playsMovie) scan.run()
    }.let { }

    /** The radio's (or a saved song's) own session, as soon as it exists. */
    fun radioSession(session: Int) = io.post {
        if (session == radio) return@post
        on.remove(radio)?.runCatching { release() }
        radio = session
        if (session > 0) attach(session)
    }.let { }

    private fun attach(session: Int) {
        if (session in on) return
        val k = if (session == radio) Kind.MUSIC else Kind.MOVIE
        if (curve(k).all { it == 0 }) return // Flat: nothing to do
        // Android's equalizer is native code: should it ever take the app down, it stays off from then on.
        if (prefs.getBoolean("trying", false)) { error = "switched off, it crashed before"; return }
        prefs.edit().putBoolean("trying", true).commit()
        runCatching { Equalizer(0, session).also { apply(it, if (session == radio) Kind.MUSIC else Kind.MOVIE); on[session] = it } }
            .onSuccess { error = ""; HomeLog.add("SOUND", "equalizer on for ${if (session == radio) "music" else "a movie"}") }
            .onFailure { error = "not possible for what plays now"; HomeLog.add("SOUND", "equalizer: ${it.javaClass.simpleName} ${it.message}") }
        prefs.edit().putBoolean("trying", false).commit()
    }

    private fun apply(q: Equalizer, k: Kind) = runCatching {
        val c = curve(k); val range = q.bandLevelRange
        for (b in 0 until q.numberOfBands) q.setBandLevel(b.toShort(), (at(c, q.getCenterFreq(b.toShort()) / 1000) * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt()).toShort())
        q.enabled = c.any { it != 0 }
    }.onFailure { HomeLog.add("SOUND", "equalizer: ${it.message}") }.let { }

    private val scan = Runnable {
        val report = DockLink.call(app, "root", REPORT)?.takeIf { it.getBoolean("ok") }?.getString("out") ?: return@Runnable
        val now = sessions(report)
        (on.keys - now.keys - radio).forEach { on.remove(it)?.runCatching { release() } }
        now.keys.filter { it != radio }.forEach { attach(it) }
        playsMovie = now.any { it.value && it.key != radio }
    }

    fun state(): JSONObject = JSONObject().put("kind", if (playsMovie) "MOVIE" else "MUSIC").put("error", error).also { o ->
        Kind.values().forEach { k ->
            o.put(k.name, JSONObject().put("preset", preset(k)).put("bass", bass(k)).put("treble", treble(k))
                .put("presets", JSONArray(presets(k).map { JSONObject().put("id", it.id).put("label", it.label) })))
        }
    }
}
