package com.docunest.dock.home

import android.app.Activity
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * A tiny engine readout over Waze's music button (owner, 2026-12-29): oil and coolant temperature, and the power the engine
 * makes now (kW, estimated: core/car/EngineModel.kt). No speed or rpm: the car already shows those. It turns amber and says
 * so once when the engine works harder or runs hotter than normal ([Rules]). Only while the engine runs and Waze is embedded.
 *
 * Where: Waze's top-right buttons sit at a fixed distance from its right edge (measured on the unit at the 720 default).
 * Change [RIGHT] / [TOP] if Waze moves them.
 */
class EngineBadge(private val act: Activity, parent: FrameLayout, private val read: () -> String?, private val tap: () -> Unit) {
    private val main = Handler(act.mainLooper)
    private val dp = act.resources.displayMetrics.density
    private val view = TextView(act).apply {
        setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textSize = 13f; gravity = Gravity.CENTER; includeFontPadding = false; setLineSpacing(0f, 0.95f)
        background = GradientDrawable().apply { cornerRadius = 999f; setColor(Color.argb(225, 6, 10, 16)); setStroke(2, Color.argb(90, 255, 255, 255)) }
        visibility = View.GONE
        setOnClickListener { tap() }
        contentDescription = "Engine"
    }
    private var zone: Rect? = null
    private val rules = Rules()

    init { parent.addView(view, FrameLayout.LayoutParams(1, 1)) }

    /** Waze's window moved or changed size. [shown] = the embedded Waze is the one there. */
    fun place(r: Rect?, shown: Boolean) {
        zone = if (shown) r?.let { Rect(it) } else null
        val z = zone ?: run { view.visibility = View.GONE; return }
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
            main.postDelayed(this, 2_000)
        }
    }
    fun start() { main.removeCallbacks(tick); main.post(tick) }
    fun stop() { main.removeCallbacks(tick) }

    private fun show(j: JSONObject?) {
        val live = j?.optBoolean("live") == true
        if (!live || zone == null) { view.visibility = View.GONE; rules.off(); return }
        val oil = j!!.optDouble("oil"); val water = j.optDouble("coolant"); val measured = j.optBoolean("measured")
        val kw = j.optDouble("kw", 0.0); val load = j.optDouble("load", 0.0)
        val t = { v: Double -> if (measured && !v.isNaN()) "${v.toInt()}°" else "–" }
        view.text = "OIL ${t(oil)}  H₂O ${t(water)}\n${kw.toInt()} kW · ${load.toInt()} %"
        val alarm = rules.step(SystemClock.elapsedRealtime(), oil, water, measured, load, j.optString("hot"))
        (view.background as GradientDrawable).setStroke(if (alarm != null) 5 else 2, when (alarm) { null -> Color.argb(90, 255, 255, 255); "hot" -> Color.rgb(255, 92, 92); else -> Color.rgb(242, 196, 107) })
        rules.say?.let { Toast.makeText(act, it, Toast.LENGTH_LONG).show(); HomeLog.add("CAR", "engine: $it"); rules.say = null }
        view.visibility = View.VISIBLE
    }

    /**
     * "Above average": hot (Heat says WARM or STOP), or hard work: load over 75 % for 20 s, or oil 15° over its own normal
     * (the running average while warm). Each is said once, again only after 10 min back to normal. Pure, tested.
     */
    class Rules {
        private var hardSince = -1L
        private var avgOil = Double.NaN
        private val activeAt = HashMap<String, Long>()
        var say: String? = null

        fun off() { hardSince = -1 }

        fun step(now: Long, oil: Double, water: Double, measured: Boolean, load: Double, hot: String): String? {
            if (load > 75) { if (hardSince < 0) hardSince = now } else hardSince = -1
            val hard = hardSince >= 0 && now - hardSince >= 20_000
            val warmOil = measured && !oil.isNaN() && oil > 80
            val over = warmOil && !avgOil.isNaN() && oil > avgOil + 15
            if (warmOil && !over) avgOil = if (avgOil.isNaN()) oil else avgOil + (oil - avgOil) * 0.002
            val now1 = when {
                hot == "STOP" || hot == "WARM" -> "hot"
                over -> "oil"
                hard -> "hard"
                else -> null
            }
            if (now1 != null) {
                // Said again only after 10 min without it.
                val seen = activeAt[now1]
                if (seen == null || now - seen > 600_000) {
                    say = when (now1) {
                        "hot" -> "Engine hot: oil ${oil.toInt()}°, coolant ${water.toInt()}°. Ease off."
                        "oil" -> "Oil ${oil.toInt()}°, ${(oil - avgOil).toInt()}° over its normal ${avgOil.toInt()}°."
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
