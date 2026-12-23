package com.docunest.dock.home.core

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * "A new version is ready" (owner, 2026-12-23: Car home updated itself in the middle of a drive, which looked like a crash).
 * Asked only for an app whose install closes what's on the screen (Car home), and only once the file is on the unit, so
 * "Install now" has nothing left to wait for. No answer in [SECONDS] = install: updates also arrive while driving, hands on the wheel.
 */
object UpdateAsk {
    enum class Answer { NOW, LATER, SKIP }
    const val SECONDS = 30
    const val LATER_MS = 30 * 60_000L

    /** May this build be offered now? Pure: tested. A clock that jumped back (the unit starts in 2023) doesn't block it for years. */
    fun due(build: Int, skipped: Int, laterBuild: Int, laterAt: Long, now: Long): Boolean =
        build != skipped && !(laterBuild == build && now - laterAt in 0 until LATER_MS)

    private fun sp(c: Context) = c.getSharedPreferences("core_update_ask", Context.MODE_PRIVATE)
    fun due(c: Context, pkg: String, build: Int) = sp(c).run {
        due(build, getInt("skip $pkg", 0), getInt("later $pkg", 0), getLong("laterAt $pkg", 0), System.currentTimeMillis())
    }

    /** Shows the card and waits for the answer. Not from the main thread. */
    fun ask(c: Context, pkg: String, name: String, version: String, build: Int): Answer {
        val app = c.applicationContext
        val main = Handler(Looper.getMainLooper()); val done = CountDownLatch(1)
        var answer = Answer.NOW; var how = "no answer in $SECONDS s"
        var box: LinearLayout? = null; var left = SECONDS
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        fun pick(a: Answer) { if (done.count > 0) { answer = a; how = "tapped"; done.countDown() } }
        main.post {
            val b = LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                background = rounded(Color.argb(245, 11, 18, 32), dp(18).toFloat(), Palette.BLUE, dp(2))
            }
            b.addView(app.label("$name $version is ready", 22f, bold = true))
            b.addView(app.label("The screen closes for about 5 seconds.", 16f, Palette.MUTED).apply { setPadding(0, dp(4), 0, dp(12)) })
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            val now = app.bigButton("", Palette.BLUE, 20f) { pick(Answer.NOW) }
            b.addView(now, LinearLayout.LayoutParams(full, app.dp(64)))
            val row = LinearLayout(app)
            row.addView(app.bigButton("In 30 min", Palette.CARD_HI, 17f) { pick(Answer.LATER) }, LinearLayout.LayoutParams(0, app.dp(58), 1f).apply { marginEnd = app.dp(10) })
            row.addView(app.bigButton("Skip it", Palette.CARD, 17f) { pick(Answer.SKIP) }, LinearLayout.LayoutParams(0, app.dp(58), 1f))
            b.addView(row, LinearLayout.LayoutParams(full, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = app.dp(10) })
            val p = WindowManager.LayoutParams(
                app.dp(380), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; x = app.dp(12) } // Waze's turn instruction is top left
            if (runCatching { wm.addView(b, p) }.isFailure) { how = "the card couldn't be shown"; done.countDown(); return@post }
            box = b
            object : Runnable {
                override fun run() {
                    if (done.count == 0L) return
                    if (left <= 0) { done.countDown(); return }
                    now.text = "Install now · ${left--}"
                    main.postDelayed(this, 1000)
                }
            }.run()
        }
        done.await(SECONDS + 10L, TimeUnit.SECONDS)
        main.post { box?.let { runCatching { wm.removeView(it) } } }
        when (answer) {
            Answer.LATER -> sp(app).edit().putInt("later $pkg", build).putLong("laterAt $pkg", System.currentTimeMillis()).apply()
            Answer.SKIP -> sp(app).edit().putInt("skip $pkg", build).apply()
            Answer.NOW -> {}
        }
        DebugLog.log("UPD", "$name $version is ready: $answer ($how)")
        return answer
    }
}
