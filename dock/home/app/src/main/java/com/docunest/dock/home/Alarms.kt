package com.docunest.dock.home

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Timers and alarms from the clock page (owner, 2026-12-22). They ring over whatever is on screen, and end
 * with the unit's power: a restart forgets them (kept only per boot, so a Car home update or crash doesn't).
 */
object Alarms {
    /** [at]: a timer's end on the since-boot clock (a clock correction doesn't move it), an alarm's on the wall clock. */
    class Item(val id: Int, val timer: Boolean, val at: Long, val label: String, var ringing: Boolean = false)

    private const val MAX = 6
    /** Android was asleep or the clock jumped: something this late isn't worth ringing for any more. */
    private const val TOO_LATE_MS = 10 * 60_000L
    private val items = ArrayList<Item>()
    private var loaded = false
    private var nextId = 1

    private fun sp(c: Context) = c.getSharedPreferences("alarms", Context.MODE_PRIVATE)
    private fun boot(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0)

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val p = sp(c)
        if (p.getInt("boot", -1) != boot(c)) { p.edit().clear().apply(); return }
        nextId = p.getInt("next", 1)
        runCatching {
            val a = JSONArray(p.getString("items", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { o -> items += Item(o.getInt("id"), o.getBoolean("timer"), o.getLong("at"), o.getString("label")) }
        }
        items.toList().forEach { schedule(c, it) }
    }

    private fun save(c: Context) {
        val a = JSONArray()
        items.filter { !it.ringing }.forEach { a.put(JSONObject().put("id", it.id).put("timer", it.timer).put("at", it.at).put("label", it.label)) }
        sp(c).edit().putInt("boot", boot(c)).putInt("next", nextId).putString("items", a.toString()).apply()
    }

    @Synchronized
    fun addTimer(c: Context, minutes: Int) {
        load(c)
        val m = minutes.coerceIn(1, 24 * 60)
        add(c, Item(nextId++, true, SystemClock.elapsedRealtime() + m * 60_000L, AlarmTimes.minutes(m)))
    }

    @Synchronized
    fun addAlarm(c: Context, hour: Int, minute: Int) {
        load(c)
        val h = hour.coerceIn(0, 23); val m = minute.coerceIn(0, 59)
        add(c, Item(nextId++, false, AlarmTimes.next(System.currentTimeMillis(), h, m), "%02d:%02d".format(h, m)))
    }

    private fun add(c: Context, i: Item) {
        if (items.size >= MAX) { HomeLog.add("CLOCK", "already $MAX timers and alarms"); return }
        items += i
        save(c)
        schedule(c, i)
        HomeLog.add("CLOCK", "${if (i.timer) "timer" else "alarm"} ${i.label} set")
    }

    /** Cancel, or stop ringing. */
    @Synchronized
    fun remove(c: Context, id: Int) {
        load(c)
        val i = items.firstOrNull { it.id == id } ?: return
        items.remove(i)
        am(c).cancel(intent(c, id))
        save(c)
        if (i.ringing) Ringer.stop(c)
    }

    /** "+5 min" on the ringing card. */
    fun snooze(c: Context, id: Int) { remove(c, id); addTimer(c, 5) }

    /** For the clock page, soonest first: seconds left are counted here, on the right clock. */
    @Synchronized
    fun json(c: Context): JSONArray {
        load(c)
        val a = JSONArray()
        items.map { it to leftMs(it) }.sortedBy { it.second }.forEach { (i, left) ->
            a.put(JSONObject().put("id", i.id).put("timer", i.timer).put("label", i.label).put("left", maxOf(0L, (left + 999) / 1000)).put("ringing", i.ringing))
        }
        return a
    }

    private fun leftMs(i: Item) = i.at - if (i.timer) SystemClock.elapsedRealtime() else System.currentTimeMillis()

    private fun am(c: Context) = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private fun intent(c: Context, id: Int) = PendingIntent.getBroadcast(
        c, id, Intent(c, AlarmReceiver::class.java).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun schedule(c: Context, i: Item) {
        val type = if (i.timer) AlarmManager.ELAPSED_REALTIME_WAKEUP else AlarmManager.RTC_WAKEUP
        // Exact needs no permission on the unit (Android 10); newer Androids may refuse it: then as close as they allow.
        runCatching { am(c).setExactAndAllowWhileIdle(type, i.at, intent(c, i.id)) }
            .onFailure { am(c).setAndAllowWhileIdle(type, i.at, intent(c, i.id)) }
    }

    /** From [AlarmReceiver], main thread. */
    @Synchronized
    fun due(c: Context, id: Int) {
        load(c)
        val i = items.firstOrNull { it.id == id } ?: return
        if (i.ringing) return
        if (leftMs(i) < -TOO_LATE_MS) { HomeLog.add("CLOCK", "${i.label} is long past, not ringing"); remove(c, id); return }
        // One card at a time: what rang before is done.
        items.filter { it.ringing }.forEach { items.remove(it) }
        i.ringing = true
        save(c)
        HomeLog.add("CLOCK", "${if (i.timer) "timer" else "alarm"} ${i.label} rings")
        Ringer.ring(c, i)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Alarms.due(c.applicationContext, i.getIntExtra("id", -1))
}

/** Pure time rules (unit-tested). */
object AlarmTimes {
    /** The next [h]:[m] after [now]: today, or tomorrow if that has passed (by the calendar, so clock changes are right). */
    fun next(now: Long, h: Int, m: Int, c: Calendar = Calendar.getInstance()): Long {
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, m); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    fun minutes(m: Int): String = when {
        m < 60 -> "$m min"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

/** The sound and the card over everything (Waze, video, the KSW screens). */
@SuppressLint("StaticFieldLeak") // application context only
object Ringer {
    private const val RING_MS = 2 * 60_000L
    private const val RATE = 22_050
    private val main = Handler(Looper.getMainLooper())
    private var card: View? = null
    private var track: AudioTrack? = null
    private var focus: AudioFocusRequest? = null
    private var raisedFrom = -1
    private var raisedTo = -1

    fun ring(c: Context, i: Alarms.Item) = onMain {
        stopNow(c)
        show(c, i)
        sound(c)
        // Nobody there: silent after 2 min, the card stays.
        main.postDelayed(silence(c), RING_MS)
    }

    fun stop(c: Context) = onMain { stopNow(c) }

    private fun onMain(f: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) f() else main.post(f) }
    private var pending: Runnable? = null
    private fun silence(c: Context): Runnable { pending?.let { main.removeCallbacks(it) }; return Runnable { quiet(c) }.also { pending = it } }

    private fun stopNow(c: Context) {
        pending?.let { main.removeCallbacks(it) }
        quiet(c)
        card?.let { v -> runCatching { (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } }
        card = null
    }

    private fun quiet(c: Context) {
        track?.let { t -> runCatching { t.stop() }; t.release() }
        track = null
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focus?.let { am.abandonAudioFocusRequest(it) }
        focus = null
        com.docunest.dock.home.radio.Radio.duck(false)
        // The volume goes back, unless someone turned the knob meanwhile.
        if (raisedFrom >= 0 && am.getStreamVolume(AudioManager.STREAM_MUSIC) == raisedTo) runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, raisedFrom, 0) }
        raisedFrom = -1
    }

    /** On the music channel: the one the unit certainly plays through the car. Never silent because the music was. */
    private fun sound(c: Context) = runCatching {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build().also { am.requestAudioFocus(it) }
        com.docunest.dock.home.radio.Radio.duck(true)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC); val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val least = (max * 2 + 4) / 5
        if (cur < least) { raisedFrom = cur; raisedTo = least; am.setStreamVolume(AudioManager.STREAM_MUSIC, least, 0) }
        val pcm = chime()
        track = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build().apply {
                write(pcm, 0, pcm.size)
                setLoopPoints(0, pcm.size, -1)
                play()
            }
    }.onFailure { HomeLog.add("CLOCK", "sound: ${it.javaClass.simpleName} ${it.message}") }

    /** Three soft bells and a pause, 2 s, made here (no sound file or ringtone needed). */
    private fun chime(): ShortArray {
        val out = DoubleArray(RATE * 2)
        listOf(0.0 to 880.0, 0.22 to 1108.7, 0.44 to 1318.5).forEach { (at, hz) ->
            val from = (at * RATE).toInt()
            for (n in from until out.size) {
                val t = (n - from) / RATE.toDouble()
                out[n] += exp(-4.5 * t) * (sin(2 * PI * hz * t) + 0.35 * sin(4 * PI * hz * t)) * minOf(1.0, t * 200)
            }
        }
        val peak = out.maxOf { kotlin.math.abs(it) }
        // Fades out before the loop point: no click.
        return ShortArray(out.size) { n -> (out[n] / peak * 30_000 * minOf(1.0, (out.size - n) / 400.0)).toInt().toShort() }
    }

    private fun show(c: Context, i: Alarms.Item) {
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()
        fun round(color: Int, stroke: Int = 0) = GradientDrawable().apply { setColor(color); cornerRadius = dp(18).toFloat(); if (stroke != 0) setStroke(dp(2), stroke) }
        fun button(text: String, color: Int, f: () -> Unit) = TextView(c).apply {
            this.text = text; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
            background = round(color); setPadding(dp(28), 0, dp(28), 0); setOnClickListener { f() }
        }
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = round(Color.argb(247, 10, 15, 22), Color.argb(230, 242, 196, 107)); setPadding(dp(22), dp(14), dp(14), dp(14))
            addView(TextView(c).apply {
                text = if (i.timer) "Timer done: ${i.label}" else "Alarm ${i.label}"
                setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28f); setPadding(0, 0, dp(24), 0)
            })
            addView(button("+5 min", Color.rgb(40, 52, 68)) { Alarms.snooze(c, i.id) }, LinearLayout.LayoutParams(-2, dp(72)).apply { rightMargin = dp(10) })
            addView(button("Stop", Color.rgb(46, 139, 255)) { Alarms.remove(c, i.id) }, LinearLayout.LayoutParams(-2, dp(72)))
        }
        // Its real width: with "wrap content" Android squeezes a floating window to dialog width and Stop was cut off.
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val p = WindowManager.LayoutParams(
            minOf(box.measuredWidth, c.resources.displayMetrics.widthPixels), -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(24) }
        fun add() = runCatching { (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(box, p); card = box }
        add().onFailure { e ->
            // Not allowed to draw over other apps: get that through Dock's root and try once more. (The clock page has a Stop too.)
            HomeLog.add("CLOCK", "card: ${e.javaClass.simpleName} ${e.message}")
            Thread {
                DockLink.root(c, "appops set ${c.packageName} SYSTEM_ALERT_WINDOW allow")
                SystemClock.sleep(300)
                main.post { if (i.ringing && card == null) add().onFailure { HomeLog.add("CLOCK", "card again: ${it.message}") } }
            }.start()
        }
    }
}
