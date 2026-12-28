package com.docunest.dock.home

import android.annotation.SuppressLint
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * v1's floating button, minimal, in v2 (owner, 2026-12-20): shown only while Waze is full screen
 * (Car home not in front, Waze the app in front), so the places sent to the car stay one tap away
 * when Waze ends up full screen. Tap: the last places (tap one = drive there with Waze) and
 * "Car home" (back to the home screen). Hidden again as soon as Car home is in front.
 *
 * Which app is in front comes from Android's usage events (Car home is granted GET_USAGE_STATS
 * through Dock once), not from a root command every few seconds.
 */
object FloatButton {
    /** Set by HomeActivity (onStart / onStop). */
    @Volatile var homeInFront = false

    private lateinit var app: Context
    private val ui = Handler(Looper.getMainLooper())
    private val bg by lazy { Handler(HandlerThread("float-button").apply { start() }.looper) }
    private var button: View? = null
    private var panel: View? = null
    private var foreground: String? = null
    private var wazeResumed = false
    private var eventsFrom = 0L
    private var granted = false

    fun start(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        eventsFrom = System.currentTimeMillis() - 60_000L
        bg.post(loop)
    }

    private val loop = object : Runnable {
        override fun run() {
            runCatching { check() }.onFailure { HomeLog.add("FLOAT", "check: ${it.javaClass.simpleName} ${it.message}") }
            bg.postDelayed(this, 1500)
        }
    }

    private fun check() {
        if (!granted) {
            granted = true // once per start; Dock's root allowlist takes "appops set <Car home> GET_USAGE_STATS allow"
            DockLink.root(app, "appops set ${app.packageName} GET_USAGE_STATS allow")
            // This button, and the card of a timer or alarm that rings (Alarms).
            if (!android.provider.Settings.canDrawOverlays(app)) DockLink.root(app, "appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        }
        val usm = app.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(eventsFrom, now)
        val e = UsageEvents.Event()
        @Suppress("DEPRECATION")
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> { if (e.packageName == Zone.WAZE) wazeResumed = true; if (e.packageName != app.packageName) foreground = e.packageName }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> if (e.packageName == Zone.WAZE) wazeResumed = false
            }
            eventsFrom = maxOf(eventsFrom, e.timeStamp + 1)
        }
        // Car home not in front, Waze running in front, and no other app opened over it since.
        val show = !homeInFront && wazeResumed && (foreground == null || foreground == Zone.WAZE)
        ui.post { if (show) showButton() else hideAll() }
    }

    // ---- Views (plain Android views: they must work while Car home's page is in the background) ----

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), app.resources.displayMetrics).toInt()

    private fun params(w: Int, h: Int, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; x = dp(8) }

    private fun round(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius.toFloat(); if (stroke != 0) setStroke(dp(2), stroke)
    }

    private val wm get() = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    @SuppressLint("SetTextI18n")
    private fun showButton() {
        if (button != null || panel != null) return
        val b = TextView(app).apply {
            text = "☰"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26f)
            gravity = Gravity.CENTER
            background = round(Color.argb(230, 46, 139, 255), dp(32), Color.argb(200, 255, 255, 255))
            contentDescription = "Places sent to the car"
            setOnClickListener { showPanel() }
        }
        if (runCatching { wm.addView(b, params(dp(64), dp(64))) }.isSuccess) {
            button = b
            HomeLog.add("FLOAT", "button shown (Waze full screen)")
        }
    }

    private fun hideAll() {
        button?.let { runCatching { wm.removeView(it) } }; button = null
        panel?.let { runCatching { wm.removeView(it) } }; panel = null
    }

    /** The last places sent to the car, newest first, from Dock's inbox. */
    private fun places(): List<JSONObject> = runCatching {
        val a = JSONArray(DockLink.call(app, "places")?.getString("json") ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("kind") != "bookmark" && !it.isNull("lat") && !it.optString("link").contains("youtu") }
            .sortedByDescending { it.optLong("created") }.take(6)
    }.getOrDefault(emptyList())

    @SuppressLint("SetTextI18n")
    private fun showPanel() {
        bg.post {
            val list = places()
            ui.post {
                button?.let { runCatching { wm.removeView(it) } }; button = null
                val box = LinearLayout(app).apply {
                    orientation = LinearLayout.VERTICAL
                    background = round(Color.argb(245, 10, 15, 22), dp(20), Color.argb(90, 255, 255, 255))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                }
                fun row(title: String, sub: String?, color: Int, onTap: () -> Unit) {
                    val r = LinearLayout(app).apply {
                        orientation = LinearLayout.VERTICAL
                        background = round(color, dp(14))
                        setPadding(dp(16), dp(10), dp(16), dp(10))
                        setOnClickListener { onTap() }
                    }
                    r.addView(TextView(app).apply { text = title; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f); maxLines = 1 })
                    if (!sub.isNullOrBlank()) r.addView(TextView(app).apply { text = sub; setTextColor(Color.rgb(182, 193, 206)); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); maxLines = 1 })
                    box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }
                if (list.isEmpty()) row("No places sent to the car yet", null, Color.argb(40, 255, 255, 255)) {}
                list.forEach { p ->
                    row(p.optString("title"), p.optString("address"), Color.argb(40, 255, 255, 255)) { go(p) }
                }
                row("⌂  Car home", null, Color.argb(220, 46, 139, 255)) { home() }
                row("Close", null, Color.argb(30, 255, 255, 255)) { hideAll() }
                if (runCatching { wm.addView(box, params(dp(380), -2)) }.isSuccess) panel = box
                // Gone by itself after 20 s (driving: no reason to keep it over Waze).
                ui.postDelayed({ if (panel === box) { runCatching { wm.removeView(box) }; panel = null } }, 20_000L)
            }
        }
    }

    /** Waze to the place (name, address and coordinates, as Car home's own links), and tell Dock it's opened. */
    private fun go(p: JSONObject) {
        hideAll()
        val q = listOf(p.optString("title"), p.optString("address")).filter { it.isNotBlank() }.joinToString(", ")
        val lat = p.optDouble("lat"); val lng = p.optDouble("lng")
        val url = "https://waze.com/ul?q=${android.net.Uri.encode(q)}&ll=$lat,$lng&navigate=yes"
        LastLink.keep(app, LastLink.place(p.optString("title"), p.optString("address"), lat, lng))
        runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(Zone.WAZE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { HomeLog.add("FLOAT", "Waze: ${it.message}") }
        HomeLog.add("FLOAT", "→ Waze: ${p.optString("title")}")
        bg.post { DockLink.call(app, "opened", p.optString("id")) }
    }

    private fun home() {
        hideAll()
        runCatching { app.startActivity(Intent(app, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
    }
}
