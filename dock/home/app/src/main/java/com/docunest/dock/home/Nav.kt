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

    // ---- With a caravan (owner, 2026-12-22): optional. The risky stretches are shown either way. ----
    @Volatile var caravan = sp.getBoolean("caravan", false); private set
    @Volatile private var rig = Rig(sp.getFloat("rigH", 2.7f).toDouble(), sp.getFloat("rigB", 2.3f).toDouble(), sp.getFloat("rigL", 12f).toDouble(), sp.getFloat("rigW", 3.5f).toDouble())
    fun caravan(on: Boolean) { if (on == caravan) return; caravan = on; sp.edit().putBoolean("caravan", on).apply(); HomeLog.add("NAV", "caravan mode ${if (on) "on" else "off"}"); again() }
    /** h | b | l | w: one step more or less. */
    fun size(what: Char, up: Boolean) {
        fun s(v: Double, step: Double, lo: Double, hi: Double) = (Math.round((v + if (up) step else -step) * 100) / 100.0).coerceIn(lo, hi)
        val r = rig
        rig = Rig(if (what == 'h') s(r.heightM, 0.05, 1.5, 4.0) else r.heightM, if (what == 'b') s(r.widthM, 0.05, 1.7, 2.6) else r.widthM, if (what == 'l') s(r.lengthM, 0.5, 6.0, 19.0) else r.lengthM, if (what == 'w') s(r.weightT, 0.1, 1.5, 7.5) else r.weightT)
        sp.edit().putFloat("rigH", rig.heightM.toFloat()).putFloat("rigB", rig.widthM.toFloat()).putFloat("rigL", rig.lengthM.toFloat()).putFloat("rigW", rig.weightT.toFloat()).apply()
        again()
    }
    /** The route once more with the new settings, a moment after the last tap. */
    private fun again() { if (dest != null) redoAt = now() + 1_500 }
    @Volatile private var redoAt = 0L
    /** For the menu behind a long press on Home. */
    fun menu(to: Dest?): JSONObject = JSONObject().put("on", dest != null).put("to", (dest ?: goal(to))?.title ?: JSONObject.NULL).put("caravan", caravan)
        .put("h", rig.heightM).put("b", rig.widthM).put("l", rig.lengthM).put("w", rig.weightT)
    /** Chosen in the menu: no questions about Waze, it was wanted. */
    fun byHand(to: Dest?) { start(goal(to)); if (dest != null) hand = true }
    @Volatile private var hand = false
    /** Where Waze is heading; what was sent from here only while Waze is still taking it in, or when it says nothing. */
    private fun goal(to: Dest?) = if (to == null || now() - wantedAt < 60_000) wanted ?: to else to
    @Volatile private var wantedAt = 0L
    /** Another place while this navigation runs. */
    fun next() { val h = hand; start(); hand = h }

    /** Waze got a destination: maybe the backup is needed. */
    fun chosen(title: String, lat: Double, lng: Double) { if (lat.isNaN() || lng.isNaN()) return; wanted = Dest(title, lat, lng); wantedAt = now(); offer.chosen("$lat,$lng", now()) }
    /** Something else than this place was chosen last. */
    fun other(lat: Double, lng: Double): Boolean = wanted?.let { Trip.distanceM(it.lat, it.lng, lat, lng) > 100 } ?: false
    fun refuse() = offer.refuse()
    fun stay() = offer.stay()
    private fun now() = System.currentTimeMillis()

    fun start(to: Dest? = wanted) {
        dest = to ?: return
        guide = null; error = null; arrivedAt = 0; retryAt = 0; redoAt = 0; version++; offer.started(); hand = false
        HomeLog.add("NAV", "backup navigation to ${dest?.title}")
    }
    fun stop() { if (dest != null) HomeLog.add("NAV", "backup navigation ended"); dest = null; guide = null; error = null; version++; road.cancel(); voice?.stop() }

    /** The page was loaded again: it needs the line once more. */
    fun resend() { sent = -1 }

    /** Every second with the newest position. */
    fun tick(loc: Location?, speedKmh: Double, online: Boolean, wazeGuiding: Boolean = false): JSONObject {
        val o = JSONObject(); val at = now(); val d = dest
        val ask = offer.tick(online, d != null, at, wazeGuiding).let { if (hand && it == BackupOffer.Ask.WAZE) BackupOffer.Ask.NONE else it }
        o.put("ask", ask.name.lowercase())
        if (ask == BackupOffer.Ask.BACKUP) wanted?.let { w -> o.put("to", w.title).put("ready", loc == null || offline.roadsFor(loc.latitude to loc.longitude, w.lat to w.lng)) }
        if (d == null) return o.put("on", false)
        o.put("on", true).put("to", d.title).put("dest", JSONArray().put(d.lat).put(d.lng)).put("mute", mute).put("caravan", caravan).put("working", working).put("error", error ?: JSONObject.NULL)
        if (loc == null) return o.put("error", "Waiting for GPS")
        val moved = course.fix(loc.latitude, loc.longitude)
        // Exactly 0 is what a GPS without a heading says.
        val bearing = if (speedKmh <= 5) null else if (loc.hasBearing() && loc.bearing != 0f) loc.bearing.toDouble() else moved
        val g = guide
        if (g == null) { if (!working && at > retryAt) work(loc, bearing, d); return o.put("v", version) }
        val n = g.fix(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy.toDouble() else 10.0, speedKmh, bearing, at)
        if (n.off && !working && at > retryAt) { retryAt = at + 10_000; work(loc, bearing, d) }
        if (redoAt in 1..at && !working) { redoAt = 0; work(loc, bearing, d, "") }
        n.say?.let { say(it) }
        if (n.arrived && arrivedAt == 0L) arrivedAt = at
        o.put("v", version).put("pos", JSONArray().put(n.lat).put(n.lng)).put("b", n.bearing ?: JSONObject.NULL).put("along", n.alongM).put("left", n.leftM).put("leftS", n.leftS)
            .put("off", n.off).put("arrived", n.arrived).put("speed", speedKmh)
        n.turn?.let { o.put("cmd", it.cmd).put("exit", it.exit).put("words", Guide.words(it)).put("m", n.turnM) }
        n.then?.let { o.put("thenCmd", it.cmd).put("thenExit", it.exit) }
        // Red ones already driven past don't count any more.
        val ahead = g.route.risks.filter { it.toM > n.alongM }
        o.put("red", ahead.count { it.red }).put("orange", ahead.count { !it.red })
        // A red one close by goes before the orange stretch the car is on.
        (ahead.firstOrNull { it.red && it.fromM - n.alongM < 500 } ?: ahead.firstOrNull { it.fromM - n.alongM < (if (it.red) 2_000 else 700) })?.let { o.put("risk", it.words).put("riskRed", it.red).put("riskM", max0(it.fromM - n.alongM)) }
        if (sent != version) {
            o.put("len", g.route.lengthM).put("risks", JSONArray().also { a -> g.route.risks.forEach { r -> a.put(JSONArray().put(Math.round(r.fromM)).put(Math.round(r.toM)).put(if (r.red) 1 else 0).put(r.words)) } })
            sent = version
            o.put("line", JSONArray().also { a -> for (i in g.route.lat.indices) a.put(JSONArray().put(Math.round(g.route.lat[i] * 1e6) / 1e6).put(Math.round(g.route.lng[i] * 1e6) / 1e6)) })
        }
        return o
    }

    private fun max0(m: Double) = if (m < 0) 0.0 else m

    private fun work(loc: Location, bearing: Double?, d: Dest, news: String = "New route") {
        working = true
        Thread {
            val t = now()
            try {
                val r = road.route(loc.latitude to loc.longitude, d.lat to d.lng, bearing?.toInt(), rig, caravan)
                if (dest === d) { val again = guide != null; guide = Guide(r); error = null; version++; if (again && news.isNotEmpty()) say(news) }
                HomeLog.add("NAV", "route: ${"%.1f".format(Locale.US, r.lengthM / 1000)} km, ${r.turns.size} turns, ${r.risks.count { it.red }} red + ${r.risks.count { !it.red }} orange${if (caravan) ", caravan" else ""}, worked out in ${now() - t} ms")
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
