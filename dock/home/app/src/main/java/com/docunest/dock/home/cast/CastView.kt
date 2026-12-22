package com.docunest.dock.home.cast

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView
import com.docunest.dock.home.HomeLog
import java.io.File
import java.security.SecureRandom
import kotlin.math.pow

/**
 * Video → Screen: the iPhone's or Mac's screen in Car home, over AirPlay. The car can be found on the Wi-Fi only while
 * this is open. The picture only comes in: touches don't go back to the phone.
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class CastView(private val activity: Activity) : FrameLayout(activity), SurfaceHolder.Callback, AirPlay.Out {
    private val surface = SurfaceView(activity)
    private val hint = TextView(activity)
    private val stats = TextView(activity)
    private val air = AirPlay(this)
    /** Starting and stopping the receiver, one after the other, never on the screen's thread. */
    private val io = HandlerThread("cast").apply { start() }.let { Handler(it.looper) }
    private var lock: WifiManager.MulticastLock? = null
    @Volatile private var video: VideoOut? = null
    @Volatile private var audio: AudioOut? = null
    @Volatile private var volume = 1f
    @Volatile private var closed = false
    @Volatile private var running = false
    @Volatile private var who = ""
    private var picW = 0
    private var picH = 0
    private var lastFrames = 0

    init {
        setBackgroundColor(Color.BLACK)
        surface.holder.addCallback(this)
        addView(surface, LayoutParams(-1, -1, Gravity.CENTER))
        hint.apply { setTextColor(0xFFE8EEF5.toInt()); textSize = 20f; gravity = Gravity.CENTER; setBackgroundColor(0xFF0B1017.toInt()); setPadding(40, 20, 40, 20) }
        addView(hint, LayoutParams(-1, -1))
        stats.apply { setTextColor(0xFFB8C4D2.toInt()); textSize = 13f; setBackgroundColor(0x99000000.toInt()); setPadding(12, 4, 12, 4); visibility = GONE }
        addView(stats, LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        setOnClickListener { stats.visibility = if (stats.visibility == GONE && picW > 0) VISIBLE else GONE }
        say("Starting…")
        post { tick.run() } // set below
    }

    private fun say(t: String) { hint.text = t; hint.visibility = VISIBLE }
    private fun waiting() = say("Ready for your iPhone or Mac\n\niPhone: Control Centre → Screen Mirroring → $NAME\nMac: Control Centre → Screen Mirroring → $NAME\n\nBoth must be on the same Wi-Fi as the car. The iPhone's own hotspot counts.")

    private val tick = object : Runnable {
        override fun run() {
            if (closed) return
            val v = video
            if (v != null && picW > 0) { stats.text = "$who · $picW×$picH · ${(v.frames - lastFrames).coerceAtLeast(0) / 2} fps" + if (v.dropped > 0) " · ${v.dropped} gaps" else ""; lastFrames = v.frames }
            postDelayed(this, 2000)
        }
    }

    override fun surfaceCreated(h: SurfaceHolder) { if (video == null) video = VideoOut(h.surface) { w, hh -> post { shape(w, hh) } }; io.post { begin() } }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) { video?.close(); video = null; io.post { end() }; picW = 0; if (!closed) say("Starting…") }

    private fun begin() {
        if (closed || running) return
        lock = (activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("cast").apply { setReferenceCounted(false); acquire() }
        val p = activity.getSharedPreferences("cast", Context.MODE_PRIVATE)
        // Any fixed address will do, marked as made up (locally administered): the phone remembers the car by it.
        val id = p.getString("id", null) ?: ByteArray(6).also { SecureRandom().nextBytes(it); it[0] = ((it[0].toInt() and 0xFC) or 2).toByte() }
            .joinToString(":") { "%02X".format(it) }.also { p.edit().putString("id", it).apply() }
        val mac = id.split(":").map { it.toInt(16).toByte() }.toByteArray()
        // The picture as large as this area is shaped, 720 high: sharp enough, and light on the Wi-Fi.
        val w = ((width.toLong() * 720 / height.coerceAtLeast(1)).toInt().coerceIn(640, 1920)) / 2 * 2
        val r = air.start(NAME, mac, id, File(activity.filesDir, "cast.pem").path, w, 720)
        running = r == 0
        HomeLog.add("CAST", if (running) "ready, asks for $w×720" else "start failed at step $r")
        post { if (!closed) { if (running) waiting() else say("Screen sharing didn't start (step $r). Close Video and try again.") } }
    }

    private fun end() {
        if (running) { running = false; air.stop() }
        audio?.close(); audio = null
        lock?.let { runCatching { it.release() } }; lock = null
    }

    /** The picture keeps its shape: an upright phone is narrow. */
    private fun shape(w: Int, h: Int) {
        if (closed) return
        HomeLog.add("CAST", "picture $w×$h")
        picW = w; picH = h; fit(); hint.visibility = GONE
        com.docunest.dock.home.radio.Radio.pause()
    }
    private fun fit() {
        if (picW <= 0 || width <= 0) return
        val (fw, fh) = Nal.fit(picW, picH, width, height)
        val p = surface.layoutParams as LayoutParams
        if (p.width != fw || p.height != fh) { p.width = fw; p.height = fh; surface.layoutParams = p }
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); post { fit() } }

    override fun video(data: ByteArray, timeUs: Long) { video?.push(data) }
    override fun audio(data: ByteArray, timeUs: Long) { audio?.push(data) }
    override fun size(hevc: Boolean, w: Int, h: Int) { HomeLog.add("CAST", "stream $w×$h${if (hevc) " HEVC" else ""}") }
    override fun audioFormat(type: Int) { val old = audio; audio = AudioOut(type).also { it.volume = volume }; old?.close() }
    override fun client(name: String, model: String) { who = name.ifBlank { model }; HomeLog.add("CAST", "connected: $model"); post { if (picW == 0) say("Connecting to $who…") } }
    override fun volume(db: Float) { volume = if (db <= -30f) 0f else 10.0.pow(db / 20.0).toFloat().coerceIn(0f, 1f); audio?.volume = volume }
    override fun stopped() { HomeLog.add("CAST", "stopped"); idle() }
    /** Network gone in the middle: start afresh, so the phone finds the car again. */
    override fun lost() { HomeLog.add("CAST", "connection lost"); idle(); io.post { if (!closed && running) { end(); begin() } } }
    private fun idle() { post { if (!closed) { picW = 0; stats.visibility = GONE; if (running) waiting() } }; io.post { audio?.close(); audio = null } }

    fun close() { if (closed) return; closed = true; removeCallbacks(tick); io.post { end(); io.looper.quitSafely() } }

    companion object { const val NAME = "Car home" }
}
