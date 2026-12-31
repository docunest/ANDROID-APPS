package com.docunest.dock.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONObject

/**
 * The engine over Waze's music button (owner, 2026-12-29: "I want to know only when something goes abnormal; the only thing interesting
 * to see is kilowatts"): the power it makes now and a bar for how hard it works. Temperatures stay out of sight until one is abnormal;
 * then the line under the number says which, the badge turns amber or red, and it's said once ([Rules]). Power comes from the car's torque
 * (raw 0A5), the bar is its share of the full 140 kW; without the raw feed it's an estimate, "~" (core/car/EngineModel.kt). Only while the engine runs and Waze is embedded. A tap opens the Car app.
 *
 * Where: Waze's top-right buttons sit at a fixed distance from its right edge (measured on the unit at the 720 default).
 * Change [RIGHT] / [TOP] if Waze moves them.
 */
class EngineBadge(private val act: Activity, parent: FrameLayout, private val read: () -> String?, private val tap: () -> Unit) {
    private val main = Handler(act.mainLooper)
    private val view = Face(act).apply { visibility = View.GONE; setOnClickListener { tap() }; contentDescription = "Engine power" }

    private class Face(c: Activity) : View(c) {
        var kw = 0; var about = false; var alarm: String? = null; var word = ""
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF()
        private val big = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val a = alarm
            val tone = when (a) { null -> Color.rgb(61, 220, 151); "hot" -> Color.rgb(255, 92, 92); else -> Color.rgb(242, 196, 107) }
            val ink = if (a == null) Color.WHITE else Color.rgb(9, 16, 26)
            r.set(1f, 1f, w - 1, h - 1); p.style = Paint.Style.FILL; p.color = if (a == null) Color.argb(225, 6, 10, 16) else tone
            c.drawRoundRect(r, h / 2, h / 2, p)
            p.typeface = big; p.color = ink
            // Abnormal: the number gives way to what's wrong.
            val y = if (a == null) h * 0.60f else h * 0.47f
            p.textSize = h * if (a == null) 0.56f else 0.42f; val n = (if (about) "~" else "") + kw; val nw = p.measureText(n)
            val unit = h * 0.30f; p.textSize = unit; val uw = p.measureText(" kW"); val x = (w - nw - uw) / 2
            c.drawText(" kW", x + nw, y, p); p.textSize = h * if (a == null) 0.56f else 0.42f; c.drawText(n, x, y, p)
            if (a != null) {
                p.textSize = h * 0.34f; val fit = w - h * 0.7f; val t = p.measureText(word); if (t > fit) p.textSize *= fit / t
                c.drawText(word, (w - p.measureText(word)) / 2, h * 0.84f, p)
            } else {
                val l = h * 0.45f; val t = h * 0.74f; val b = t + h * 0.10f
                p.color = Color.argb(70, 255, 255, 255); r.set(l, t, w - l, b); c.drawRoundRect(r, 4f, 4f, p)
                p.color = tone; r.right = l + (w - 2 * l) * (kw / com.docunest.dock.home.core.car.EngineModel.MAX_KW).coerceIn(0.0, 1.0).toFloat(); if (r.width() > 1) c.drawRoundRect(r, 4f, 4f, p)
            }
        }
    }
    private var zone: Rect? = null
    /** On the screen now: the video's strip then leaves its kW out, or there'd be two meters (owner, 2027-01-01). */
    @Volatile var shown = false; private set
    private val rules = Rules()

    init { parent.addView(view, FrameLayout.LayoutParams(1, 1)) }

    /** Waze's window moved or changed size. [shown] = the embedded Waze is the one there. */
    fun place(r: Rect?, shown: Boolean) {
        zone = if (shown) r?.let { Rect(it) } else null
        val z = zone ?: run { view.visibility = View.GONE; this.shown = false; return }
        // Screen pixels: the page is 1920 wide, the screen 1280 (2 for 3).
        val k = act.resources.displayMetrics.widthPixels / 1920f
        val lp = FrameLayout.LayoutParams((W * k).toInt(), (H * k).toInt())
        lp.leftMargin = (z.right - (RIGHT + W) * k).toInt(); lp.topMargin = (z.top + TOP * k).toInt()
        view.layoutParams = lp
    }

    private val tick = object : Runnable {
        override fun run() {
            Thread {
                val j = runCatching { JSONObject(read() ?: "null") }.getOrNull()
                main.post { show(j) }
            }.start()
            main.postDelayed(this, 1_000)
        }
    }
    fun start() { main.removeCallbacks(tick); main.post(tick) }
    fun stop() { main.removeCallbacks(tick) }

    private fun show(j: JSONObject?) {
        val live = j?.optBoolean("live") == true
        if (!live || zone == null) { view.visibility = View.GONE; shown = false; rules.off(); return }
        val oil = j!!.optDouble("oil"); val water = j.optDouble("coolant"); val measured = j.optBoolean("measured")
        val kw = j.optDouble("kw", 0.0); val load = j.optDouble("load", 0.0)
        val alarm = rules.step(SystemClock.elapsedRealtime(), oil, water, measured, load, j.optString("hot"), j.optDouble("rpm", 0.0))
        view.kw = Math.round(kw).toInt(); view.about = !j.optBoolean("kwMeasured"); view.alarm = alarm
        view.word = when (alarm) { null -> ""; "hot" -> if (water >= 110) "COOLANT ${water.toInt()}°" else "OIL ${oil.toInt()}°"; "oil" -> "OIL ${oil.toInt()}°"; "cold" -> "COLD ENGINE"; else -> "HARD WORK ${load.toInt()} %" }
        view.invalidate()
        rules.say?.let { Toast.makeText(act, it, Toast.LENGTH_LONG).show(); HomeLog.add("CAR", "engine: $it"); rules.say = null }
        view.visibility = View.VISIBLE; shown = true
    }

    /**
     * "Above average": hot (Heat says WARM or STOP), or hard work: load over 75 % for 20 s, or oil 15° over its own normal
     * (the running average while warm). Each is said once, again only after 10 min back to normal. Pure, tested.
     */
    class Rules {
        private var hardSince = -1L
        private var coldSince = -1L
        private var avgOil = Double.NaN
        private val activeAt = HashMap<String, Long>()
        var say: String? = null

        fun off() { hardSince = -1; coldSince = -1 }

        fun step(now: Long, oil: Double, water: Double, measured: Boolean, load: Double, hot: String, rpm: Double = 0.0): String? {
            if (load > 75) { if (hardSince < 0) hardSince = now } else hardSince = -1
            val hard = hardSince >= 0 && now - hardSince >= 20_000
            if (measured && oil < 50 && rpm > 3000) { if (coldSince < 0) coldSince = now } else coldSince = -1
            val warmOil = measured && !oil.isNaN() && oil > 80
            val over = warmOil && !avgOil.isNaN() && oil > avgOil + 15
            if (warmOil && !over) avgOil = if (avgOil.isNaN()) oil else avgOil + (oil - avgOil) * 0.002
            val now1 = when {
                hot == "STOP" || hot == "WARM" -> "hot"
                over -> "oil"
                hard -> "hard"
                coldSince >= 0 && now - coldSince >= 3_000 -> "cold"
                else -> null
            }
            if (now1 != null) {
                // Said again only after 10 min without it.
                val seen = activeAt[now1]
                if (seen == null || now - seen > 600_000) {
                    say = when (now1) {
                        "hot" -> "Engine hot: oil ${oil.toInt()}°, coolant ${water.toInt()}°. Ease off."
                        "oil" -> "Oil ${oil.toInt()}°, ${(oil - avgOil).toInt()}° over its normal ${avgOil.toInt()}°."
                        "cold" -> "Over 3,000 rpm with the oil at ${oil.toInt()}°. Ease off until it's warm."
                        else -> "Engine working hard: ${load.toInt()} % load for over 20 s."
                    }
                }
                activeAt[now1] = now
            }
            return now1
        }
    }

    companion object {
        /** In page pixels: from Waze's right edge to the badge's right edge (left of Waze's volume button), and from its top. */
        const val RIGHT = 100f
        const val TOP = 2f
        const val W = 230f
        const val H = 78f
    }
}
