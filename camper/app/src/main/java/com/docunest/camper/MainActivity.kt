package com.docunest.camper

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * The kiosk: fullscreen web view of the UI served by CamperService on this phone. It is the HOME app, so it
 * comes back after every boot and on the Home button. It only draws; control lives in the service.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private val ui = Handler(Looper.getMainLooper())
    private val startUrl = "http://127.0.0.1:8080/"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Pause.on(this)) { Pause.openHike(this); finish(); return }
        CamperService.start(this)
        // Bluetooth scan for the diesel heater needs location on Android 11 (granted over adb on the Z1 anyway)
        val perms = if (Build.VERSION.SDK_INT >= 31) arrayOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT")
        else arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        // + the room dictaphone's microphone
        OwnerGrants.apply(this) // device owner: no Allow dialog for the mic and camera
        val wanted = perms + android.Manifest.permission.RECORD_AUDIO
        if (wanted.any { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }) requestPermissions(wanted, 1)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0A0C0F"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            isLongClickable = false
            setOnLongClickListener { true }
            isHapticFeedbackEnabled = false
            addJavascriptInterface(Bridge(), "CamperNative")
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    // the service may still be starting: try again shortly
                    if (request.isForMainFrame) ui.postDelayed({ view.loadUrl(startUrl) }, 2000)
                }
            }
        }
        setContentView(web)
        ui.postDelayed({ web.loadUrl(startUrl) }, 500)
    }

    override fun onResume() {
        super.onResume()
        if (Pause.on(this)) { finish(); return }
        hideBars()
        // Android 11 opens the microphone only for a service started from the foreground: restart it from here.
        CamperService.start(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        CamperService.start(this)   // re-declares the microphone type and starts recording if it was just allowed
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    @Deprecated("kiosk: Back does nothing on the home screen")
    override fun onBackPressed() {
        web.evaluateJavascript("window.camperBack && window.camperBack()", null)
    }

    /** Called from the page: real backlight control for night dimming (0..1, or -1 = system default). */
    inner class Bridge {
        @JavascriptInterface
        fun setBrightness(level: Float) {
            ui.post {
                val lp = window.attributes
                lp.screenBrightness = if (level < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else level.coerceIn(0.01f, 1f)
                window.attributes = lp
            }
        }

        @JavascriptInterface
        fun version(): String = BuildConfig.VERSION_NAME
    }
}
