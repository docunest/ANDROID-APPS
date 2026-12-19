package lt.eb07.ponas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A real clock face for the home screen's top bar (owner 2026-12-19: the child learns the clock):
 * numbers 1–12, a short red hour hand and a long blue minute hand. Redraws every 20 s.
 */
class ClockView(ctx: Context) : View(ctx) {
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8D6E63"); style = Paint.Style.STROKE }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3E2723"); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BCAAA4") }
    private val hourHand = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E53935"); strokeCap = Paint.Cap.ROUND }
    private val minHand = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E88E5"); strokeCap = Paint.Cap.ROUND }
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3E2723") }
    private val tickRun = object : Runnable { override fun run() { invalidate(); postDelayed(this, 20_000) } }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tickRun) }
    override fun onDetachedFromWindow() { removeCallbacks(tickRun); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f - 2f
        val cx = width / 2f
        val cy = height / 2f
        rim.strokeWidth = r * 0.07f
        c.drawCircle(cx, cy, r, face)
        c.drawCircle(cx, cy, r - rim.strokeWidth / 2, rim)
        num.textSize = r * 0.32f
        for (i in 1..12) {
            val a = Math.toRadians(i * 30.0 - 90)
            c.drawText(i.toString(), cx + cos(a).toFloat() * r * 0.72f, cy + sin(a).toFloat() * r * 0.72f + num.textSize * 0.36f, num)
        }
        for (i in 0 until 60) if (i % 5 != 0) {
            val a = Math.toRadians(i * 6.0 - 90)
            c.drawCircle(cx + cos(a).toFloat() * r * 0.9f, cy + sin(a).toFloat() * r * 0.9f, r * 0.025f, tick)
        }
        val now = Calendar.getInstance()
        val m = now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f
        val h = (now.get(Calendar.HOUR) + m / 60f)
        val am = Math.toRadians(m * 6.0 - 90)
        val ah = Math.toRadians(h * 30.0 - 90)
        minHand.strokeWidth = r * 0.09f
        hourHand.strokeWidth = r * 0.13f
        c.drawLine(cx, cy, cx + cos(ah).toFloat() * r * 0.45f, cy + sin(ah).toFloat() * r * 0.45f, hourHand)
        c.drawLine(cx, cy, cx + cos(am).toFloat() * r * 0.74f, cy + sin(am).toFloat() * r * 0.74f, minHand)
        c.drawCircle(cx, cy, r * 0.09f, hub)
    }
}
