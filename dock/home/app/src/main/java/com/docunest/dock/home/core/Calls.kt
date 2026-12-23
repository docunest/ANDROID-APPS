package com.docunest.dock.home.core

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A phone call as a small card at the top instead of the unit's full-screen page (owner, 2026-12-23), with
 * "Bluetooth off 3 / 5 min" ([BtPause]). Ten seconds into talking it shrinks to a pill; a tap opens it again.
 */
object Calls {
    enum class Show { NOTHING, RINGING, DIALLING, TALKING, PILL, PAUSED }
    private const val SHRINK_MS = 10_000L

    /** Pure: tested. [openedAt] = when the card was last opened; [closed] = ✕ for this call or this pause. */
    fun show(hfp: Int, paused: Boolean, closed: Boolean, now: Long, openedAt: Long): Show = when {
        paused -> if (closed) Show.NOTHING else Show.PAUSED // the call, if any, is on the phone now
        hfp !in 4..6 || closed -> Show.NOTHING
        hfp == 5 -> Show.RINGING
        hfp == 4 -> Show.DIALLING
        now - openedAt >= SHRINK_MS -> Show.PILL
        else -> Show.TALKING
    }
    fun clock(s: Int) = "${s / 60}:${"%02d".format(s % 60)}"

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var started = false
    private var view: View? = null
    private var shown = Show.NOTHING
    private var title: TextView? = null
    private var closed = false
    private var openedAt = 0L
    private var talkingAt = 0L
    private var was = 0 to false

    fun start(context: Context) {
        if (started || !GocBt.present()) return
        started = true
        val app = context.applicationContext
        BtPause.atStart(app)
        main.post(object : Runnable {
            override fun run() { runCatching { tick(app) }.onFailure { DebugLog.change("BT", "call card", it.toString().take(150)) }; main.postDelayed(this, 300) }
        })
    }

    /** The unit's own page goes only while ours can be shown. Worker thread, needs root. */
    fun ownPage(c: Context) { if (GocBt.present() && !GocBt.inCall(c)) CallScreen.set(c, off = Settings.canDrawOverlays(c)) }

    private fun tick(c: Context) {
        val now = SystemClock.elapsedRealtime()
        val hfp = GocBt.state.hfp; val paused = BtPause.on
        val call = if (hfp in 4..6) hfp else 0
        // A new call, answered, or a pause begun: the card opens (again).
        if (was != call to paused) {
            if (was.first == 0 || paused != was.second) closed = false
            if (call == 6 && was.first != 6) talkingAt = now
            openedAt = now
            was = call to paused
        }
        val want = show(hfp, paused, closed, now, openedAt)
        if (want != shown) { close(); if (want != Show.NOTHING) open(c, want); shown = want }
        title?.let { t -> text(want, now).let { if (t.text.toString() != it) t.text = it } }
    }

    private fun text(s: Show, now: Long): String {
        val who = GocBt.state.number ?: "Phone call"
        val time = clock(((now - talkingAt) / 1000).toInt())
        return when (s) {
            Show.RINGING -> "$who is calling"
            Show.DIALLING -> "Calling $who"
            Show.TALKING -> "$who · $time"
            Show.PILL -> "Call $time"
            Show.PAUSED -> "Bluetooth off · back in ${clock(BtPause.leftS())}"
            Show.NOTHING -> ""
        }
    }

    private fun send(cmd: String) = Thread { GocBt.send(cmd) }.start()
    private fun close() { view?.let { v -> runCatching { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } }; view = null; title = null }

    private fun open(c: Context, s: Show) {
        if (!Settings.canDrawOverlays(c)) return
        val d = c.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(240, 17, 24, 39), dp(18).toFloat(), Color.argb(70, 255, 255, 255), dp(1))
            setPadding(dp(16), dp(6), dp(6), dp(6))
        }
        val t = TextView(c).apply {
            textSize = 17f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(330)
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(12), 0); text = text(s, SystemClock.elapsedRealtime())
        }
        box.addView(t)
        fun button(label: String, color: Int, act: () -> Unit) = box.addView(TextView(c).apply {
            text = label; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; maxLines = 1
            background = rounded(color, dp(12).toFloat()); setPadding(dp(14), 0, dp(14), 0); minWidth = dp(48)
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).apply { marginStart = dp(6) })
        val green = Color.parseColor("#15803D"); val red = Color.parseColor("#B91C1C")
        when (s) {
            Show.PILL -> box.setOnClickListener { openedAt = SystemClock.elapsedRealtime() }
            Show.PAUSED -> button("On now", green) { BtPause.end() }
            else -> {
                if (s == Show.RINGING) button("Answer", green) { send("CE") }
                button(if (s == Show.RINGING) "Decline" else "Hang up", red) { send("CG") }
                BtPause.CHOICES.forEach { m -> button(if (m == BtPause.CHOICES[0]) "Bluetooth off $m min" else "$m min", Palette.CARD_HI) { BtPause.start(c, m) } }
            }
        }
        if (s != Show.PILL) button("✕", Palette.CARD) { closed = true }
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(8)
        }
        (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(box, p)
        view = box; title = t
    }
}
