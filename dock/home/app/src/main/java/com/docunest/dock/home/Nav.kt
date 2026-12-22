package com.docunest.dock.home

import android.content.Context
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Backup navigation (owner, 2026-12-22): Waze can't work out a way without internet, this can. Only ever started by a
 * yes; once the internet works again the page asks whether to go back to Waze. Route: [Road]; turns: [Guide].
 */
class Nav(private val context: Context, private val offline: OfflineMaps) {
    class Dest(val title: String, val lat: Double, val lng: Double)

    private val road by lazy { Road(context, offline.roadDir) }
    private val offer = BackupOffer()
    @Volatile var dest: Dest? = null; private set
    /** The place last sent to Waze: what the backup would drive to. */
    @Volatile private var wanted: Dest? = null
    @Volatile private var guide: Guide? = null
    @Volatile private var version = 0
    @Volatile private var working = false
    @Volatile private var error: String? = null
    @Volatile private var retryAt = 0L
    @Volatile private var arrivedAt = 0L
    private var sent = -1
    private val course = Course()
    private val sp = context.getSharedPreferences("nav", Context.MODE_PRIVATE)
    @Volatile var mute = sp.getBoolean("mute", false); set(v) { field = v; sp.edit().putBoolean("mute", v).apply() }

    /** Waze got a destination: maybe the backup is needed. */
    fun chosen(title: String, lat: Double, lng: Double) { if (lat.isNaN() || lng.isNaN()) return; wanted = Dest(title, lat, lng); offer.chosen("$lat,$lng", now()) }
    fun refuse() = offer.refuse()
    fun stay() = offer.stay()
    private fun now() = System.currentTimeMillis()

    fun start(to: Dest? = wanted) {
        dest = to ?: return
        guide = null; error = null; arrivedAt = 0; retryAt = 0; version++; offer.started()
        HomeLog.add("NAV", "backup navigation to ${dest?.title}")
    }
    fun stop() { if (dest != null) HomeLog.add("NAV", "backup navigation ended"); dest = null; guide = null; error = null; version++; road.cancel(); voice?.stop() }

    /** The page was loaded again: it needs the line once more. */
    fun resend() { sent = -1 }

    /** Every second with the newest position. */
    fun tick(loc: Location?, speedKmh: Double, online: Boolean): JSONObject {
        val o = JSONObject(); val at = now(); val d = dest
        val ask = offer.tick(online, d != null, at)
        o.put("ask", ask.name.lowercase())
        if (ask == BackupOffer.Ask.BACKUP) wanted?.let { w -> o.put("to", w.title).put("ready", loc == null || offline.roadsFor(loc.latitude to loc.longitude, w.lat to w.lng)) }
        if (d == null) return o.put("on", false)
        o.put("on", true).put("to", d.title).put("dest", JSONArray().put(d.lat).put(d.lng)).put("mute", mute).put("working", working).put("error", error ?: JSONObject.NULL)
        if (loc == null) return o.put("error", "Waiting for GPS")
        val moved = course.fix(loc.latitude, loc.longitude)
        // Exactly 0 is what a GPS without a heading says.
        val bearing = if (speedKmh <= 5) null else if (loc.hasBearing() && loc.bearing != 0f) loc.bearing.toDouble() else moved
        val g = guide
        if (g == null) { if (!working && at > retryAt) work(loc, bearing, d); return o.put("v", version) }
        val n = g.fix(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy.toDouble() else 10.0, speedKmh, bearing, at)
        if (n.off && !working && at > retryAt) { retryAt = at + 10_000; work(loc, bearing, d) }
        n.say?.let { say(it) }
        if (n.arrived && arrivedAt == 0L) arrivedAt = at
        o.put("v", version).put("pos", JSONArray().put(n.lat).put(n.lng)).put("b", n.bearing ?: JSONObject.NULL).put("along", n.alongM).put("left", n.leftM).put("leftS", n.leftS)
            .put("off", n.off).put("arrived", n.arrived).put("speed", speedKmh)
        n.turn?.let { o.put("cmd", it.cmd).put("exit", it.exit).put("words", Guide.words(it)).put("m", n.turnM) }
        n.then?.let { o.put("thenCmd", it.cmd).put("thenExit", it.exit) }
        if (sent != version) {
            sent = version
            o.put("line", JSONArray().also { a -> for (i in g.route.lat.indices) a.put(JSONArray().put(Math.round(g.route.lat[i] * 1e6) / 1e6).put(Math.round(g.route.lng[i] * 1e6) / 1e6)) })
        }
        return o
    }

    private fun work(loc: Location, bearing: Double?, d: Dest) {
        working = true
        Thread {
            val t = now()
            try {
                val r = road.route(loc.latitude to loc.longitude, d.lat to d.lng, bearing?.toInt())
                if (dest === d) { val again = guide != null; guide = Guide(r); error = null; version++; if (again) say("New route") }
                HomeLog.add("NAV", "route: ${"%.1f".format(Locale.US, r.lengthM / 1000)} km, ${r.turns.size} turns, worked out in ${now() - t} ms")
            } catch (e: Throwable) { // out of memory on a very long way included
                val m = e.message.orEmpty()
                if (dest === d) error = when {
                    "not found" in m -> "The road data for this way isn't on the unit yet"
                    "terminated" in m -> null
                    e is OutOfMemoryError -> "Too far to work out here"
                    else -> "No way found: $m"
                }
                retryAt = now() + 20_000; HomeLog.add("NAV", "route failed: ${e.javaClass.simpleName} $m")
            }
            working = false
        }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    // ---- Voice, when the unit has one. The radio goes quieter meanwhile. ----
    private var voice: TextToSpeech? = null
    @Volatile private var voiceOk = false
    private var focus: AudioFocusRequest? = null
    private fun say(text: String) {
        if (mute) return
        val v = voice ?: TextToSpeech(context) { st ->
            voiceOk = st == TextToSpeech.SUCCESS && runCatching { voice!!.setLanguage(Locale.UK) >= 0 || voice!!.setLanguage(Locale.US) >= 0 }.getOrDefault(false)
            HomeLog.add("NAV", if (voiceOk) "voice ready" else "no voice on this unit: turns are only shown")
            if (voiceOk) speak(text)
        }.also { voice = it }
        if (voiceOk && v === voice) speak(text)
    }
    private fun speak(text: String) {
        val v = voice ?: return; val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val f = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build().also { focus = it }
        v.setAudioAttributes(attrs)
        v.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { am.abandonAudioFocusRequest(f) }
            @Deprecated("old API") override fun onError(id: String?) { am.abandonAudioFocusRequest(f) }
        })
        am.requestAudioFocus(f)
        v.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav")
    }
}
