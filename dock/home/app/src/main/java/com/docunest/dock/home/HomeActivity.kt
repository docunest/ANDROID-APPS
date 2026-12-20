package com.docunest.dock.home

import android.annotation.SuppressLint
import android.app.Activity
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
class HomeActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var zone: Zone
    private lateinit var embed: Embed
    /** Second window over the widget pages: Google Maps beside the map (Explore), video apps (Video). */
    private lateinit var beside: Zone
    private var video: WebView? = null
    private lateinit var rootView: android.widget.FrameLayout
    private var zoneRect: Rect? = null
    private lateinit var tripWatch: TripWatch
    private val main = Handler(Looper.getMainLooper())
    private val io = Handler(HandlerThread("home-io").apply { start() }.looper)
    private val radioIo = Handler(HandlerThread("home-radio-dir").apply { start() }.looper)
    private var started = false
    private var pushCount = 0
    private var broughtBack = false
    private var tripStarted = false
    @Volatile private var dockTrip: JSONObject? = null
    private var routeKey = ""
    @Volatile private var restartAt = 0L
    @Volatile private var restartStep = ""
    /** WebView settings may only be read on the main thread: kept here for background requests. */
    private var userAgent = "DockCarHome/${BuildConfig.VERSION_NAME}"
    private var pathSentSize = -1
    private var drivesSyncAt = System.currentTimeMillis() - 9 * 60_000L // first backup/restore a minute after start
    private var fixing: String? = null
    private var fixingAt = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HomeLog.context = applicationContext
        com.docunest.dock.home.radio.Radio.init(this)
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

                // The page's renderer died (low memory, a GPU hang): start Car home again instead of a black screen.
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    HomeLog.add("HOME", "page renderer gone (crashed ${detail.didCrash()}) — restarting Car home")
                    main.post { recreate() }
                    return true
                }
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
        embed = Embed(this, root) { _ ->
            // Only when Android itself refuses other displays does Waze go into a window (or wait for a restart).
            // Anything else (Dock or root not ready, Waze just restarting) is tried again by the health check:
            // the window with a title bar was the owner's "wtf is this windowed mode" (2026-12-20).
            when {
                embed.needsRestart && !embed.freeformOk -> restartNeeded = true
                embed.needsRestart -> zoneRect?.let { zone.place(it, embed.pkg ?: zone.pkg) }
                else -> HomeLog.add("ZONE", "not placed yet (${embed.failed}): trying again shortly, Waze left as it is")
            }
        }
        setContentView(root)
        immersive()
        io.post { checkWindowing(); hiddenApis(); keyboardOnce(); homeOnce() }
        embed.onStarted = { restoreRoute() }
        HomeLog.add("HOME", "Car home ${BuildConfig.VERSION_NAME} started")
    }

    override fun onStart() {
        super.onStart()
        started = true
        // The page wasn't asked while Car home was behind another app: no "not answering" right after coming back.
        pageAliveAt = System.currentTimeMillis(); pageAskedAt = 0L; healthAt = System.currentTimeMillis()
        // v2 in front: v1's floating button, cards and mini-map go away (DockMode in Dock).
        io.post { DockLink.call(this, "v1", "off") }
        if (!tripStarted) { tripStarted = true; tripWatch.start() }
        main.post(tick)
    }

    override fun onStop() {
        android.webkit.CookieManager.getInstance().flush() // the Video browser's logins survive a restart
        started = false
        main.removeCallbacks(tick)
        tripWatch.save() // keeps counting while another app is in front; stops when Car home closes
        super.onStop()
    }

    override fun onDestroy() {
        tripWatch.stop()
        tripStarted = false
        videoKeys(false) // the wheel goes back to the radio
        if (isFinishing) embed.release() // the app moves back to the main screen by itself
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

    /** Car home becomes the HOME screen once (owner, 2026-12-20); Settings can put the old launcher back. */
    private fun homeOnce() {
        val sp = getSharedPreferences("home", MODE_PRIVATE)
        if (sp.getBoolean("homeAsked", false)) return
        val ok = DockLink.call(this, "home", "on")?.getBoolean("ok") == true
        HomeLog.add("HOME", "HOME screen: ${if (ok) "Car home" else "couldn't switch (no root via Dock?)"}")
        if (ok) sp.edit().putBoolean("homeAsked", true).putBoolean("isHome", true).apply()
    }

    /**
     * After a cold start (car switched on) Waze comes up without its route: if Dock knows where the
     * trip was going (Waze's own destination, under 6 h old and not reached), send Waze there again.
     */
    private var routeRestored = false
    private fun restoreRoute() {
        if (routeRestored) return
        routeRestored = true
        io.postDelayed({
            val t = DockLink.call(this, "trip")?.getString("json")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@postDelayed
            val d = t.optJSONObject("dest") ?: return@postDelayed
            if (System.currentTimeMillis() - d.optLong("at") > 6 * 3_600_000L) return@postDelayed
            if (t.has("leftM") && t.optDouble("leftM") < 300) return@postDelayed
            HomeLog.add("HOME", "Waze started fresh: back to ${d.optString("title")}")
            Bridge().navigate(d.optString("title"), "", d.getDouble("lat"), d.getDouble("lng"))
        }, 6000)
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
        pendingPkg = pkg
        when (windowMode) {
            null -> return // still checking what Android allows; placed when known
            "restart" -> { restartNeeded = true; return } // leave Waze alone: Android would throw it full screen over us
            "freeform" -> if (embed.failed == null) embed.markUnavailable("this head unit has no app displays yet")
        }
        if (embed.failed == null) embed.place(r, pkg) else zone.place(r, pkg)
    }

    /**
     * What Android allows in this power-on. Apps like Waze may go onto Car home's display (or into a
     * window) only with "force resizable activities" (and freeform) on, and Android reads those only
     * when it starts. Set now if off; they work from the next start of the car. Until then Car home
     * doesn't touch Waze ("app does not support secondary displays" threw it full screen over us).
     */
    @Volatile private var windowMode: String? = null
    @Volatile private var restartNeeded = false
    private var pendingPkg: String = Zone.WAZE
    private fun checkWindowing() {
        val g = { k: String -> android.provider.Settings.Global.getString(contentResolver, k) }
        val sp = getSharedPreferences("home", MODE_PRIVATE)
        val forceOn = g("force_resizable_activities") == "1"
        val freeOn = g("enable_freeform_support") == "1"
        if (!forceOn || !freeOn) {
            DockLink.root(this, "settings put global force_resizable_activities 1")
            DockLink.root(this, "settings put global enable_freeform_support 1")
            sp.edit().putLong("windowingWrittenAt", System.currentTimeMillis()).apply()
        }
        val pm = packageManager
        // Just switched on now: certainly not active before a restart. Otherwise Embed's probe tells for sure.
        windowMode = when {
            pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS) -> "embed"
            forceOn && freeOn -> "embed"
            pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) -> "freeform"
            else -> "restart"
        }
        HomeLog.add("ZONE", "windows this start: $windowMode (force resizable ${if (forceOn) "on" else "off"}, freeform ${if (freeOn) "on" else "off"})")
        main.post { zoneRect?.let { placeZone(it, pendingPkg) } }
    }

    override fun onResume() {
        super.onResume()
        immersive()
        AppList.invalidate() // apps may have been installed meanwhile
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
        web.evaluateJavascript("window.hostBack && hostBack()", null)
    }

    /** Steering wheel and other media keys reach the radio even when the page has focus. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (wheelTest && event.action == android.view.KeyEvent.ACTION_DOWN)
            wheelNote("key ${android.view.KeyEvent.keyCodeToString(event.keyCode)} (${event.keyCode}) from ${event.device?.name ?: "?"}")
        return com.docunest.dock.home.radio.Radio.mediaKey(event) || super.dispatchKeyEvent(event)
    }

    // ---- Wheel test: record whatever the steering wheel (and iDrive) sends, from every channel ----
    @Volatile private var wheelTest = false
    private val wheelEvents = ArrayDeque<String>()
    private val mcuRaw: (String) -> Unit = { line -> wheelNote("controller $line") }
    private fun wheelNote(what: String) {
        val line = "${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())} $what"
        synchronized(wheelEvents) { wheelEvents.addLast(line); while (wheelEvents.size > 30) wheelEvents.removeFirst() }
        HomeLog.add("WHEEL", what)
    }
    private fun wheelTestOn(on: Boolean) {
        wheelTest = on
        val mk = com.docunest.dock.home.keyboard.McuKeys
        if (on) {
            synchronized(wheelEvents) { wheelEvents.clear() }
            mk.start(this)
            mk.rawListeners.addIfAbsent(mcuRaw)
            com.docunest.dock.home.radio.Radio.buttonListener = { wheelNote(it) }
        } else {
            mk.rawListeners.remove(mcuRaw)
            com.docunest.dock.home.radio.Radio.buttonListener = null
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!started) return
            io.post { safePush() }
            // Is the page's script still running? A frozen page gets reloaded by the health check.
            if (System.currentTimeMillis() - pageAskedAt > 10_000L) {
                pageAskedAt = System.currentTimeMillis()
                web.evaluateJavascript("1") { pageAliveAt = System.currentTimeMillis() }
            }
            main.postDelayed(this, 1000)
        }
    }

    // ---------------- Health (owner, 2026-12-20: after a system restart Waze stayed out and menus went black) ----------------
    @Volatile private var pageAliveAt = System.currentTimeMillis()
    private var newestId: String? = null
    @Volatile private var newPlace: JSONObject? = null
    private var pageAskedAt = 0L
    private var healthAt = 0L
    private var dockDownSince = 0L
    private var dockWokenAt = 0L
    private var zoneRetries = 0
    private var memLoggedAt = 0L

    /** io thread, once a second from [push]; the real checks every 15 s. */
    private fun health(st: Bundle?) {
        val now = System.currentTimeMillis()
        // Dock's service (root, logs, updates, remote debugging) not running: wake it the way the car's power-on does.
        val running = st?.getBoolean("dockRunning") == true
        if (running) dockDownSince = 0L else if (dockDownSince == 0L) dockDownSince = now
        // …unless the owner stopped Dock on purpose (Dock settings → Hide button): then leave it off.
        if (!running && st?.getBoolean("userStopped") != true && now - dockDownSince > 15_000L && now - dockWokenAt > 60_000L) {
            dockWokenAt = now
            val r = runCatching {
                sendBroadcast(Intent("android.intent.action.QUICKBOOT_POWERON").setClassName("com.docunest.dock", "com.docunest.dock.BootReceiver"))
            }
            HomeLog.add("HEALTH", "Dock ${if (st == null) "not reachable (${DockLink.lastError})" else "service not running"} for ${(now - dockDownSince) / 1000} s → woke it${r.exceptionOrNull()?.let { ": ${it.javaClass.simpleName}" } ?: ""}")
        }
        if (now - healthAt < 15_000L || !started) return
        healthAt = now
        if (now - memLoggedAt > 10 * 60_000L) {
            memLoggedAt = now
            val mi = android.app.ActivityManager.MemoryInfo().also { (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it) }
            HomeLog.add("HEALTH", "memory free ${mi.availMem / 1_048_576} MB of ${mi.totalMem / 1_048_576} MB${if (mi.lowMemory) " (LOW)" else ""} · Car home ${Runtime.getRuntime().totalMemory() / 1_048_576} MB")
        }
        // The page stopped answering (its script hangs): load it again.
        if (now - pageAliveAt > 30_000L) {
            HomeLog.add("HEALTH", "page not answering for ${(now - pageAliveAt) / 1000} s — reloading it")
            pageAliveAt = now
            main.post { web.reload() }
            return
        }
        if (!running || restartAt > 0) return // root goes through Dock; a restart of the map moves it on purpose
        // The first try failed only because Dock or root wasn't ready (Car home starts first after a restart): try again.
        if (embed.failedTransiently() && zoneRect != null && zoneRetries < 20) {
            zoneRetries++
            HomeLog.add("HEALTH", "map area: try again ($zoneRetries) after: ${embed.failed}")
            main.post { embed.reset(); zoneRect?.let { placeZone(it, embed.pkg ?: zone.pkg) } }
            return
        }
        // (No more "put it back" here: it restarted Waze by itself. Owner's rule: Car home never starts or
        // moves Waze on its own except when placing the map area.)
        if (embed.active) zoneRetries = 0
    }

    /** [push], but an error there is logged instead of closing Car home. */
    private fun safePush() = runCatching { push() }.onFailure { HomeLog.add("HOME", "update failed: ${it.javaClass.simpleName} ${it.message}") }

    /** Builds the live state (on the io thread: HomeLink is a call into Dock) and hands it to the page. */
    private fun push() {
        val s = JSONObject()
        val st = DockLink.status(this)
        runCatching { health(st) }.onFailure { HomeLog.add("HEALTH", "${it.javaClass.simpleName} ${it.message}") }
        val dock = JSONObject().put("reachable", st != null).put("running", st?.getBoolean("dockRunning") ?: false)
        if (st == null) dock.put("error", DockLink.lastError ?: "")
        s.put("dock", dock)
        // A place sent to the car (Dock's inbox) not seen yet: the page shows its card (v1's card is off now).
        val newest = st?.getString("newest")
        if (newest != newestId) {
            newestId = newest
            newPlace = newest?.let { id ->
                runCatching { JSONArray(DockLink.call(this, "places")?.getString("json") ?: "[]") }.getOrNull()?.let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                }?.let { p -> JSONObject().put("id", id).put("title", p.optString("title")).put("address", p.optString("address"))
                    .put("lat", p.opt("lat") ?: JSONObject.NULL).put("lng", p.opt("lng") ?: JSONObject.NULL).put("created", p.optLong("created")) }
            }
        }
        s.put("newPlace", newPlace ?: JSONObject.NULL)
        s.put("v1", st?.getBoolean("v1") ?: false)
        val wifiLevel = st?.getString("wifi")
        val wifiBars = Levels.wifiBars(wifiLevel, st?.getInt("rssi") ?: 0)
        s.put("wifi", JSONObject()
            .put("bars", wifiBars).put("known", wifiLevel != null)
            .put("word", Levels.word(wifiBars, wifiLevel != null))
            .put("label", st?.getString("wifiLabel") ?: "Dock not reachable")
            .put("ssid", st?.getString("ssid") ?: "")
            .put("detail", st?.let { "${it.getString("ssid") ?: "no network"} · ${it.getInt("rssi")} dBm · ${it.getString("link") ?: ""}" } ?: "")
            .put("verdict", st?.getString("verdict") ?: ""))
        val gpsLevel = st?.getString("gps")
        val gpsBars = Levels.gpsBars(gpsLevel)
        s.put("gps", JSONObject()
            .put("bars", gpsBars).put("known", gpsLevel != null)
            .put("word", Levels.word(gpsBars, gpsLevel != null))
            .put("label", st?.getString("gpsLabel") ?: "Dock not reachable")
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
        val avg15 = trip.avg15Kmh(now)
        // Where Waze is heading (Dock reads it from Waze), every 5 s.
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
            .put("avg15", avg15)
            .put("avg", trip.avgKmh(now))
            .put("startedAt", trip.startedAt)
            .put("leftKm", leftM?.div(1000.0) ?: JSONObject.NULL)
            .put("eta", etaMs ?: JSONObject.NULL)
            .put("dest", dest ?: JSONObject.NULL))
        dt?.optJSONArray("route")?.let { r ->
            val key = "${r.length()} ${r.optJSONArray(0)} ${r.optJSONArray(r.length() - 1)}"
            if (key != routeKey) { routeKey = key; s.put("route", r) }
        } ?: run { if (routeKey != "") { routeKey = ""; s.put("route", JSONArray()) } }
        s.put("restart", JSONObject().put("active", restartAt > 0).put("secs", if (restartAt > 0) (now - restartAt) / 1000 else 0).put("step", restartStep))
        s.put("radio", com.docunest.dock.home.radio.Radio.state())
        if (loc != null) {
            com.docunest.dock.home.radio.Radio.position = loc.latitude to loc.longitude
            s.put("pos", JSONArray().put(loc.latitude).put(loc.longitude).put(if (loc.hasBearing()) loc.bearing.toDouble() else JSONObject.NULL))
            s.put("sun", sun(loc.latitude, loc.longitude, now))
        }
        // Drive history (Drives): the page fetches a part when its version moves.
        Drives.tick()
        s.put("drv", JSONObject().put("p", Drives.pastVer).put("t", Drives.todayVer))
        if (now - drivesSyncAt > 10 * 60_000L && Drives.pastVer > 0) {
            drivesSyncAt = now
            Thread {
                runCatching {
                    val api = DockLink.call(this, "api") ?: return@Thread
                    val device = if (android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.PRODUCT.contains("sdk")) "emulator" else "car"
                    Drives.sync(api.getString("url")?.trimEnd('/') ?: return@Thread, api.getString("token") ?: return@Thread, device)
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
        val zPkg = if (embed.failed == null) embed.pkg ?: pendingPkg else zone.pkg
        val zMethod = when {
            restartNeeded -> "needs one restart of the head unit"
            windowMode == null -> "checking…"
            embed.failed == null && embed.pkg != null -> embed.method
            else -> zone.method
        }
        // Everything refused and the app went full screen over us: Car home comes back on top (with its card).
        if (zMethod.startsWith("full screen") && !broughtBack) { broughtBack = true; main.post { runCatching { (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(taskId, 0) } } }
        s.put("zone", JSONObject().put("pkg", zPkg).put("method", zMethod).put("embedded", embed.active).put("restart", restartNeeded)
            .put("name", runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(zPkg, 0)).toString() }.getOrDefault(zPkg)))
        s.put("log", JSONArray(HomeLog.tail(12)))
        s.put("wheel", JSONObject().put("on", wheelTest).put("events", JSONArray(synchronized(wheelEvents) { wheelEvents.toList() })))
        s.put("homeScreen", getSharedPreferences("home", MODE_PRIVATE).getBoolean("isHome", false))
        if (dest != null) dt?.optJSONArray("route")?.let { r ->
            val pts = (0 until r.length()).map { r.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } }
            TileCache.prefetchTrip(this, pts, dest.getDouble("lat") to dest.getDouble("lng"))
        }
        s.put("kb", JSONObject().put("ours", currentKeyboard() == kbId).put("current", currentKeyboard())
            .put("canGoBack", getSharedPreferences("home", MODE_PRIVATE).getString("previousKeyboard", "").orEmpty().isNotEmpty()))
        s.put("version", BuildConfig.VERSION_NAME)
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
        val v = video ?: return false
        if (v.url?.contains("youtube.com") != true) return false
        val js = when (code) {
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT, android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> YT_NEXT
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> YT_PREV
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK,
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> YT_TOGGLE
            else -> return false
        }
        main.post { video?.evaluateJavascript(js, null) }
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

        @JavascriptInterface fun tapPrimary() { if (!embed.active) zone.bringToFront() }

        /** New-place card: drive there (Car home's own Waze link, with coordinates) and tell Dock it's opened. */
        @JavascriptInterface
        fun openPlace(id: String) {
            val p = newPlace?.takeIf { it.optString("id") == id } ?: return
            val lat = p.optDouble("lat", Double.NaN); val lng = p.optDouble("lng", Double.NaN)
            navigate(p.optString("title"), p.optString("address"), lat, lng)
            HomeLog.add("NAV", "new place → Waze: ${p.optString("title")}")
            io.post { DockLink.call(this@HomeActivity, "opened", id); newestId = null; newPlace = null; safePush() }
        }

        /** New-place card: "Later" (stays in Bookmarks, no longer new). */
        @JavascriptInterface
        fun placeLater(id: String) {
            io.post { DockLink.call(this@HomeActivity, "seen", id); newestId = null; newPlace = null; safePush() }
        }

        /** Rail "Dock v1": v1's floating button, cards and mini-map, over Waze full screen. Home brings v2 back. */
        @JavascriptInterface
        fun dockV1() {
            HomeLog.add("HOME", "owner opened Dock v1")
            io.post { DockLink.call(this@HomeActivity, "v1", "on"); openPrimaryFull() }
        }

        @JavascriptInterface
        fun setPrimary(pkg: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            val loc = IntArray(2)
            main.post {
                web.getLocationOnScreen(loc)
                placeZone(Rect((l * dpr).toInt() + loc[0], (t * dpr).toInt() + loc[1], (r * dpr).toInt() + loc[0], (b * dpr).toInt() + loc[1]), pkg)
            }
        }

        @JavascriptInterface fun apps(): String = AppList.json(this@HomeActivity)
        /** Drive history for the travel map: "past" or "today" (see [Drives.json]). */
        @JavascriptInterface fun drives(part: String): String = runCatching { Drives.json(part) }.getOrDefault("{}")

        /** Any other app: full screen, as usual (Video and embedding come later). */
        @JavascriptInterface
        fun openApp(pkg: String, cls: String) {
            main.post {
                runCatching { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { HomeLog.add("APPS", "can't open $pkg: ${it.message}") }
            }
        }

        /** Tapping the Wi-Fi or GPS pill: Dock starts fixing right away (SPEC §2). */
        @JavascriptInterface
        fun fix(which: String) {
            fixing = which
            fixingAt = System.currentTimeMillis()
            io.post { DockLink.call(this@HomeActivity, if (which == "gps") "fixGps" else "fixWifi") }
        }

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
                        "bookmarks" -> DockLink.call(this@HomeActivity, "places")?.getString("json") ?: "null"
                        "explore" -> loc?.let { DockLink.call(this@HomeActivity, "pois", "${it.latitude} ${it.longitude} 25")?.getString("json") } ?: "null"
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

        /** Navigate with Waze to a place: by name + address (the form that starts a named route, Dock's tests), else by point. */
        @JavascriptInterface
        fun navigate(name: String, address: String, lat: Double, lng: Double) {
            val q = listOf(name, address).filter { it.isNotBlank() }.joinToString(", ")
            val url = if (q.isNotBlank() && lat.isNaN()) "https://waze.com/ul?q=${android.net.Uri.encode(q)}&navigate=yes"
            else if (q.isNotBlank()) "https://waze.com/ul?q=${android.net.Uri.encode(q)}&ll=$lat,$lng&navigate=yes"
            else "https://waze.com/ul?ll=$lat,$lng&navigate=yes"
            main.post {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(Zone.WAZE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { HomeLog.add("NAV", "Waze: ${it.message}") }
            }
        }

        /** Explore: the place in Google Maps beside the map, in the secondary area (SPEC §4 exception). */
        @JavascriptInterface
        fun mapsBeside(name: String, lat: Double, lng: Double, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:$lat,$lng?q=$lat,$lng(${android.net.Uri.encode(name)})")).setPackage(MAPS)
            val rect = rectOf(l, t, r, b, dpr)
            main.post { beside.place(rect, MAPS, i) }
        }

        /** Video: another video app over the widget pages. */
        @JavascriptInterface
        fun appBeside(pkg: String, l: Double, t: Double, r: Double, b: Double, dpr: Double) {
            // Only Video opens apps beside the map (Chrome, video apps): no radio underneath.
            com.docunest.dock.home.radio.Radio.pause()
            val rect = rectOf(l, t, r, b, dpr)
            main.post { beside.place(rect, pkg) }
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
                android.webkit.CookieManager.getInstance().flush()
                video?.let { rootView.removeView(it); it.destroy() }
                video = null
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
                val v = video ?: WebView(this@HomeActivity).also { w ->
                    w.settings.javaScriptEnabled = true
                    w.settings.domStorageEnabled = true
                    w.settings.mediaPlaybackRequiresUserGesture = false
                    w.settings.setSupportMultipleWindows(false) // pop-up links open in the same view
                    w.webViewClient = WebViewClient()
                    w.webChromeClient = WebChromeClient()
                    android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                    android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
                    video = w
                    rootView.addView(w)
                }
                if (v.url != url && v.url?.startsWith(url.trimEnd('/')) != true) v.loadUrl(url)
                val lp = android.widget.FrameLayout.LayoutParams(rect.width(), rect.height())
                lp.leftMargin = rect.left; lp.topMargin = rect.top
                v.layoutParams = lp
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
            if (name !in setOf("gps", "packs", "trip")) return
            radioIo.post {
                val json = DockLink.call(this@HomeActivity, name)?.getString("json") ?: "null"
                main.post { web.evaluateJavascript("window.onDock && onDock(" + JSONObject.quote(name) + "," + JSONObject.quote(json) + ")", null) }
            }
        }

        /** What Dock's own buttons do: fixGps, fixGpsStop, unpark, park, packsInstall. */
        @JavascriptInterface
        fun dockDo(what: String) {
            if (what !in setOf("fixGps", "fixGpsStop", "unpark", "park", "packsInstall", "fixWifi")) return
            HomeLog.add("HOME", "asks Dock: $what")
            io.post { DockLink.call(this@HomeActivity, what) }
        }

        /** The weather page: 7-day grid around a place. Answered with Wx.onData(json). */
        @JavascriptInterface
        fun weatherLoad(lat: Double, lon: Double, spanLat: Double, spanLon: Double, cols: Int, rows: Int, day: Int) {
            radioIo.post {
                val json = runCatching { Weather.grid(lat, lon, spanLat, spanLon, userAgent, cols.coerceIn(4, 24), rows.coerceIn(3, 16), day.coerceIn(0, 6)) }
                    .onFailure { HomeLog.add("WX", "grid: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault("null")
                main.post { web.evaluateJavascript("window.Wx && Wx.onData(" + JSONObject.quote(json) + ")", null) }
            }
        }

        /**
         * Long press on Home: restart the primary app (Waze hangs sometimes) and send it back to the
         * last place sent to the car. The page blinks Home while [restartAt] is set.
         */
        @JavascriptInterface
        fun restartPrimary() {
            if (restartAt > 0) return
            restartAt = System.currentTimeMillis()
            restartStep = "stopping"
            HomeLog.add("HOME", "restart the primary app")
            io.post {
                try {
                    val pkg = if (embed.failed == null) embed.pkg ?: zone.pkg else zone.pkg
                    DockLink.root(this@HomeActivity, "am force-stop $pkg")
                    Thread.sleep(1200)
                    restartStep = "starting"
                    val done = java.util.concurrent.CountDownLatch(1)
                    main.post {
                        if (embed.failed == null) embed.restart(pkg) { done.countDown() }
                        else { zoneRect?.let { zone.place(it, pkg) }; done.countDown() }
                    }
                    done.await(20, java.util.concurrent.TimeUnit.SECONDS)
                    Thread.sleep(2500) // let it start before giving it the destination
                    lastSentPlace()?.let { p ->
                        restartStep = "route"
                        HomeLog.add("HOME", "restart: back to ${p.optString("title")}")
                        Bridge().navigate(p.optString("title"), p.optString("address"), p.optDouble("lat"), p.optDouble("lng"))
                    }
                } finally {
                    Thread.sleep(1500)
                    restartAt = 0L
                    restartStep = ""
                }
            }
        }

        /** Settings → Primary zone → Try again: embedding again (after it failed), else the window again. */
        @JavascriptInterface
        fun retryZone() {
            main.post {
                embed.reset()
                HomeLog.add("ZONE", "try again")
                zoneRect?.let { placeZone(it, embed.pkg ?: zone.pkg) }
            }
        }

        /** The zone's card: "Restart head unit now" (tapped twice in the page). */
        @JavascriptInterface fun restartHeadUnit() { io.post { DockLink.call(this@HomeActivity, "reboot", "confirmed") } }

        /** The zone's card: the primary app full screen, as a normal app (until windows work). */
        @JavascriptInterface
        fun openPrimaryFull() {
            main.post { packageManager.getLaunchIntentForPackage(pendingPkg)?.let { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
        }

        /** Settings: Car home as the HOME screen, or the launcher before it. */
        @JavascriptInterface
        fun homeScreen(on: Boolean) {
            io.post {
                val ok = DockLink.call(this@HomeActivity, "home", if (on) "on" else "off")?.getBoolean("ok") == true
                if (ok) getSharedPreferences("home", MODE_PRIVATE).edit().putBoolean("homeAsked", true).putBoolean("isHome", on).apply()
                safePush()
            }
        }

        /** Wheel test page open / closed. */
        @JavascriptInterface fun wheelTest(on: Boolean) { main.post { wheelTestOn(on) } }

        /** Video closed: the radio comes back if the video paused it. */
        @JavascriptInterface fun videoDone() { com.docunest.dock.home.radio.Radio.resumeAfterVideo() }

        /** Settings: "ours" = the Car home keyboard, "previous" = the one before it. */
        @JavascriptInterface
        fun keyboard(which: String) { io.post { useKeyboard(which == "ours"); safePush() } }

        /** Radio controls: play|next|prev|station <id>|saved <file>|fav <id>|unfav <id>|block <id>|blockKind <kind>|unblockKind <kind>|rec on|off|cap <mb>. */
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
        const val MAPS = "com.google.android.apps.maps"
        const val CHROME = "com.android.chrome"
        private const val YT_TOGGLE = "(function(){var v=document.querySelector('video');if(!v)return;if(v.paused)v.play();else v.pause();})()"
        private const val YT_NEXT = "(function(){var b=document.querySelector('button[aria-label*=\"Next\" i],.ytp-next-button');" +
            "if(b){b.click();return;}document.dispatchEvent(new KeyboardEvent('keydown',{key:'N',code:'KeyN',shiftKey:true,keyCode:78,bubbles:true}));})()"
        private const val YT_PREV = "(function(){var b=document.querySelector('button[aria-label*=\"Previous\" i],.ytp-prev-button');" +
            "if(b){b.click();return;}var v=document.querySelector('video');if(v&&v.currentTime>5){v.currentTime=0;return;}history.back();})()"
    }
}
