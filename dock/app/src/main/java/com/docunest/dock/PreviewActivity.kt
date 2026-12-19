package com.docunest.dock

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 🧪 Test feature: the Car home design (dock/tools/preview, published to GitHub
 * Pages) full screen in a WebView — no browser bars, no login, nothing sent but
 * plain GETs. Every 2 s it asks whether the page changed (version.json hash,
 * else the page's ETag / Last-Modified) and reloads when it did. Offline it
 * keeps showing what it has. Back closes it.
 */
class PreviewActivity : Activity() {
    private lateinit var web: WebView
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var lastSeen: String? = null
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            io.execute {
                val v = runCatching { currentVersion() }.getOrNull()
                main.post {
                    if (!running) return@post
                    if (v != null) {
                        if (lastSeen != null && v != lastSeen) load()
                        lastSeen = v
                    }
                    main.postDelayed(this, CHECK_MS)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            // Links inside the page stay in this WebView (never open a browser).
            webViewClient = WebViewClient()
        }
        setContentView(web)
        load()
    }

    override fun onResume() {
        super.onResume()
        immersive()
        web.onResume()
        running = true
        main.removeCallbacks(tick)
        main.post(tick)
    }

    override fun onPause() {
        running = false
        main.removeCallbacks(tick)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        web.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Deprecated("Activity back handling")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else finish()
    }

    /** Fresh copy past every cache (GitHub Pages' CDN keeps pages for 10 min). */
    private fun load() = web.loadUrl("$PAGE?t=${System.currentTimeMillis()}")

    /** A string that changes whenever the published page changes; null = couldn't tell (offline). */
    private fun currentVersion(): String? {
        get("${PAGE}version.json?t=${System.currentTimeMillis()}")?.let { r ->
            runCatching { JSONObject(r.body).optString("hash") }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return "v:$it" }
        }
        // Fallback when version.json is missing: the page's own validators, else its body.
        val r = get("$PAGE?t=${System.currentTimeMillis()}") ?: return null
        return r.etag?.let { "e:$it" } ?: r.modified?.let { "m:$it" } ?: "b:${r.body.hashCode()}"
    }

    private class Got(val body: String, val etag: String?, val modified: String?)

    private fun get(url: String): Got? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 3000
            c.readTimeout = 3000
            c.useCaches = false
            c.setRequestProperty("Cache-Control", "no-cache")
            if (c.responseCode != 200) null
            else Got(c.inputStream.bufferedReader().use { it.readText() }, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
        } catch (_: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }

    private fun immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    companion object {
        const val PAGE = "https://docunest.github.io/ANDROID-APPS/dock-preview/"
        private const val CHECK_MS = 2000L
    }
}
