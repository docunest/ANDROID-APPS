package com.docunest.dock.home.keyboard

import com.docunest.dock.home.HomeLog

/** The keyboard's log lines go to Car home's log (and from there into Dock's debug log). */
object KeyLog {
    private val last = HashMap<String, String>()
    fun log(tag: String, msg: String) = HomeLog.add(tag, msg)
    /** Only when [what] changed since the last time, like Dock's DebugLog.change. */
    fun change(tag: String, key: String, what: String, detail: String = "") {
        synchronized(last) { if (last[tag + key] == what) return; last[tag + key] = what }
        HomeLog.add(tag, "$key: $what${if (detail.isNotEmpty()) " ($detail)" else ""}")
    }
}

// The few drawing helpers the keyboard used from Dock's Ui.kt.
internal fun android.content.Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density).toInt()
internal fun android.view.View.dp(v: Number): Int = context.dp(v)
internal fun rounded(color: Int, radiusPx: Float, strokeColor: Int? = null, strokePx: Int = 0) = android.graphics.drawable.GradientDrawable().apply {
    setColor(color)
    cornerRadius = radiusPx
    if (strokeColor != null) setStroke(strokePx, strokeColor)
}
internal object Palette { val BLUE = android.graphics.Color.parseColor("#2E8BFF") }
