package com.docunest.dock.home

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Car home (Dock v2): the two-zone home screen of SPEC.md. The look is a page bundled in the APK
 * (assets/home/, built from tools/preview/src/Main.dc.html: same layout, colours and icon paths),
 * so it opens offline. This activity feeds it live data once a second and does what it asks
 * ([Bridge]): place the primary app, start fixing, volume, open apps, switch to Dock.
 *
 * Translucent window: the page leaves the primary zone see-through, and the primary app's
 * freeform window sits there ([Zone]).
 */
class HomeActivity : ComponentActivity() { // Compose (Video → FI) needs its lifecycle
    private lateinit var web: WebView
    private lateinit var zone: Zone
    private lateinit var embed: Embed
    /** Second window over the widget pages: Google Maps beside the map (Explore), video apps (Video). */
    private lateinit var beside: Zone
    private var video: VideoWeb? = null
    /** Video → FI: the films of filmai.in (fi/). */
    private var films: com.docunest.dock.home.fi.ui.FiView? = null
    /** Video → Screen: the iPhone's or Mac's screen (cast/). */
    private var cast: com.docunest.dock.home.cast.CastView? = null
    private lateinit var rootView: android.widget.FrameLayout
    private lateinit var engine: EngineBadge
    /** The car's live reading EngineBadge last got (each second): also for the video player's strip. */
    @Volatile private var carLast: String? = null
    private var zoneRect: Rect? = null
    private lateinit var tripWatch: TripWatch
    private val main = Handler(Looper.getMainLooper())
    private val io = Handler(HandlerThread("home-io").apply { start() }.looper)
    private val radioIo = Handler(HandlerThread("home-radio-dir").apply { start() }.looper)
    private var started = false
    private var pushCount = 0
    private var tripStarted = false
    @Volatile private var dockTrip: JSONObject? = null
    private var routeKey = ""
    /** The page has (re)loaded: what is sent only when it changes goes out again. */
    @Volatile private var resend = false
    @Volatile private var restartAt = 0L
    @Volatile private var restartStep = ""
    /** WebView settings may only be read on the main thread: kept here for background requests. */
    private var userAgent = "DockCarHome/${BuildConfig.VERSION_NAME}"
    private var pathSentSize = -1
    private var campCheckAt = System.currentTimeMillis() - 13 * 60_000L
    private var drivesSyncAt = System.currentTimeMillis() - 9 * 60_000L // first backup/restore a minute after start
    private var fixing: String? = null
    private var fixingAt = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HomeLog.context = applicationContext
        BootTrace.mark("Car home's screen created")
        Weather.dir = java.io.File(cacheDir, "weather")
        com.docunest.dock.home.radio.Radio.init(this)
        Sound.init(this)
        zone = Zone(this)
        tripWatch = TripWatch(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Always the whole screen, also while another window has focus (Google Maps beside the map,
        // a freeform app): system bars coming back must not shrink the page, or the zones and the
        // windows placed on them stop matching.
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        if (android.os.Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        // …and the bars must not push the page in either (the window kept its size, the content didn't).
        @Suppress("DEPRECATION")
        window.decorView.setOnApplyWindowInsetsListener { v, insets -> v.onApplyWindowInsets(insets.replaceSystemWindowInsets(0, 0, 0, 0)) }
        web = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            // OpenStreetMap asks apps to say who they are.
            settings.userAgentString = settings.userAgentString + " DockCarHome/${BuildConfig.VERSION_NAME} (+https://github.com/docunest/ANDROID-APPS)"
            userAgent = settings.userAgentString
            TileCache.init(this@HomeActivity, userAgent)
            // Once: the WebView's own cache may hold OSM "Access blocked" pictures from before.
            getSharedPreferences("home", MODE_PRIVATE).let { sp -> if (!sp.getBoolean("webCacheCleared1", false)) { clearCache(true); sp.edit().putBoolean("webCacheCleared1", true).apply() } }
            // Long press is the page's own (Home = restart the map): no text selection menu.
            setOnLongClickListener { true }
            isHapticFeedbackEnabled = false
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            // Map tiles come from the unit's own store when there's no signal (TileCache).
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? =
                    TileCache.intercept(request.url.toString())
            }
            if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                    if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR || BuildConfig.DEBUG) HomeLog.add("PAGE", "${m.message()} @${m.lineNumber()}")
                    return true
                }
            }
            addJavascriptInterface(Bridge(), "Host")
            loadUrl("file:///android_asset/home/index.html")
        }
        val root = android.widget.FrameLayout(this)
        rootView = root
        beside = Zone(this, raise = true)
        root.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        // Primary zone, phase 2: the app embedded on our own display; else the freeform window.
        embed = Embed(this, root) { _ -> zoneRect?.let { zone.place(it, embed.pkg ?: zone.pkg) } }
        engine = EngineBadge(this, root, { DockLink.call(this, "car", "")?.getString("json").also { carLast = it } }) {
            web.evaluateJavascript("window.openPanel&&openPanel('Car')", null)
        }
        setContentView(root)
        immersive()
        io.post { hiddenApis(); keyboardOnce() }
        embed.onStarted = { restoreRoute() }
        HomeLog.add("HOME", "Car home ${BuildConfig.VERSION_NAME} started")
        // Film downloads left over from before a restart go on.
        main.postDelayed({ com.docunest.dock.home.fi.Fi.of(this).startDownloads() }, 30_000)
        main.postDelayed({ driveFrom(intent) }, 4000)
        FloatButton.start(this) // places one tap away when Waze ends up full screen
    }

    /** "Drive" on the card of a place sent from a phone (core/CoreService). */
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); driveFrom(intent)
        // The home button: the first page, whatever was open here.
        // Also Android's own Home key (Car home is the launcher): the car's button arrives as that when the unit passes it on.
        val home = intent.action == com.docunest.dock.home.core.HomeButton.ACTION ||
            (intent.action == Intent.ACTION_MAIN && (intent.hasCategory(Intent.CATEGORY_HOME) || intent.hasCategory(Intent.CATEGORY_LAUNCHER)))
        if (home) { HomeLog.add("KEY", "home button: back to the first page"); web.evaluateJavascript("window.homeKey && homeKey()", null) }
    }
    private fun driveFrom(i: Intent?) {
        if (i?.action == ACTION_PLAY) {
            i.action = null
            val l = JSONObject().put("url", i.getStringExtra("url").orEmpty()).put("title", i.getStringExtra("title").orEmpty()).put("created", 0).put("opened", 0)
            web.evaluateJavascript("(function(){var l=Panels.sentLinks([$l])[0];if(l&&l.kind==='yt')Panels.playSent(l)})()", null)
            i.getStringExtra("id")?.takeIf { it.isNotEmpty() }?.let { Bridge().placeOpened(it) }
            return
        }
        if (i?.action != ACTION_DRIVE) return
        i.action = null // not again when Android recreates the screen
        val id = i.getStringExtra("id").orEmpty()
        Bridge().navigate(i.getStringExtra("title").orEmpty(), i.getStringExtra("address").orEmpty(), i.getDoubleExtra("lat", Double.NaN), i.getDoubleExtra("lng", Double.NaN))
        if (id.isNotEmpty()) Bridge().placeOpened(id)
    }

    override fun onStart() {
        super.onStart()
        started = true
        FloatButton.homeInFront = true
        if (!tripStarted) { tripStarted = true; tripWatch.start() }
        main.post(tick)
    }

    override fun onStop() {
        android.webkit.CookieManager.getInstance().flush() // the Video browser's logins survive a restart
        started = false
        FloatButton.homeInFront = false
        main.removeCallbacks(tick)
        engine.stop()
        tripWatch.save() // keeps counting while another app is in front; stops when Car home closes
        films?.pause()
        backAfterDvr()
        main.postDelayed({ embed.check(true) {} }, 700) // covered by Waze that Android threw full screen? Back into its area
        super.onStop()
    }

    /**
     * DVR opened from Car home's menu: its back button makes the KSW unit go "home", which is the KSW
     * launcher, not Car home (owner, 2026-12-21). For 15 min after the DVR button, when the KSW launcher
     * comes over Car home, Car home comes back to the front.
     */
    @Volatile private var dvrAt = 0L
    private fun backAfterDvr() {
        if (dvrAt == 0L || android.os.SystemClock.elapsedRealtime() - dvrAt > 15 * 60_000L || isFinishing) return
        io.postDelayed({
            val top = DockLink.root(this, "dumpsys activity activities").orEmpty()
                .lineSequence().firstOrNull { "mResumedActivity" in it }.orEmpty()
            if ("com.wits.ksw/" !in top) return@postDelayed
            HomeLog.add("HOME", "DVR closed → back to Car home")
            main.post {
                runCatching { (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(taskId, 0) }
                runCatching { startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            }
        }, 800)
    }

    override fun onDestroy() {
        tripWatch.stop()
        tripStarted = false
        videoKeys(false) // the wheel goes back to the radio
        video?.close()
        films?.close()
        cast?.close()
        super.onDestroy()
    }

    /**
     * Embedding's touch forwarding is a hidden API: Android allows it once hidden_api_policy=1
     * (SPEC §5, set through Dock's root). The policy is read when a process starts, so Car home
     * restarts itself once after setting it.
     */
    private fun hiddenApis() {
        val now = android.provider.Settings.Global.getString(contentResolver, "hidden_api_policy")
        if (now == "1") return
        val sp = getSharedPreferences("home", MODE_PRIVATE)
        if (DockLink.root(this, "settings put global hidden_api_policy 1") == null) return
        if (sp.getBoolean("restartedForHiddenApis", false)) return
        sp.edit().putBoolean("restartedForHiddenApis", true).commit()
        HomeLog.add("EMBED", "hidden_api_policy=1 set — restarting Car home once")
        val pi = android.app.PendingIntent.getActivity(this, 1, Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_IMMUTABLE)
        (getSystemService(ALARM_SERVICE) as android.app.AlarmManager).set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
        main.post { finishAndRemoveTask(); android.os.Process.killProcess(android.os.Process.myPid()) }
    }

    /**
     * After a cold start (car switched on) Waze comes up without its route: if Dock knows where the
     * trip was going (Waze's own destination, under 6 h old and not reached), send Waze there again.
     * Only once Waze can use it ([Restore]): sent without internet it is lost (on the car, 2026-12-22).
     */
    private var routeRestored = false
    private fun restoreRoute() {
        if (routeRestored) return
        routeRestored = true
        io.postDelayed({ restoreStep(android.os.SystemClock.elapsedRealtime(), null) }, 1500)
    }

    /** Dock has checked that the internet answers ("not checked yet" isn't enough here). */
    private fun online() = DockLink.status(this)?.let { it.getBoolean("wifiConnected") && it.getBoolean("internet") } ?: false

    private fun restoreStep(since: Long, told: JSONObject?) {
        val t = DockLink.call(this, "trip")?.getString("json")?.let { runCatching { JSONObject(it) }.getOrNull() }
        val d = t?.optJSONObject("dest") ?: return
        // Another destination since the start: that one counts.
        if (told != null && (navi.other(d.getDouble("lat"), d.getDouble("lng")) || d.optString("title") != told.optString("title"))) return
        val here = tripWatch.last
        val step = Restore.step(
            System.currentTimeMillis(), d.optLong("at"), online(), here != null && !here.isFromMockProvider,
            here?.let { Trip.distanceM(it.latitude, it.longitude, d.getDouble("lat"), d.getDouble("lng")) },
            android.os.SystemClock.elapsedRealtime() - since,
        )
        when (step) {
            Restore.Step.DROP -> HomeLog.add("HOME", "Waze started fresh: ${d.optString("title")} is reached or old, not sent again")
            Restore.Step.SEND -> {
                HomeLog.add("HOME", "Waze started fresh: back to ${d.optString("title")}")
                Bridge().navigate(d.optString("title"), "", d.getDouble("lat"), d.getDouble("lng"))
            }
            Restore.Step.WAIT -> {
                if (told == null) {
                    HomeLog.add("HOME", "Waze started fresh: ${d.optString("title")} waits for internet and GPS")
                    // No internet: the page can offer the backup navigation there meanwhile.
                    navi.chosen(d.optString("title"), d.getDouble("lat"), d.getDouble("lng"))
                }
                io.postDelayed({ restoreStep(since, d) }, 1000)
            }
        }
    }

    private val kbId by lazy { android.content.ComponentName(this, com.docunest.dock.home.keyboard.DockKeyboard::class.java).flattenToShortString() }
    private fun currentKeyboard() = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()

    /**
     * The keyboard moved here from Dock (owner: "only in v2"): switch to it once by itself, and give
     * it the car's controller log for the iDrive. Settings can switch back to the previous keyboard.
     */
    private fun keyboardOnce() {
        DockLink.root(this, "pm grant $packageName android.permission.READ_LOGS")
        val sp = getSharedPreferences("home", MODE_PRIVATE)
        if (sp.getBoolean("keyboardSet", false) || currentKeyboard() == kbId) return
        if (useKeyboard(true)) sp.edit().putBoolean("keyboardSet", true).apply()
    }

    /** True when Android now uses the asked keyboard (`ime` says ok even when it refuses: read it back). */
    private fun useKeyboard(ours: Boolean): Boolean {
        val sp = getSharedPreferences("home", MODE_PRIVATE)
        val target = if (ours) kbId else sp.getString("previousKeyboard", "").orEmpty()
        if (target.isEmpty()) return false
        val before = currentKeyboard()
        if (ours && before.isNotEmpty() && before != kbId && !before.startsWith("com.docunest.dock/")) sp.edit().putString("previousKeyboard", before).apply()
        if (ours) DockLink.root(this, "ime enable $kbId")
        DockLink.root(this, "ime set $target")
        val ok = currentKeyboard() == target
        HomeLog.add("KEY", "keyboard → $target: ${if (ok) "in use" else "Android refused (now ${currentKeyboard()})"}")
        return ok
    }

    /** Primary zone at [r] with [pkg]: embedded first, the freeform window when embedding failed. */
    private fun placeZone(r: Rect, pkg: String) {
        zoneRect = Rect(r)
        if (embed.failed == null) embed.place(r, pkg) else zone.place(r, pkg)
        engine.place(r, embed.failed == null && pkg == "com.waze")
    }

    override fun onResume() {
        super.onResume()
        engine.start()
        immersive()
    }

    /** Very little memory left: a hidden Google Maps goes first (it comes back with the next place). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val v = gmap ?: return
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || v.visibility == View.VISIBLE) return
        rootView.removeView(v); v.destroy(); gmap = null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** Back closes the page's open panel; it never leaves Car home by accident. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (films?.back() == true) return
        if (films != null && onBackPressedDispatcher.hasEnabledCallbacks()) { onBackPressedDispatcher.onBackPressed(); return }
        web.evaluateJavascript("window.hostBack && hostBack()", null)
    }

    /** Steering wheel and other media keys reach the radio even when the page has focus. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        com.docunest.dock.home.radio.Radio.mediaKey(event) || super.dispatchKeyEvent(event)

    private val tick = object : Runnable {
        override fun run() {
            if (!started) return
            io.post { safePush() }
            main.postDelayed(this, 1000)
        }
    }

    /** The campsite the car is parked in counts as used, also when nobody navigated to it: id and when last seen there. */
    private fun campHere(raw: String, loc: android.location.Location?): Pair<String, Long>? {
        val sp = getSharedPreferences("home", MODE_PRIVATE)
        if (loc != null && (!loc.hasSpeed() || loc.speed < 1.5f)) runCatching {
            val a = JSONArray(raw)
            BookmarkList.campHere((0 until a.length()).map { BookmarkList.place(a.getJSONObject(it)) }, loc.latitude, loc.longitude)
        }.getOrNull()?.let { sp.edit().putString("campId", it).putLong("campAt", System.currentTimeMillis()).apply() }
        return sp.getString("campId", null)?.let { it to sp.getLong("campAt", 0L) }
    }

    private val offline by lazy { OfflineMaps(applicationContext).also { m -> m.onChange = { OfflineTiles.open(application, m.installed()) }; m.onChange?.invoke() } }
    private val load by lazy { Load(applicationContext) }
    private val navi by lazy { Nav(applicationContext, offline) }
    private val explore by lazy { Explore(this) }
    private val exploreIo by lazy { Handler(HandlerThread("home-explore").apply { start() }.looper) }
    @Volatile private var exploreTrip: Explore.Trip2? = null
    @Volatile private var exploreBusy = false
    private var claudeSaves = 0
    @Volatile private var exploreAsked = 0L
    private fun deviceName() = if (android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.PRODUCT.contains("sdk")) "emulator" else "car"

    /** Google Maps' website in Explore's own column: one place's card with photos, hours and reviews. */
    private var gmap: WebView? = null
    private val appNames = HashMap<String, String>()

    /** [push], but an error there is logged instead of closing Car home. */
    @Volatile private var clockKnown = false
    @Volatile private var clockAsking = false

    private fun safePush() = runCatching { push() }.onFailure { HomeLog.add("HOME", "update failed: ${it.javaClass.simpleName} ${it.message}") }

    /** Builds the live state (on the io thread: HomeLink is a call into Dock) and hands it to the page. */
    private fun push() {
        val s = JSONObject()
        val st = DockLink.status(this)
        val dock = JSONObject().put("reachable", st != null).put("running", st?.getBoolean("dockRunning") ?: false).put("own", DockLink.own)
        if (st == null) dock.put("error", DockLink.lastError ?: "")
        s.put("dock", dock)
        val wifiLevel = st?.getString("wifi")
        val wifiBars = Levels.wifiBars(wifiLevel, st?.getInt("rssi") ?: 0)
        val ws = Levels.wifiState(wifiLevel, st?.getBoolean("btModule") == true, st?.getBoolean("btPhone") == true, st?.getBoolean("kicking") == true,
            st?.getBoolean("kickNotBack") == true, st?.getBoolean("btPaused") == true, st?.getLong("downS") ?: -1,
            if (st?.containsKey("cell") == true) st.getBoolean("cell") else null)
        s.put("wifi", JSONObject()
            .put("state", ws.state).put("why", ws.why).put("text", ws.text).put("downS", st?.getLong("downS") ?: -1)
            .put("bars", wifiBars).put("known", wifiLevel != null)
            .put("word", Levels.word(wifiBars, wifiLevel != null))
            .put("label", st?.getString("wifiLabel") ?: "Not reachable")
            .put("ssid", st?.getString("ssid") ?: "")
            .put("detail", st?.let { "${it.getString("ssid") ?: "no network"} · ${it.getInt("rssi")} dBm · ${it.getString("link") ?: ""}" } ?: "")
            .put("verdict", st?.getString("verdict") ?: ""))
        val gpsLevel = st?.getString("gps")
        val gpsBars = Levels.gpsBars(gpsLevel)
        s.put("gps", JSONObject()
            .put("bars", gpsBars).put("known", gpsLevel != null)
            .put("word", Levels.word(gpsBars, gpsLevel != null))
            .put("label", st?.getString("gpsLabel") ?: "Not reachable")
            .put("detail", st?.let { b ->
                val acc = if (b.containsKey("gpsAccuracyM")) "±${b.getFloat("gpsAccuracyM").toInt()} m" else "no fix"
                val age = if (b.containsKey("gpsFixAgeMs")) "${b.getLong("gpsFixAgeMs") / 1000} s ago" else ""
                "$acc $age".trim()
            } ?: "")
            .put("fixing", st?.getBoolean("gpsFixing") ?: false)
            .put("summary", st?.getString("gpsSummary") ?: ""))
        s.put("fixing", if (fixing != null && System.currentTimeMillis() - fixingAt < 120_000) fixing else JSONObject.NULL)

        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        s.put("vol", JSONObject().put("cur", am.getStreamVolume(AudioManager.STREAM_MUSIC)).put("max", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)))

        val now = System.currentTimeMillis()
        val trip = tripWatch.trip
        val loc = tripWatch.last
        // The averages, counted in every way the page offers; the pace for Explore and the arrival uses the driving one.
        val avgs = Trip.Count.values().associateWith { trip.averages(now, it) }
        val avg15 = avgs.getValue(Trip.Count.DRIVE).second.takeIf { !it.isNaN() } ?: 0.0
        // Where Waze is heading (Dock reads it from Waze), every 5 s.
        if (pushCount % 4 == 0) load.tick()
        // Waze closed or crashed: no black map area until somebody restarts it (seen on the emulator, 2026-12-22).
        if (pushCount % 10 == 9 && restartAt == 0L) embed.check(false) { routeRestored = false }
        s.put("load", load.state)
        if (pushCount++ % 5 == 0) dockTrip = DockLink.call(this, "trip")?.getString("json")?.let { runCatching { JSONObject(it) }.getOrNull() }
        val dt = dockTrip
        val dest = dt?.optJSONObject("dest")
        val leftM = dt?.takeIf { it.has("leftM") }?.optDouble("leftM")
            ?: if (dest != null && tripWatch.last != null) Trip.distanceM(tripWatch.last!!.latitude, tripWatch.last!!.longitude, dest.getDouble("lat"), dest.getDouble("lng")) * 1.25 else null
        // Arrival: the route's own duration for what's left, else the 15-min average (60 km/h when parked).
        val etaMs = leftM?.let { left ->
            val len = dt?.optDouble("lengthM") ?: 0.0
            val dur = dt?.optDouble("durationS") ?: Double.NaN
            val secs = if (len > 0 && !dur.isNaN()) dur * left / len else left / (maxOf(avg15, 60.0) / 3.6)
            now + (secs * 1000).toLong()
        }
        s.put("trip", JSONObject()
            .put("drivenKm", trip.drivenM / 1000.0)
            .put("speed", trip.speedKmh)
            .put("avgs", JSONObject().also { o -> avgs.forEach { (k, v) -> o.put(k.name.lowercase(), JSONArray().put(if (v.first.isNaN()) JSONObject.NULL else v.first).put(if (v.second.isNaN()) JSONObject.NULL else v.second)) } })
            .put("startedAt", trip.startedAt)
            .put("leftKm", leftM?.div(1000.0) ?: JSONObject.NULL)
            .put("eta", etaMs ?: JSONObject.NULL)
            .put("dest", dest ?: JSONObject.NULL))
        if (resend) { resend = false; routeKey = ""; pathSentSize = -1 }
        dt?.optJSONArray("route")?.let { r ->
            val key = "${r.length()} ${r.optJSONArray(0)} ${r.optJSONArray(r.length() - 1)}"
            if (key != routeKey) { routeKey = key; s.put("route", r); s.put("routeEnd", dt?.optJSONArray("end") ?: JSONObject.NULL) }
        } ?: run { if (routeKey != "") { routeKey = ""; s.put("route", JSONArray()) } }
        s.put("restart", JSONObject().put("active", restartAt > 0).put("secs", if (restartAt > 0) (now - restartAt) / 1000 else 0).put("step", restartStep))
        s.put("radio", com.docunest.dock.home.radio.Radio.state())
        s.put("sound", Sound.state())
        if (loc != null) {
            com.docunest.dock.home.radio.Radio.position = loc.latitude to loc.longitude
            s.put("pos", JSONArray().put(loc.latitude).put(loc.longitude).put(if (loc.hasBearing()) loc.bearing.toDouble() else JSONObject.NULL))
            s.put("sun", sun(loc.latitude, loc.longitude, now))
            val to = dest?.let { it.optDouble("lat") to it.optDouble("lng") }?.takeIf { !it.first.isNaN() && !it.second.isNaN() }
            Tide.state(this, to?.first ?: loc.latitude, to?.second ?: loc.longitude, to != null, sunCache!!.second.getLong("dayStart"), now, userAgent)?.let { s.put("tide", it) }
        }
        // Offline maps: what the car's surroundings, the way and the destination need.
        val ssid = st?.getString("ssid")
        val online = st == null || (st.getBoolean("wifiConnected") && (!st.containsKey("internet") || st.getBoolean("internet")))
        TileCache.online = online
        com.docunest.dock.home.radio.Radio.netSays = if (st == null) null else online
        if (loc != null && pushCount % 5 == 1) {
            val ends = listOfNotNull(loc.latitude to loc.longitude, dest?.let { it.getDouble("lat") to it.getDouble("lng") })
            // Only what's still ahead: the route kept in Dock may have begun in another country.
            val line = dt?.optJSONArray("route")?.takeIf { dest != null }?.let { r -> (0 until r.length()).map { r.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } } }.orEmpty()
            val way = ExploreRule.Way.ahead(line, loc.latitude, loc.longitude)?.let { w -> (0 until w.size step maxOf(1, w.size / 20)).map { w.lat[it] to w.lng[it] } }.orEmpty()
            offline.tick(ends, way, online, ssid)
        }
        s.put("online", online).put("offline", offline.state)
        s.put("nav", navi.tick(loc, trip.speedKmh, online, st?.getBoolean("wazeGuiding") == true))
        // Explore: checked places in, position and missing hours out.
        if (loc != null) {
            val line = if (dest != null) dt?.optJSONArray("route")?.let { r -> (0 until r.length()).map { r.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } } }.orEmpty() else emptyList()
            val t = Explore.Trip2(loc.latitude, loc.longitude, if (loc.hasBearing() && trip.speedKmh > 8) loc.bearing.toDouble() else null, trip.speedKmh, avg15, line,
                dest?.let { Triple(it.getDouble("lat"), it.getDouble("lng"), it.optString("title", "Destination")) }, etaMs)
            exploreTrip = t
            st?.getInt("claudeSaves", 0)?.let { n -> if (n > claudeSaves) explore.wanted = true; claudeSaves = n }
            if (!exploreBusy && explore.due(t, now - exploreAsked < 60_000L)) {
                exploreBusy = true
                Thread {
                    runCatching {
                        val api = DockLink.call(this, "api") ?: return@runCatching
                        explore.sync(api.getString("url")?.trimEnd('/') ?: return@runCatching, api.getString("token") ?: return@runCatching, deviceName(), t)
                        main.post { web.evaluateJavascript("window.Explore && Explore.fresh()", null) }
                    }.onFailure { HomeLog.add("EXPLORE", "sync: ${it.javaClass.simpleName} ${it.message}") }
                    exploreBusy = false
                }.start()
            }
        }
        // Drive history (Drives): the page fetches a part when its version moves.
        Drives.tick()
        s.put("drv", JSONObject().put("p", Drives.pastVer).put("t", Drives.todayVer))
        if (now - drivesSyncAt > 10 * 60_000L && Drives.pastVer > 0) {
            drivesSyncAt = now
            Thread {
                runCatching {
                    val api = DockLink.call(this, "api") ?: return@Thread
                    Drives.sync(api.getString("url")?.trimEnd('/') ?: return@Thread, api.getString("token") ?: return@Thread, deviceName())
                }.onFailure { HomeLog.add("DRIVES", "sync: ${it.javaClass.simpleName} ${it.message}") }
            }.start()
        }
        if (trip.path.size != pathSentSize) {
            pathSentSize = trip.path.size
            val step = maxOf(1, trip.path.size / 300)
            val arr = JSONArray()
            trip.path.forEachIndexed { i, f -> if (i % step == 0 || i == trip.path.size - 1) arr.put(JSONArray().put(f.lat).put(f.lon)) }
            s.put("path", arr)
        }
        // Status bar weather: at the destination from arrival to arrival + 3 h, else here for the next 3 h.
        val wx = if (dest != null && etaMs != null) Weather.pill(dest.getDouble("lat"), dest.getDouble("lng"), etaMs, etaMs + 3 * 3_600_000L, userAgent)?.let { it to "destination" }
            else null
        (wx ?: loc?.let { l -> Weather.pill(l.latitude, l.longitude, now, now + 3 * 3_600_000L, userAgent)?.let { it to "here" } })?.let { (p, where) ->
            s.put("weather", JSONObject().put("icon", p.icon).put("short", p.short).put("note", p.note).put("where", where))
        }
        // Much higher ground ahead (or around) with worse weather: on the weather pill, the maps and the weather page.
        loc?.let { l -> HeightWatch.tick(l.latitude, l.longitude, if (dest != null) dt?.optJSONArray("route") else null, dt?.optDouble("alongM")?.takeIf { !it.isNaN() }, userAgent) }
        s.put("height", HeightWatch.alert?.json() ?: JSONObject.NULL)
        // Which campsite the car stands in (Bookmarks: the one used last), looked at every 15 min.
        if (loc != null && now - campCheckAt > 15 * 60_000L) {
            campCheckAt = now
            DockLink.call(this, "places")?.getString("json")?.let { campHere(it, loc) }
        }
        val zPkg = if (embed.failed == null) embed.pkg ?: zone.pkg else zone.pkg
        val zMethod = if (embed.failed == null && embed.pkg != null) embed.method else zone.method
        s.put("zone", JSONObject().put("pkg", zPkg).put("method", zMethod).put("embedded", embed.active).put("start", if (embed.steps.running) "" else embed.steps.summary())
            .put("name", appNames.getOrPut(zPkg) { runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(zPkg, 0)).toString() }.getOrDefault(zPkg) }))
        s.put("log", JSONArray(HomeLog.tail(12)))
        if (dest != null) dt?.optJSONArray("route")?.let { r ->
            val pts = (0 until r.length()).map { r.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } }
            TileCache.prefetchTrip(this, pts, dest.getDouble("lat") to dest.getDouble("lng"))
        }
        s.put("kb", JSONObject().put("ours", currentKeyboard() == kbId).put("current", currentKeyboard())
            .put("canGoBack", getSharedPreferences("home", MODE_PRIVATE).getString("previousKeyboard", "").orEmpty().isNotEmpty()))
        s.put("version", BuildConfig.VERSION_NAME)
        s.put("alarms", Alarms.json(this))
        val js = "window.onHost && onHost(" + JSONObject.quote(s.toString()) + ")"
        main.post { if (started) web.evaluateJavascript(js, null) }
    }

    /**
     * YouTube in the Video browser: the steering wheel's play/pause and previous/next go to the
     * player (through the page), and a media session of our own makes sure the keys reach Car home.
     */
    private var videoSession: android.media.session.MediaSession? = null
    private fun videoKeys(on: Boolean) {
        val r = com.docunest.dock.home.radio.Radio
        if (!on) {
            r.keyHook = null
            videoSession?.let { it.isActive = false; it.release() }
            videoSession = null
            return
        }
        r.keyHook = { code -> ytKey(code) }
        if (videoSession == null) videoSession = android.media.session.MediaSession(this, "CarHomeVideo").apply {
            setCallback(object : android.media.session.MediaSession.Callback() {
                override fun onPlay() { ytKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                override fun onPause() { ytKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                override fun onSkipToNext() { ytKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }
                override fun onSkipToPrevious() { ytKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                override fun onMediaButtonEvent(i: Intent): Boolean {
                    @Suppress("DEPRECATION") val e = i.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return super.onMediaButtonEvent(i)
                    return if (e.action == android.view.KeyEvent.ACTION_DOWN) ytKey(e.keyCode) else true
                }
            })
            setPlaybackState(android.media.session.PlaybackState.Builder()
                .setActions(android.media.session.PlaybackState.ACTION_PLAY_PAUSE or android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT or android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(android.media.session.PlaybackState.STATE_PLAYING, 0, 1f).build())
            isActive = true
        }
    }

    /** One wheel key → the YouTube page: its own buttons when it has them, else the video element / keyboard shortcuts. */
    private fun ytKey(code: Int): Boolean {
        films?.let { return it.key(code) }
        if (video == null) return false
        val what = when (code) {
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT, android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "next"
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> "prev"
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK,
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> "toggle"
            else -> return false
        }
        main.post { video?.key(what) }
        return true
    }

    /** The last place sent to the car (Dock's list): the newest one opened or sent. */
    private fun lastSentPlace(): JSONObject? = runCatching {
        val a = JSONArray(DockLink.call(this, "places")?.getString("json") ?: return null)
        (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.isNull("lat") }
            .maxByOrNull { maxOf(it.optLong("opened"), it.optLong("created")) }
    }.getOrNull()

    private fun videoApps(): String {
        val pm = packageManager
        val known = listOf("com.google.android.youtube", "org.videolan.vlc", "com.netflix.mediaclient", "com.amazon.avod.thirdpartyclient", "com.disney.disneyplus",
            "tv.twitch.android.app", "com.mxtech.videoplayer.ad", "com.google.android.apps.youtube.kids", "com.teamsmart.videomanager.tv", "app.revanced.android.youtube")
        val arr = JSONArray()
        known.forEach { p -> pm.getLaunchIntentForPackage(p)?.let { arr.put(JSONObject().put("pkg", p).put("name", pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString())) } }
        return arr.toString()
    }

    /** Today's sunrise, sunset and the sun's height through the day (every 15 min) for the clock page. */
    private var sunCache: Pair<String, JSONObject>? = null
    private fun sun(lat: Double, lon: Double, now: Long): JSONObject {
        val cal = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val start = cal.timeInMillis
        val key = "$start ${"%.1f".format(lat)} ${"%.1f".format(lon)}"
        sunCache?.takeIf { it.first == key }?.let { return it.second }
        val d = Sun.day(lat, lon, start)
        val elev = JSONArray()
        for (i in 0..96) elev.put(Math.round(Sun.elevation(lat, lon, start + i * 15 * 60_000L) * 10) / 10.0)
        val o = JSONObject().put("dayStart", start).put("rise", d.riseMs ?: JSONObject.NULL).put("set", d.setMs ?: JSONObject.NULL)
            .put("polar", d.polar ?: JSONObject.NULL).put("elev", elev)
        sunCache = key to o
        return o
    }

    /** What the page may ask for. Runs on WebView's binder thread: hop to io/main as needed. */
    inner class Bridge {
        /** The primary zone's rectangle in page pixels (after the page's own scaling) × devicePixelRatio. */
        @JavascriptInterface
        fun zone(l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            val loc = IntArray(2)
            main.post {
                web.getLocationOnScreen(loc)
                val rect = Rect((l * dpr).toInt() + loc[0], (t * dpr).toInt() + loc[1], (r * dpr).toInt() + loc[0], (b * dpr).toInt() + loc[1])
                placeZone(rect, embed.pkg ?: zone.pkg)
            }
        }

        /**
         * The page over Waze (a place's map while a finger scans Bookmarks), Waze running on underneath: the page
         * is see-through except where it draws, so it only has to be the upper view. False = Waze gets the touches back.
         */
        @JavascriptInterface
        fun overMap(on: Boolean) {
            main.post {
                if (on && embed.active) { web.bringToFront(); video?.toFront(); gmap?.bringToFront() } else if (!on) embed.view.bringToFront()
            }
        }

        /** What a long press on Home shows. [lat]/[lng]: where the trip goes, when nothing was sent from here. */
        @JavascriptInterface
        fun navMenu(title: String, lat: Double, lng: Double): String = navi.menu(tripDest(title, lat, lng)).put("link", LastLink.get(this@HomeActivity)?.let { LastLink.name(it) } ?: JSONObject.NULL).toString()
        private fun tripDest(title: String, lat: Double, lng: Double) = if (lat.isNaN() || lng.isNaN()) null else Nav.Dest(title.ifBlank { "the destination" }, lat, lng)

        /** The offline navigation on demand, also with internet (owner, for trying it). */
        @JavascriptInterface
        fun navByHand(title: String, lat: Double, lng: Double) { navi.byHand(tripDest(title, lat, lng)) }

        @JavascriptInterface fun caravan(on: Boolean) { navi.caravan(on) }
        /** "h+", "l-": the height, width (b), length or weight of car and caravan a step up or down. */
        @JavascriptInterface fun caravanSize(what: String) { if (what.length == 2) navi.size(what[0], what[1] == '+') }

        /** Backup navigation: yes | no (the question without internet), waze | stay (the one after), stop, mute. */
        @JavascriptInterface
        fun nav(what: String) {
            when (what) {
                "yes" -> navi.start()
                "no" -> navi.refuse()
                "stay" -> navi.stay()
                "stop" -> navi.stop()
                "mute" -> navi.mute = !navi.mute
                "waze" -> navi.dest?.let { d -> navi.stop(); toWaze(d.title, "", d.lat, d.lng) }
            }
        }

        /** Driven to from Bookmarks: opened in Dock and MapPal, and the trip's destination. */
        @JavascriptInterface
        fun placeOpened(id: String) { io.post { DockLink.call(this@HomeActivity, "opened", id) } }

        /** "This is a campsite" / "not a campsite", the owner's word over MapPal's guess. */
        @JavascriptInterface
        fun placeCamp(id: String, camp: Boolean) {
            HomeLog.add("HOME", "owner: $id is ${if (camp) "" else "not "}a campsite")
            io.post { DockLink.call(this@HomeActivity, "category", "$id ${if (camp) "camp" else "other"}") }
        }

        // ---- Claude on the unit (core/ClaudeCar): the page asks, the background part runs it. ----
        private fun claudeContext(page: String) = JSONObject().put("screen", page).put("camper", runCatching { navi.menu(null) }.getOrNull() ?: JSONObject())
        @JavascriptInterface fun claudeAsk(prompt: String, page: String) { io.post { DockLink.call(this@HomeActivity, "claudeAsk", JSONObject().put("prompt", prompt).put("context", claudeContext(page)).toString()) } }
        @JavascriptInterface fun claudeListen(page: String) { io.post { DockLink.call(this@HomeActivity, "claudeListen", claudeContext(page).toString()) } }
        @JavascriptInterface fun claudeWarm() { io.post { DockLink.call(this@HomeActivity, "claudeWarm") } }
        @JavascriptInterface fun claudeStop() { io.post { DockLink.call(this@HomeActivity, "claudeStop") } }
        @JavascriptInterface fun claudeCancel() { io.post { DockLink.call(this@HomeActivity, "claudeCancel") } }
        @JavascriptInterface fun tests(): String = DockLink.call(this@HomeActivity, "tests")?.getString("json") ?: "{}"
        @JavascriptInterface fun testRun(id: String) { io.post { DockLink.call(this@HomeActivity, "testRun", id) } }
        @JavascriptInterface fun testStop(id: String) { io.post { DockLink.call(this@HomeActivity, "testStop", id) } }
        @JavascriptInterface fun switchSet(key: String, on: Boolean) { io.post { DockLink.call(this@HomeActivity, "switchSet", "$key ${if (on) "on" else "off"}") } }
        @JavascriptInterface fun claudeState(): String = DockLink.call(this@HomeActivity, "claudeState")?.getString("json")?.let { j -> runCatching { Explore.openWords(j) }.getOrDefault(j) } ?: "{\"state\":\"off\"}"
        @JavascriptInterface fun ready() { resend = true; BootTrace.mark("Car home's page drawn") }
        @JavascriptInterface fun tapPrimary() { if (!embed.active) zone.bringToFront() else main.post { embed.reopen() } }

        @JavascriptInterface
        fun setPrimary(pkg: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            io.post { Frozen.wake(this@HomeActivity, pkg); main.post { placeZone(rectOf(l, t, r, b, dpr), pkg) } }
        }

        @JavascriptInterface fun apps(): String = AppList.json(this@HomeActivity)
        /** Moves when an app was added, removed or updated: only then the page reads the list again. */
        @JavascriptInterface fun appsVer(): Int = AppList.version(this@HomeActivity)

        /** Menu "DVR": the car's camera video, as the KSW launcher's DVR button does (Dock runs it as root). */
        @JavascriptInterface
        fun dvr() {
            dvrAt = android.os.SystemClock.elapsedRealtime()
            io.post { HomeLog.add("HOME", "DVR: ${if (DockLink.root(this@HomeActivity, DVR_COMMAND) != null) "camera on" else "failed (${DockLink.lastError ?: "Dock refused"})"}") }
        }
        /** Drive history for the travel map: "past" or "today" (see [Drives.json]). */
        @JavascriptInterface fun drives(part: String): String = runCatching { Drives.json(part) }.getOrDefault("{}")

        /** Any other app: full screen, as usual (Video and embedding come later). */
        @JavascriptInterface
        fun openApp(pkg: String, cls: String) {
            io.post { Frozen.wake(this@HomeActivity, pkg); main.post {
                runCatching { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { HomeLog.add("APPS", "can't open $pkg: ${it.message}") }
            } }
        }

        /** Tapping the Wi-Fi or GPS pill: Dock starts fixing right away (SPEC §2). */
        @JavascriptInterface
        fun fix(which: String) {
            fixing = which
            fixingAt = System.currentTimeMillis()
            io.post { DockLink.call(this@HomeActivity, if (which == "gps") "fixGps" else "fixWifi") }
        }

        @JavascriptInterface fun toast(text: String) { main.post { android.widget.Toast.makeText(this@HomeActivity, text.take(160), android.widget.Toast.LENGTH_LONG).show() } }

        @JavascriptInterface fun openDoctor(which: String) { io.post { DockLink.call(this@HomeActivity, "openDoctor", which) } }

        /** Back to the old Dock (v1). */
        @JavascriptInterface
        fun openDock() {
            main.post {
                runCatching { startActivity(Intent().setClassName("com.docunest.dock", "com.docunest.dock.DockActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { HomeLog.add("HOME", "Dock not installed?") }
            }
        }

        @JavascriptInterface
        fun volume(delta: Int) {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            val v = (am.getStreamVolume(AudioManager.STREAM_MUSIC) + delta).coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
            io.post { safePush() }
        }

        @JavascriptInterface fun log(msg: String) = HomeLog.add("PAGE", msg.take(300))

        private fun rectOf(l: Double, t: Double, r: Double, b: Double, dpr: Double): Rect {
            val loc = IntArray(2)
            web.getLocationOnScreen(loc)
            return Rect((l * dpr).toInt() + loc[0], (t * dpr).toInt() + loc[1], (r * dpr).toInt() + loc[0], (b * dpr).toInt() + loc[1])
        }

        /** Data for a panel, fetched off the page's thread; answered with Panels.onData(name, json). */
        @JavascriptInterface
        fun panelLoad(name: String) {
            radioIo.post {
                val loc = tripWatch.last
                val json = runCatching {
                    when (name) {
                        // Everything sent, for Video's list of links.
                        "sent" -> DockLink.call(this@HomeActivity, "places")?.getString("json") ?: "null"
                        "bookmarks", "mapmarks" -> DockLink.call(this@HomeActivity, "places")?.getString("json")?.let { raw ->
                            BookmarkList.json(raw, loc?.latitude, loc?.longitude, System.currentTimeMillis(), campHere(raw, loc))
                        } ?: "null"
                        // What's here: the "cool stuff" kinds from Dock's offline index, 10 km around.
                        "whpois" -> loc?.let { DockLink.call(this@HomeActivity, "pois", "${it.latitude} ${it.longitude} 10")?.getString("json") } ?: "null"
                        "whatshere" -> loc?.let { WhatsHere.around(this@HomeActivity, it.latitude, it.longitude, userAgent) } ?: "null"
                        "videoapps" -> videoApps()
                        else -> "null"
                    }
                }.onFailure { HomeLog.add("PANEL", "$name: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault("null")
                val js = "window.Panels && Panels.onData(" + JSONObject.quote(name) + "," + JSONObject.quote(json) + ")"
                main.post { web.evaluateJavascript(js, null) }
            }
        }

        /** The maps' look: "" = tell, a [TilePaint.Style] = take it, "big"/"small" = the text. */
        @JavascriptInterface
        fun mapLook(ask: String): String {
            val sp = getSharedPreferences("home", MODE_PRIVATE)
            TilePaint.Style.values().firstOrNull { it.name == ask }?.let { sp.edit().putString("mapStyle", it.name).apply() }
            if (ask == "big" || ask == "small") sp.edit().putBoolean("mapBig", ask == "big").apply()
            TilePaint.style = TilePaint.Style.values().firstOrNull { it.name == sp.getString("mapStyle", null) } ?: TilePaint.Style.CLEAR
            return JSONObject().put("style", TilePaint.style.name).put("big", sp.getBoolean("mapBig", true))
                .put("all", JSONArray().also { a -> TilePaint.Style.values().forEach { a.put(JSONArray().put(it.name).put(it.label)) } }).toString()
        }

        /** Navigate with Waze to a place: by name + address (the form that starts a named route, Dock's tests), else by point. */
        @JavascriptInterface
        fun navigate(name: String, address: String, lat: Double, lng: Double) {
            navi.chosen(name.ifBlank { "the destination" }, lat, lng)
            // Our own navigation is on: the new place is for that one.
            if (navi.dest != null && !lat.isNaN() && !lng.isNaN()) { navi.next(); return }
            toWaze(name, address, lat, lng)
        }

        /** Long press on Home: the last link to Waze once more, just that; Waze isn't restarted. */
        @JavascriptInterface
        fun resendLink() {
            val p = LastLink.get(this@HomeActivity) ?: return
            HomeLog.add("NAV", "link sent again: ${LastLink.name(p)}")
            toWaze(p.optString("title"), p.optString("address"), p.optDouble("lat"), p.optDouble("lng"), justSend = true)
        }

        private fun toWaze(name: String, address: String, lat: Double, lng: Double, again: Boolean = false, justSend: Boolean = false) {
            LastLink.keep(this@HomeActivity, LastLink.place(name, address, lat, lng))
            val q = listOf(name, address).filter { it.isNotBlank() }.joinToString(", ")
            val url = if (q.isNotBlank() && lat.isNaN()) "https://waze.com/ul?q=${android.net.Uri.encode(q)}&navigate=yes"
            else if (q.isNotBlank()) "https://waze.com/ul?q=${android.net.Uri.encode(q)}&ll=$lat,$lng&navigate=yes"
            else "https://waze.com/ul?ll=$lat,$lng&navigate=yes"
            main.post {
                val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(Zone.WAZE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Waze in the map area: open the destination there, or Android starts a new Waze window on the
                // main screen and Waze leaves the map area (2026-12-21, route restored after a start).
                val inZone = embed.active && embed.pkg == Zone.WAZE && embed.displayId >= 0
                val opts = if (inZone) android.app.ActivityOptions.makeBasic().setLaunchDisplayId(embed.displayId).toBundle() else null
                runCatching { startActivity(i, opts) }
                    .recoverCatching { if (opts != null) startActivity(i) else throw it }
                    .onFailure { HomeLog.add("NAV", "Waze: ${it.message}") }
                // Whatever Android did with it: Waze back into the map area.
                if (inZone) main.postDelayed({ embed.check(true) {} }, 2500)
                // Also when Waze is only coming back into the map area (restarted for a swallowed link): it waits for it.
                if (embed.pkg == Zone.WAZE) embed.startDrive()
            }
            // A running Waze sometimes swallows a link; only a restart helps (core/WazeLinkCheck). Once per place.
            if (!again) Thread {
                if (DockLink.call(this@HomeActivity, "wazeSent", url)?.getString("verdict") == "STUCK") {
                    if (justSend) { HomeLog.add("NAV", "Waze didn't take $name, sent again by hand"); return@Thread }
                    // The link once more by itself (owner, 2026-12-29: "resend a lost link"); only when that's lost too, Waze is restarted.
                    HomeLog.add("NAV", "Waze didn't take $name: sending it again")
                    toWaze(name, address, lat, lng, again = true, justSend = true)
                    if (DockLink.call(this@HomeActivity, "wazeSent", url)?.getString("verdict") != "STUCK") return@Thread
                    HomeLog.add("NAV", "Waze didn't take $name: restarting it")
                    restartMap(LastLink.place(name, address, lat, lng))
                }
            }.start()
        }

        /** Video: another video app over the widget pages. */
        @JavascriptInterface
        fun appBeside(pkg: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            // Only Video opens apps beside the map (Chrome, video apps): no radio underneath.
            com.docunest.dock.home.radio.Radio.pause()
            val rect = rectOf(l, t, r, b, dpr)
            io.post { Frozen.wake(this@HomeActivity, pkg); main.post { beside.place(rect, pkg) } }
        }

        /** Video → FI in the given rectangle of the page; again = a new place or size. [link]: something sent to the car for it, or "". */
        @JavascriptInterface
        fun films(link: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            main.post {
                val rect = rectOf(l, t, r, b, dpr)
                val v = films ?: com.docunest.dock.home.fi.ui.FiView(this@HomeActivity) { on -> web.evaluateJavascript("window.Panels && Panels.onFilm($on)", null) }.also { films = it; rootView.addView(it); videoKeys(true) }
                v.layoutParams = android.widget.FrameLayout.LayoutParams(rect.width(), rect.height()).apply { leftMargin = rect.left; topMargin = rect.top }
                if (link.isNotEmpty()) v.open(link)
            }
        }

        /** Video → Screen in the given rectangle of the page; again = a new place or size. */
        @JavascriptInterface
        fun cast(l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            main.post {
                val rect = rectOf(l, t, r, b, dpr)
                val v = cast ?: com.docunest.dock.home.cast.CastView(this@HomeActivity).also { cast = it; rootView.addView(it) }
                v.layoutParams = android.widget.FrameLayout.LayoutParams(rect.width(), rect.height()).apply { leftMargin = rect.left; topMargin = rect.top }
            }
        }

        /** One of Explore's tabs, off the page's thread; answered with Explore.onData(json). */
        @JavascriptInterface
        fun exploreLoad(tab: String, kind: String, area: String) {
            if (tab !in ExploreRule.LAYERS) return
            exploreAsked = System.currentTimeMillis()
            exploreIo.post {
                val json = exploreTrip?.let { t -> runCatching { explore.json(tab, kind, t, area) }.onFailure { HomeLog.add("EXPLORE", "$tab: ${it.javaClass.simpleName} ${it.message}") }.getOrNull() } ?: "null"
                main.post { web.evaluateJavascript("window.Explore && Explore.onData(" + JSONObject.quote(json) + ")", null) }
            }
        }

        /**
         * Google Maps (the website) at a place, in the given rectangle of the page; "" hides it. One browser for all of
         * Car home, kept loaded while hidden: the next place is only a new page in it. Shown once that page is there.
         */
        @JavascriptInterface
        fun gmap(url: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            if (url.isNotEmpty() && !url.startsWith("https://www.google.com/maps/")) return
            main.post {
                if (url.isEmpty()) { android.webkit.CookieManager.getInstance().flush(); gmap?.let { it.visibility = View.GONE; it.onPause() }; return@post }
                val v = gmap ?: gmapNew()
                val rect = rectOf(l, t, r, b, dpr)
                v.layoutParams = android.widget.FrameLayout.LayoutParams(rect.width(), rect.height()).apply { leftMargin = rect.left; topMargin = rect.top }
                v.onResume()
                if (v.tag == url) { v.visibility = View.VISIBLE; return@post }
                v.tag = url; v.visibility = View.INVISIBLE; v.loadUrl(url)
                v.postDelayed({ if (v.tag == url && v.visibility == View.INVISIBLE) v.visibility = View.VISIBLE }, 5000) // slow internet: what there is
            }
        }
        private fun gmapNew() = WebView(this@HomeActivity).also { w ->
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.settings.setGeolocationEnabled(false)
            w.settings.setSupportMultipleWindows(false)
            w.setBackgroundColor(0xFF0B1017.toInt())
            w.webViewClient = object : WebViewClient() {
                // "Open in the app" links (intent:, geo:) would throw the user out of Car home.
                override fun shouldOverrideUrlLoading(view: WebView, req: android.webkit.WebResourceRequest) = req.url.scheme != "https"
                override fun onPageCommitVisible(view: WebView, url: String?) { if (view.visibility == View.INVISIBLE) view.visibility = View.VISIBLE }
            }
            gmap = w; rootView.addView(w)
        }

        /** Panel closed: the window beside the map goes behind Car home again. */
        @JavascriptInterface
        fun closeBeside() {
            main.post { runCatching { (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(taskId, 0) } }
        }

        /** Video: closes the web player when [on] is false (opening goes through [videoOpen]). */
        @JavascriptInterface
        fun video(on: Boolean, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            if (on) videoOpen("https://m.youtube.com/", l, t, r, b, dpr)
            else main.post {
                // Logins (YouTube, film sites) stay: cookies go to disk before the view goes away.
                video?.close()
                video = null
                films?.let { it.close(); rootView.removeView(it) }
                films = null
                cast?.let { it.close(); rootView.removeView(it) }
                cast = null
                videoKeys(false)
            }
        }

        /** Video: a real website (YouTube, a film site) in the panel's area, as a full browser (SPEC §2). */
        @JavascriptInterface
        fun videoOpen(url: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            if (!url.startsWith("https://")) return
            com.docunest.dock.home.radio.Radio.pause() // no double audio
            main.post {
                videoKeys(true)
                val rect = rectOf(l, t, r, b, dpr)
                val v = video ?: VideoWeb(this@HomeActivity, rootView,
                    tell = { d -> web.evaluateJavascript("window.Panels && Panels.onVideo($d)", null) },
                    act = { what -> web.evaluateJavascript("window.Panels && Panels.videoMenu('$what')", null) }).also { video = it }
                v.place(rect.left, rect.top, rect.width(), rect.height())
                v.open(url)
            }
        }

        /** Where videos stopped: {playlist or video id: {v, t, d, at}}. */
        @JavascriptInterface fun videoPos(): String = getSharedPreferences("video", MODE_PRIVATE).getString("pos", null) ?: "{}"
        /** For the player's own menu: {saved, browse}. */
        @JavascriptInterface fun carNow(): String = carLast ?: "null"
        @JavascriptInterface fun kwShown(): Boolean = engine.shown
        @JavascriptInterface fun videoInfo(json: String) { val o = runCatching { JSONObject(json) }.getOrNull() ?: return; main.post { video?.info(o.toString()) } }

        /** The zones changed size while a website plays: only its place, not its page. */
        @JavascriptInterface
        fun videoMove(l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            main.post { val rect = rectOf(l, t, r, b, dpr); video?.place(rect.left, rect.top, rect.width(), rect.height()) }
        }

        /** YouTube's lists: "music", "talk" or "" for everything. */
        @JavascriptInterface fun videoPick(mode: String) { main.post { getSharedPreferences("video", MODE_PRIVATE).edit().putString("pick", mode).apply(); video?.pick(mode) } }

        /** The channels by topic, for the Video page. */
        /** The Wi-Fi region list: code → [name, 2.4 GHz mW, 5 GHz max mW] (Linux's rules database). */
        @JavascriptInterface fun wifiRegions(): String = runCatching { assets.open("home/wifiregions.json").bufferedReader().use { it.readText() } }.getOrDefault("{}")
        @JavascriptInterface fun channels(): String = runCatching { JSONObject(assets.open("home/channels.json").bufferedReader().use { it.readText() }).also { it.remove("known") }.toString() }.getOrDefault("{}")

        /** YouTube's site without the clutter, or whole. */
        @JavascriptInterface fun videoClean(on: Boolean) { main.post { video?.clean(on) } }

        /** From the player back to YouTube's site; there, one page back. */
        @JavascriptInterface fun videoBack() { main.post { video?.back() } }

        /** Bookmark a YouTube video, or take it out: the same list as the links sent to the car. Answered with Panels.onMark(id, ok). */
        @JavascriptInterface
        fun videoMark(id: String, on: Boolean) {
            if (!Regex("[\\w-]{11}").matches(id)) return
            radioIo.post {
                val ok = DockLink.call(this@HomeActivity, if (on) "ytMark" else "ytUnmark", id)?.getBoolean("ok") == true
                main.post { web.evaluateJavascript("window.Panels && Panels.onMark('$id', $ok)", null) }
            }
        }

        /** A web link sent to the car: Chrome (else the default browser) in the secondary area. */
        @JavascriptInterface
        fun urlBeside(url: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            if (!url.startsWith("http")) return
            com.docunest.dock.home.radio.Radio.pause()
            val rect = rectOf(l, t, r, b, dpr)
            val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            val pkg = if (packageManager.getLaunchIntentForPackage(CHROME) != null) CHROME
                else packageManager.resolveActivity(view, 0)?.activityInfo?.packageName ?: return
            HomeLog.add("WEB", "open in $pkg beside the map")
            main.post { beside.place(rect, pkg, Intent(view).setPackage(pkg)) }
        }

        /** Dock data for a page, off the page's thread: gps | packs | trip. Answered with onDock(name, json). */
        @JavascriptInterface
        fun dockLoad(name: String) {
            if (name !in setOf("gps", "packs", "trip", "wifi", "ownApps")) return
            // Not behind the radio's and the weather's downloads: those hang exactly when the Wi-Fi page is needed.
            (if (name == "wifi") io else radioIo).post {
                var json = DockLink.call(this@HomeActivity, name)?.getString("json") ?: "null"
                if (name == "wifi" && json != "null") json = runCatching { JSONObject(json).put("used", Usage.wifi(this@HomeActivity)).toString() }.getOrDefault(json)
                main.post { web.evaluateJavascript("window.onDock && onDock(" + JSONObject.quote(name) + "," + JSONObject.quote(json) + ")", null) }
            }
        }

        /** What Dock's own buttons do: fixGps, fixGpsStop, unpark, park, packsInstall. */
        @JavascriptInterface
        fun dockDo(ask: String) {
            val what = ask.substringBefore(':'); val arg = ask.substringAfter(':', "").takeIf { it.length == 2 } // packsInstall:es = only Spain
            if (what !in setOf("fixGps", "fixGpsStop", "unpark", "park", "packsInstall", "fixWifi", "sync")) return
            HomeLog.add("HOME", "asks Dock: $what")
            io.post { DockLink.call(this@HomeActivity, what, arg) }
        }

        /** Task manager: the running apps, answered with onDock("tasks", json). */
        @JavascriptInterface
        fun tasks() {
            io.post {
                val json = runCatching { load.tasks() }.getOrElse { JSONObject().put("error", it.message ?: "?").toString() }
                main.post { web.evaluateJavascript("window.onDock && onDock('tasks'," + JSONObject.quote(json) + ")", null) }
            }
        }

        /** Task manager: stop an app, "" = close what only waits in the background. The app in the map area starts again. */
        @JavascriptInterface
        fun taskStop(pkg: String) {
            if (pkg.isNotEmpty() && pkg == embed.pkg && embed.active) { restartPrimary(); return }
            HomeLog.add("LOAD", if (pkg.isEmpty()) "free memory" else "stop $pkg")
            io.post {
                val ok = (if (pkg.isEmpty()) DockLink.call(this@HomeActivity, "tasksFree") else DockLink.call(this@HomeActivity, "taskStop", pkg))?.getBoolean("ok") ?: false
                if (!ok) HomeLog.add("LOAD", "not stopped: $pkg")
                tasks()
            }
        }

        /** Task manager: [how] = "freeze" (can't start by itself any more, still opens from Apps) or "unfreeze". */
        @JavascriptInterface
        fun taskFreeze(pkg: String, how: String) {
            if (how != "freeze" && how != "unfreeze") return
            io.post { HomeLog.add("LOAD", "$how $pkg: ${DockLink.call(this@HomeActivity, how, pkg)?.getBoolean("ok") ?: "Dock too old?"}"); tasks() }
        }

        // ---- Updates page: the owner's own apps, the HOME screen, restarts (Dock does them) ----
        @JavascriptInterface
        fun ownDo(what: String, arg: String) {
            if (what !in setOf("ownCheck", "ownUpdate", "homeScreen", "homeRestart", "reboot")) return
            io.post {
                val r = DockLink.call(this@HomeActivity, what, arg)
                HomeLog.add("HOME", "$what $arg: ${if (r == null) "Dock can't (${DockLink.lastError ?: "too old"})" else r.get("ok") ?: "asked"}")
            }
        }

        /** Just after power-on the clock may still show the last switch-off: the page waits with it until the time is known, 3 min at most. */
        @JavascriptInterface fun clockWait(): Boolean {
            if (clockKnown || android.os.SystemClock.elapsedRealtime() > 180_000) return false
            if (!clockAsking) { clockAsking = true; Thread { clockKnown = runCatching { DockLink.call(this@HomeActivity, "clockKnown", null)?.getBoolean("ok") }.getOrNull() == true; clockAsking = false }.start() }
            return true
        }

        /** The Car page (core/CarFeed): [what] = "" (live), "chart <minutes>", "modes", "fuel", "burn", "gps", "track <id>", "awake". Its answer comes to CarApp.on. */
        @JavascriptInterface
        fun car(what: String) {
            radioIo.post {
                val json = DockLink.call(this@HomeActivity, "car", what)?.getString("json") ?: "null"
                main.post { web.evaluateJavascript("window.CarApp && CarApp.on(" + JSONObject.quote(json) + ")", null) }
            }
        }

        @JavascriptInterface
        fun carDo(json: String) {
            radioIo.post { val ok = DockLink.call(this@HomeActivity, "carDo", json)?.getBoolean("ok"); HomeLog.add("CARAPP", "$json: $ok") }
        }

        /** The Wi-Fi page's buttons: "join <name>", "kick", "reset", "auto" (Dock's WifiPage). */
        @JavascriptInterface
        fun wifiDo(what: String) {
            HomeLog.add("HOME", "asks Dock: Wi-Fi $what")
            io.post { DockLink.call(this@HomeActivity, "wifiDo", what) }
        }

        /** "+" on the Wi-Fi page: Android's own Wi-Fi settings, to add a network. */
        @JavascriptInterface
        fun wifiSettings() {
            main.post {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { HomeLog.add("WIFI", "can't open Android's Wi-Fi settings: ${it.message}") }
            }
        }

        /** Clock page: "timer <minutes>", "alarm <h> <m>", "cancel <id>". */
        @JavascriptInterface
        fun clock(what: String) {
            val p = what.split(' ')
            val n = p.drop(1).map { it.toIntOrNull() ?: return }
            when {
                p[0] == "timer" && n.size == 1 -> Alarms.addTimer(applicationContext, n[0])
                p[0] == "alarm" && n.size == 2 -> Alarms.addAlarm(applicationContext, n[0], n[1])
                p[0] == "cancel" && n.size == 1 -> Alarms.remove(applicationContext, n[0])
            }
            io.post { safePush() }
        }

        /** For the weather page: [make]'s JSON to Wx.[to]; "null" = no signal, {"busy": s} = the free limit, again in s seconds. */
        private fun weather(to: String, key: String, make: () -> String) {
            radioIo.post {
                val json = runCatching(make).getOrElse {
                    HomeLog.add("WX", "$to: ${it.javaClass.simpleName} ${it.message}")
                    if (it is Weather.Busy) "{\"busy\":${it.waitS}}" else "null"
                }
                main.post { web.evaluateJavascript("window.Wx && Wx.$to(" + JSONObject.quote(key) + "," + JSONObject.quote(json) + ")", null) }
            }
        }

        /** The chart for one place (WeatherText): the forecast, then what five weather services say. */
        @JavascriptInterface fun weatherText(lat: Double, lon: Double, key: String) = weather("onText", key) { WeatherText.load(lat, lon, userAgent) }
        @JavascriptInterface fun weatherSources(lat: Double, lon: Double, key: String) = weather("onSources", key) { WeatherText.loadSources(lat, lon, userAgent) }

        /** The map: a grid around a place for [days] days from today. */
        @JavascriptInterface
        fun weatherLoad(lat: Double, lon: Double, spanLat: Double, spanLon: Double, cols: Int, rows: Int, days: Int, key: String) =
            weather("onData", key) { Weather.grid(lat, lon, spanLat, spanLon, userAgent, cols.coerceIn(3, 16), rows.coerceIn(3, 12), days.coerceIn(1, 14)) }

        /**
         * Long press on Home: restart the primary app (Waze hangs sometimes) and send it back to the
         * last place sent to the car. The page blinks Home while [restartAt] is set.
         */
        @JavascriptInterface
        fun restartPrimary() = restartMap(null)

        /** [to]: the place it goes to afterwards; null = the last one sent to the car. */
        private fun restartMap(to: JSONObject?) {
            if (restartAt > 0) return
            restartAt = System.currentTimeMillis()
            restartStep = "stopping"
            HomeLog.add("HOME", "restart the primary app")
            io.post {
                try {
                    val pkg = if (embed.failed == null) embed.pkg ?: zone.pkg else zone.pkg
                    DockLink.root(this@HomeActivity, "am force-stop $pkg")
                    Thread.sleep(300)
                    restartStep = "starting"
                    val done = java.util.concurrent.CountDownLatch(1)
                    main.post {
                        if (embed.failed == null) embed.restart(pkg) { done.countDown() }
                        else { zoneRect?.let { zone.place(it, pkg) }; done.countDown() }
                    }
                    done.await(20, java.util.concurrent.TimeUnit.SECONDS)
                    Thread.sleep(1000) // let it start before giving it the destination
                    (to ?: lastSentPlace())?.let { p ->
                        restartStep = "route"
                        HomeLog.add("HOME", "restart: back to ${p.optString("title")}")
                        Bridge().toWaze(p.optString("title"), p.optString("address"), p.optDouble("lat"), p.optDouble("lng"), again = true)
                    }
                } finally {
                    Thread.sleep(500)
                    restartAt = 0L
                    restartStep = ""
                }
            }
        }

        /** Video closed: the radio comes back if the video paused it. */
        @JavascriptInterface fun videoDone() { com.docunest.dock.home.radio.Radio.resumeAfterVideo() }

        /** Settings: "ours" = the Car home keyboard, "previous" = the one before it. */
        @JavascriptInterface
        fun keyboard(which: String) { io.post { useKeyboard(which == "ours"); push() } }

        // ---- "Car modes" test page ([CarTest]) ----
        @JavascriptInterface fun carPress(cmd: Int, arg: String, label: String, stay: Boolean) = CarTest.press(this@HomeActivity, cmd, arg, label, stay)
        @JavascriptInterface fun carHome() = CarTest.home(this@HomeActivity)
        @JavascriptInterface fun carSet(key: String, value: Int) = CarTest.set(this@HomeActivity, key, value)
        @JavascriptInterface fun carPutBack() = CarTest.putBack(this@HomeActivity)
        @JavascriptInterface fun carVerdict(ok: Boolean) = CarTest.verdict(ok)
        @JavascriptInterface fun carRead() = CarTest.read(this@HomeActivity) { j -> main.post { web.evaluateJavascript("window.CarUI && CarUI.on($j)", null) } }

        /** Equalizer: ("MUSIC" or "MOVIE", preset|bass|treble, value). */
        @JavascriptInterface fun sound(kind: String, what: String, value: String) { Sound.set(kind, what, value); io.postDelayed({ safePush() }, 60) }

        /** Radio controls: play|next|prev|station <id>|saved <file>|fav <id>|unfav <id>|block <id>|blockKind <kind>|unblockKind <kind>|rec on|off|cap <mb>|level <dB>. */
        @JavascriptInterface
        fun radio(action: String, arg: String) {
            val r = com.docunest.dock.home.radio.Radio
            when (action) {
                "play" -> r.toggle()
                "next" -> r.next()
                "prev" -> r.prev()
                "station" -> r.play(arg)
                "saved" -> r.playRecording(arg)
                "fav" -> r.favourite(arg, true)
                "unfav" -> r.favourite(arg, false)
                "block" -> r.block(arg)
                "blockKind" -> r.blockKind(arg)
                "unblockKind" -> r.unblockKind(arg)
                "rec" -> r.setRecording(arg == "on")
                "cap" -> arg.toLongOrNull()?.let { r.setCapMb(it) }
                "level" -> arg.toIntOrNull()?.let { r.setLevelDb(it) }
                "like" -> r.like()
                "source" -> r.setSource(arg)
            }
            io.post { safePush() }
        }

        /** A directory section (Favourites, Lithuanian, Local, Global, Saved): fetched off the page's thread, answered with Radio.onSection(). */
        @JavascriptInterface
        fun radioLoad(name: String) {
            radioIo.post {
                val json = if (name == "Videos") (DockLink.call(this@HomeActivity, "places")?.getString("json") ?: "[]")
                    else runCatching { com.docunest.dock.home.radio.Radio.sectionJson(name) }.getOrDefault("[]")
                val learned = runCatching { com.docunest.dock.home.radio.Radio.learned().toString() }.getOrDefault("{}")
                val js = "window.RadioUI && RadioUI.onSection(" + JSONObject.quote(name) + "," + JSONObject.quote(json) + "," + JSONObject.quote(learned) + ")"
                main.post { web.evaluateJavascript(js, null) }
            }
        }
    }

    companion object {
        const val ACTION_DRIVE = "com.docunest.dock.home.DRIVE"
        /** "Play" on the card of a YouTube link sent from a phone. */
        const val ACTION_PLAY = "com.docunest.dock.home.PLAY"
        const val CHROME = "com.android.chrome"
    }
}
