package com.docunest.hike

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView

/** Google Maps' own website (satellite view), only with internet. Stays inside Google Maps: nothing else opens. */
class GoogleMapsActivity : Activity() {
    private lateinit var web: WebView
    override fun onUserInteraction() = Screen.touched(this)
    override fun onResume() { super.onResume(); Screen.touched(this) }
    override fun onPause() { Screen.left(this); super.onPause() }
    override fun onDestroy() { (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy(); super.onDestroy() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val lat = intent.getDoubleExtra("lat", 37.128); val lon = intent.getDoubleExtra("lon", -3.522)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                // all web views share one renderer: without this Android would end the whole app with it
                override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { finish(); return true }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val h = r.url.host.orEmpty(); val ok = r.url.scheme == "https" && (h.startsWith("consent.google.") || (Regex("(www|maps)\\.google\\.[a-z.]+").matches(h) && (h.startsWith("maps.") || r.url.path.orEmpty().startsWith("/maps"))))
                    return !ok
                }
            }
            loadUrl("https://www.google.com/maps/@?api=1&map_action=map&center=$lat%2C$lon&zoom=17&basemap=satellite")
        }
        val back = Button(this).apply { text = "✕  Atgal į žygį"; textSize = 17f; isAllCaps = false; setOnClickListener { finish() } }
        setContentView(FrameLayout(this).apply { addView(web); addView(back, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 30 }) })
    }
}

class VideoActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)   // the player itself keeps the screen on while it plays
        val v = VideoView(this); setContentView(FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); addView(v, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)) })
        v.setMediaController(MediaController(this)); v.setVideoURI(Uri.parse(intent.getStringExtra("uri"))); v.setOnCompletionListener { finish() }; v.start()
    }
}
