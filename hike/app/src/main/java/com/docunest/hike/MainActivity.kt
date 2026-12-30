package com.docunest.hike

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/** The map screen: the shared web page (assets/hike, same files as MapPal's /hike) fed from this phone, no network needed. */
class MainActivity : Activity(), SensorEventListener {
    private lateinit var web: WebView
    private lateinit var tiles: Tiles
    private lateinit var db: Db
    @Volatile private var heading: Float? = null
    private val origin = "https://zygis.local"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        db = Db.get(this); tiles = Tiles(applicationContext)
        TrackService.prefs(this).edit().putBoolean("active", true).apply()
        val need = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (need.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(need, 1)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#EEF0EA"))
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.textZoom = 100
            isLongClickable = false; setOnLongClickListener { true }
            addJavascriptInterface(Bridge(), "HikeNative")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { Log.i("hike-web", "${m.messageLevel()} ${m.message()} @${m.sourceId()}:${m.lineNumber()}"); return true }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                    if (r.url.host == "zygis.local") serve(r.url.path.orEmpty(), r.url.getQueryParameter("s") != null) else null
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != "zygis.local"
                override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { recreate(); return true } // low memory: start the page again
            }
        }
        setContentView(web)
        Remote.page = this
        load()
    }
    /** Really on the screen: visible, not under the lock screen or the camera. */
    @Volatile var shown = false; private set
    fun runJs(code: String) = web.evaluateJavascript(code, null)

    /** Opens the page and watches that it comes up. */
    fun load() {
        ready = false; WebFiles.pick(this)
        web.loadUrl("$origin/hike/index.html"); watch()
    }
    /**
     * On 2026-12-29 a page opened again in the running app stayed empty for a quarter of an hour; a new process opened it at once.
     * So: 40 s on the screen without a page → start the app anew; again within 5 min → the downloaded page is bad, take the one inside.
     */
    private val stuck = Runnable {
        if (ready || !shown) return@Runnable   // off the screen it is not started: watched again when it is back (onResume)
        val p = TrackService.prefs(this); val now = System.currentTimeMillis(); val again = now - p.getLong("stuckAt", 0) in 0..300_000
        Log.e("hike", "page ${WebFiles.version} doesn't start, again: $again")
        if (again && WebFiles.downloaded) WebFiles.reject(this, WebFiles.version)
        if (again && now - p.getLong("stuckAt", 0) < 20_000) return@Runnable
        p.edit().putLong("stuckAt", now).commit(); Remote.restart(this)
    }
    private fun watch() { web.removeCallbacks(stuck); web.postDelayed(stuck, 40_000) }
    @Volatile private var ready = false

    private fun serve(path: String, small: Boolean): WebResourceResponse {
        val p = path.trim('/').split('/')
        val s: Pair<String, InputStream>? = runCatching {
            when (p[0]) {
                "tiles" -> tiles.get(p[1], p[2].toInt(), p[3].toInt(), p[4].toInt())?.let { (if (p[1] == "dem") "image/png" else "image/jpeg") to ByteArrayInputStream(it) }
                "photo" -> Cfg.photoFile(this, p[1].filter { it.isLetterOrDigit() || it == '-' }, small).takeIf { it.exists() }?.let { "image/jpeg" to it.inputStream() }
                "remote-photo" -> remotePhoto(p[1].filter { it.isLetterOrDigit() || it == '-' })?.let { "image/jpeg" to it.inputStream() }
                "hike" -> mime(path) to WebFiles.open(this, path.trim('/'))
                else -> null
            }
        }.getOrNull()
        return if (s == null) WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        else WebResourceResponse(s.first, if (s.first.startsWith("text") || s.first.contains("j")) "utf-8" else null, 200, "OK", mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to if (p[0] == "hike") "no-cache" else "max-age=86400"), s.second)
    }
    private fun remotePhoto(id: String): File? {
        val f = File(File(cacheDir, "remote").apply { mkdirs() }, "$id.jpg"); if (f.exists()) return f
        f.writeBytes(Net.request("${Cfg.url(this) ?: return null}/api/hike/photo/$id", Cfg.token(this))); return f
    }
    private fun mime(n: String) = when (n.substringAfterLast('.')) { "html" -> "text/html"; "js" -> "application/javascript"; "css" -> "text/css"; "json", "webmanifest" -> "application/json"; "jpg" -> "image/jpeg"; "png" -> "image/png"; else -> "application/octet-stream" }

    override fun onResume() {
        super.onResume(); shown = true; web.onResume(); web.resumeTimers(); bars(); if (!ready) watch()
        TrackService.send(this, "look"); Screen.touched(this); Screen.open(this); Screen.ask(this)
        val sm = getSystemService(SensorManager::class.java)
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        if (rot != null) sm.registerListener(this, rot, 100_000)
        else for (t in intArrayOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD)) sm.getDefaultSensor(t)?.let { sm.registerListener(this, it, 100_000) }
    }
    override fun onUserInteraction() = Screen.touched(this)
    override fun onPause() { shown = false; Screen.left(this); getSystemService(SensorManager::class.java).unregisterListener(this); web.onPause(); super.onPause() }
    override fun onDestroy() { if (Remote.page === this) Remote.page = null; (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy(); super.onDestroy() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, g: IntArray) { TrackService.start(this) }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) bars() }
    @Suppress("DEPRECATION") private fun bars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
    @Deprecated("home screen: Back only closes a card") override fun onBackPressed() { web.evaluateJavascript("window.hikeBack&&hikeBack()", null) }

    // compass, smoothed as a vector so 359° → 1° doesn't spin round
    private val m = FloatArray(9); private val o = FloatArray(3); private var g: FloatArray? = null; private var mag: FloatArray? = null; private var sx = 0.0; private var sy = 0.0
    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> { g = e.values.clone(); return }
            Sensor.TYPE_MAGNETIC_FIELD -> { mag = e.values.clone(); if (g == null || !SensorManager.getRotationMatrix(m, null, g, mag)) return }
            else -> SensorManager.getRotationMatrixFromVector(m, e.values)
        }
        SensorManager.getOrientation(m, o); val a = o[0].toDouble()
        sx = sx * 0.8 + Math.sin(a) * 0.2; sy = sy * 0.8 + Math.cos(a) * 0.2
        heading = ((Math.toDegrees(Math.atan2(sx, sy)) + 360) % 360).toFloat()
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit

    inner class Bridge {
        private val ctx: Context = applicationContext
        @JavascriptInterface fun info(): String {
            val bm = ctx.getSystemService(BatteryManager::class.java)
            return JSONObject().put("who", "Z1").put("version", BuildConfig.VERSION_NAME).put("online", Net.online(ctx)).put("battery", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                .put("gps", TrackService.fix?.let { JSONObject().put("lon", it.lon).put("lat", it.lat).put("alt", it.alt ?: JSONObject.NULL).put("acc", it.acc).put("t", it.t) } ?: JSONObject.NULL)
                .put("sats", TrackService.sats).put("recording", TrackService.recording(ctx)).put("ended", TrackService.prefs(ctx).getLong("ended", 0)).put("rest", TrackService.rest ?: JSONObject.NULL).put("heading", heading?.let { Math.round(it) } ?: JSONObject.NULL)
                .put("pending", db.count("point WHERE sent=0") + db.count("photo WHERE sent=0") + db.count("find WHERE sent=0")).put("photos", db.count("photo")).put("finds", "${db.count("find")}/${db.count("find WHERE gone=1")}")
                .put("lastSync", Sync.lastOk).put("othersAt", Sync.othersAt).put("pack", tiles.packed)
                .put("page", WebFiles.version).put("newPage", WebFiles.waiting(ctx)).put("update", Updater.status).toString()
        }
        @JavascriptInterface fun track(since: String): String = db.pointsAfter(since.toDoubleOrNull()?.toLong() ?: 0L).toString()
        @JavascriptInterface fun finds(): String = db.finds().toString()
        /** "Radau!": here, or where the page says when there is no GPS. */
        @JavascriptInterface fun mark(item: String, lon: Double, lat: Double) { val t = System.currentTimeMillis(); db.addFind("n-$item-$t", item, t, lon, lat); Sync.soon() }
        @JavascriptInterface fun unmark(id: String) { db.dropFind(id); Sync.soon() }
        @JavascriptInterface fun remoteAnswer(id: String, ok: Boolean, text: String) = Remote.answer(id, ok, text)
        @JavascriptInterface fun ready() { ready = true }
        @JavascriptInterface fun reload() { runOnUiThread { load() } }
        @JavascriptInterface fun others(): String = runCatching { Sync.othersFile(ctx).readText() }.getOrDefault("{}")
        @JavascriptInterface fun photos(): String = JSONArray().also { a ->
            db.photos().forEach { a.put(JSONObject().put("id", it.id).put("t", it.t).put("lon", it.lon ?: JSONObject.NULL).put("lat", it.lat ?: JSONObject.NULL).put("kind", it.kind).put("who", "Z1").put("local", true)) }
        }.toString()
        @JavascriptInterface fun camera() = go(Intent(ctx, CameraActivity::class.java))
        @JavascriptInterface fun play(id: String) { db.photos().firstOrNull { it.id == id }?.let { go(Intent(ctx, VideoActivity::class.java).putExtra("uri", it.uri)) } }
        @JavascriptInterface fun google(lon: Double, lat: Double) = go(Intent(ctx, GoogleMapsActivity::class.java).putExtra("lon", lon).putExtra("lat", lat))
        @JavascriptInterface fun wifi() = go(Intent(Settings.ACTION_WIFI_SETTINGS))
        @JavascriptInterface fun setRecording(on: Boolean) { TrackService.prefs(ctx).edit().putBoolean("recording", on).apply(); TrackService.start(ctx) }
        @JavascriptInterface fun setFine(on: Boolean) { TrackService.prefs(ctx).edit().putBoolean("fine", on).apply(); TrackService.live?.fine(on) }
        /** GPS sleeps until he walks or taps. */
        @JavascriptInterface fun pause(on: Boolean) { if (on) TrackService.send(ctx, "pause") else TrackService.start(ctx) }
        @JavascriptInterface fun syncNow() = Sync.soonAll()
        @JavascriptInterface fun backToCamper() {
            ctx.sendOrderedBroadcast(Intent("com.docunest.camper.RESUME").setComponent(ComponentName("com.docunest.camper", "com.docunest.camper.PauseReceiver")).addFlags(Intent.FLAG_RECEIVER_FOREGROUND), null, object : android.content.BroadcastReceiver() {
                // stop recording only once the camper app really answered
                override fun onReceive(c: Context, i: Intent) {
                    if (resultCode == 1) { TrackService.prefs(c).edit().putBoolean("active", false).apply(); c.stopService(Intent(c, TrackService::class.java)) }
                    else android.widget.Toast.makeText(c, "Nepavyko grąžinti kemperio ekrano", android.widget.Toast.LENGTH_LONG).show()
                }
            }, null, 0, null, null)
        }
        private fun go(i: Intent) { runOnUiThread { runCatching { startActivity(i) }.onFailure { Log.e("hike", "open", it) } } }
    }
}
