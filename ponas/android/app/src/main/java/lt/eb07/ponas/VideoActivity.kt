package lt.eb07.ponas

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Curated YouTube (owner 2026-12-23). The page with tabs, series and the player is MapPal's
 * /ponas/video.html, so it changes without a new APK. This activity adds what a page can't do:
 *  - the bar on top with the time left, and the "time is up" cover (rules: [VideoTime]);
 *  - the parent's PIN (🔒): more time, unlimited, stop now;
 *  - videos whose owner switched embedding off: YouTube's own mobile page, held to that one video.
 *
 * Runs in the ":game" process like the games: a fresh browser each time, ended when it closes.
 */
class VideoActivity : Activity() {

    companion object {
        private const val TAG = "PonasVideo"
        private const val ORIGIN = "https://map-pal-mike-base.vercel.app"
        private const val PAGE = "$ORIGIN/ponas/video.html"
        private const val TICK_MS = 1000L
        /** The page says "playing" every 2 s; without that the clock stops. */
        private const val HEARTBEAT_MS = 5000L

        fun intent(ctx: Context): Intent = Intent(ctx, VideoActivity::class.java)

        /** On YouTube's page: only the player, filling the screen; no search, comments or suggestions. */
        private const val TIDY = """(function(){
            if(!document.getElementById('ponas-css')&&document.head){var s=document.createElement('style');s.id='ponas-css';s.textContent=
            'ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer,ytm-comments-entry-point-header-renderer,ytm-item-section-renderer,ytm-slim-video-metadata-section-renderer,ytm-engagement-panel-section-list-renderer,.watch-below-the-player,.related-chips-slot-wrapper,.mobile-topbar-header,.ytp-endscreen-content,.ytp-ce-element,.ytp-pause-overlay,.ytm-autonav-bar{display:none!important}'+
            'html,body{background:#000!important;overflow:hidden!important}'+
            '#player-container-id{position:fixed!important;top:0!important;left:0!important;width:100vw!important;height:100vh!important;z-index:9}';
            document.head.appendChild(s)}
            var v=document.querySelector('video'),ad=!!document.querySelector('.ad-showing');
            return v?((!v.paused&&!v.ended?'play':'stop')+(v.ended&&!ad?' end':'')):'none'})()"""
        private const val PAUSE = "document.querySelectorAll('video').forEach(function(v){v.pause()});window.ponasPause&&ponasPause()"
        private const val RESUME = "window.ponasResume?ponasResume():document.querySelectorAll('video').forEach(function(v){v.play()})"
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var time: VideoTime
    private lateinit var stage: FrameLayout
    private lateinit var timeText: TextView
    private lateinit var dayText: TextView
    private lateinit var fill: View
    private lateinit var rest: View
    private lateinit var fillShape: GradientDrawable
    private lateinit var cover: LinearLayout
    private lateinit var coverIcon: TextView
    private lateinit var coverText: TextView
    private lateinit var coverRetry: TextView

    private var webView: WebView? = null
    private var fullscreen: View? = null
    private var fullscreenDone: WebChromeClient.CustomViewCallback? = null

    /** The video open on YouTube's own page, or null on ours. */
    private var fullId: String? = null
    private var endSeen = 0
    private var fullPlaying = false
    private var pagePlayingAt = 0L
    private var lastTick = 0L
    private var savedAt = 0L
    private var menuOpen = false
    private var offline = false
    private var timeUp = false
    private var resumed = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Immersive.hide(window)
        time = VideoStore.load(this)
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true)

        val wv = WebView(this)
        wv.setBackgroundColor(Color.parseColor("#FFF3E0"))
        wv.isHapticFeedbackEnabled = false
        wv.isLongClickable = false
        wv.setOnLongClickListener { true }
        wv.isVerticalScrollBarEnabled = false
        wv.overScrollMode = View.OVER_SCROLL_NEVER
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(false)
            textZoom = 100
            setGeolocationEnabled(false)
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
            // "Reject all" in YouTube's EU cookie question, so the child never meets it.
            setCookie("https://www.youtube.com", "SOCS=CAI; Domain=.youtube.com; Path=/; Secure; Max-Age=31536000")
        }
        wv.webViewClient = client
        wv.webChromeClient = chrome
        wv.setDownloadListener { _, _, _, _, _ -> }
        // Only our own page may talk to the app, not YouTube's frames inside it.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(wv, "PonasVideo", setOf(ORIGIN)) { _, message, _, isMainFrame, _ ->
                if (isMainFrame) onPageMessage(message.data ?: "")
            }
        }
        webView = wv
        setContentView(buildUi(wv))
        wv.loadUrl(PAGE)
        renderTime()
    }

    // ---- The page -------------------------------------------------------------------------

    private fun onPageMessage(text: String) {
        val o = try { JSONObject(text) } catch (_: Exception) { return }
        when (o.optString("t")) {
            "play" -> pagePlayingAt = if (o.optBoolean("on")) SystemClock.elapsedRealtime() else 0L
            "limits" -> {
                time = time.copy(
                    sessionMax = o.optInt("session", 25).coerceIn(1, 1440) * 60,
                    dayMax = o.optInt("day", 60).coerceIn(1, 1440) * 60,
                    breakLen = o.optInt("break", 30).coerceIn(0, 1440) * 60,
                )
                VideoStore.save(this, time)
                renderTime()
            }
            "full" -> openFull(o.optString("id"))
        }
    }

    private fun openFull(id: String) {
        if (!Regex("^[A-Za-z0-9_-]{11}$").matches(id)) return
        fullId = id
        endSeen = 0
        fullPlaying = false
        pagePlayingAt = 0L
        webView?.loadUrl("https://m.youtube.com/watch?v=$id")
    }

    private fun leaveFull(how: String) {
        val id = fullId ?: return
        fullId = null
        fullPlaying = false
        chrome.onHideCustomView()
        webView?.loadUrl("$PAGE#$how=$id")
    }

    /** On YouTube's page only the chosen video's address is allowed (and Google's cookie question). */
    private fun allowed(url: Uri): Boolean {
        if (url.scheme != "https") return false
        val host = url.host ?: return false
        val id = fullId ?: return host == Uri.parse(ORIGIN).host && url.path == "/ponas/video.html"
        if (host == "consent.youtube.com" || host == "consent.google.com") return true
        return (host == "m.youtube.com" || host == "www.youtube.com") && url.path == "/watch" && url.getQueryParameter("v") == id
    }

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame && !allowed(request.url)

        /** YouTube changes videos inside the page (autoplay, a tapped suggestion): then go back to our list. */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (fullId != null && url.contains("youtube.com") && !allowed(Uri.parse(url))) leaveFull(if (endSeen > 0) "done" else "back")
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (fullId != null) view.evaluateJavascript(TIDY, null)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            Log.w(TAG, "page failed: ${error.errorCode} ${error.description}")
            offline = true
            renderCover()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            destroyWebView()
            finish()
            return true
        }
    }

    private val chrome = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        /** Full screen from YouTube's button stays under our bar, so the time left is always visible. */
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (fullscreen != null) { callback.onCustomViewHidden(); return }
            fullscreen = view
            fullscreenDone = callback
            stage.addView(view, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        override fun onHideCustomView() {
            val v = fullscreen ?: return
            fullscreen = null
            stage.removeView(v)
            fullscreenDone?.onCustomViewHidden()
            fullscreenDone = null
        }
    }

    // ---- The clock ------------------------------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val playing = if (fullId != null) fullPlaying else pagePlayingAt > 0 && now - pagePlayingAt < HEARTBEAT_MS
            // whole seconds only; the rest is carried over to the next tick
            val seconds = ((now - lastTick) / 1000).toInt().coerceAtMost(5)
            if (now - lastTick > 5000) lastTick = now else lastTick += seconds * 1000L
            val wall = System.currentTimeMillis()
            time = if (playing) time.watched(seconds, wall) else time.at(wall)
            if (playing && now - savedAt > 5000) { savedAt = now; VideoStore.save(this@VideoActivity, time) }
            if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // still playing behind the cover or the parent's menu (it was just loading): stop it again
            if (playing && (time.out || menuOpen)) js(PAUSE)
            if (fullId != null) watchFull()
            renderTime()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun watchFull() {
        val id = fullId
        webView?.evaluateJavascript(TIDY) { r ->
            if (fullId != id) return@evaluateJavascript
            val state = r?.trim('"') ?: ""
            fullPlaying = state.startsWith("play")
            endSeen = if (state.endsWith("end")) endSeen + 1 else 0
            if (endSeen >= 2) leaveFull("done")
        }
    }

    private fun js(code: String) { webView?.evaluateJavascript(code, null) }

    private fun renderTime() {
        val t = time
        val low = !t.unlimited && t.left <= 120
        timeText.text = when {
            t.unlimited -> "∞"
            t.left >= 60 || t.left == 0 -> "⏳ ${(t.left + 59) / 60} min"
            else -> "⏳ ${t.left} s"
        }
        dayText.text = if (t.unlimited) "" else "☀ ${(t.dayLeft + 59) / 60} min"
        val part = if (t.unlimited) 1f else (t.left.toFloat() / maxOf(t.sessionMax, t.left)).coerceIn(0f, 1f)
        (fill.layoutParams as LinearLayout.LayoutParams).weight = part
        (rest.layoutParams as LinearLayout.LayoutParams).weight = 1f - part
        fill.requestLayout()
        fillShape.setColor(Color.parseColor(if (t.unlimited) "#42A5F5" else if (low) "#FB8C00" else "#66BB6A"))
        if (t.out != timeUp) {
            timeUp = t.out
            VideoStore.save(this, t)
            if (timeUp) js(PAUSE) else if (resumed && !menuOpen) js(RESUME)
        }
        renderCover()
    }

    private fun renderCover() {
        cover.visibility = if (timeUp || offline) View.VISIBLE else View.GONE
        coverRetry.visibility = if (offline && !timeUp) View.VISIBLE else View.GONE
        if (timeUp) {
            val next = time.nextAt()
            coverIcon.text = "🌙"
            coverText.text = if (next == null) "Šiandien viskas!\nIki rytojaus"
            else "Laikas baigėsi!\nVėl nuo ${SimpleDateFormat("H:mm", Locale.US).format(Date(next))}"
        } else if (offline) {
            coverIcon.text = "📶"
            coverText.text = "Nėra interneto"
        }
    }

    // ---- UI -------------------------------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun label(sp: Float, color: String) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor(color))
        gravity = Gravity.CENTER
        maxLines = 1
        isHapticFeedbackEnabled = false
    }

    private fun round(text: String, desc: String, onTap: () -> Unit) = label(22f, "#FFFFFF").apply {
        this.text = text
        contentDescription = desc
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#8D6E63")) }
        setOnClickListener { onTap() }
    }

    private fun buildUi(wv: WebView): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setBackgroundColor(Color.parseColor("#FFE0B2"))
        }
        bar.addView(round("←", "Back") { goBack() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        // the time left: a bar that shrinks (for a child who can't read numbers) and the minutes
        fillShape = GradientDrawable().apply { cornerRadius = dp(11).toFloat() }
        fill = View(this).apply { background = fillShape }
        rest = View(this)
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply { cornerRadius = dp(11).toFloat(); setColor(Color.WHITE) }
            addView(fill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(rest, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
        }
        bar.addView(track, LinearLayout.LayoutParams(0, dp(22), 1f).apply { marginStart = dp(12); marginEnd = dp(10) })
        timeText = label(20f, "#3E2723")
        bar.addView(timeText)
        dayText = label(14f, "#8D6E63").apply { setPadding(dp(10), 0, 0, 0) }
        bar.addView(dayText)
        bar.addView(round("🔒", "Parent") { parentMenu() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(12) })

        coverIcon = label(72f, "#FFFFFF")
        coverText = label(26f, "#FFFFFF").apply { maxLines = 3; setPadding(0, dp(6), 0, dp(6)) }
        coverRetry = round("↻", "Try again") { offline = false; fullId = null; webView?.loadUrl(PAGE); renderCover() }
        cover = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#283593"))
            isClickable = true // nothing behind it can be tapped
            visibility = View.GONE
            addView(coverIcon)
            addView(coverText)
            addView(coverRetry, LinearLayout.LayoutParams(dp(80), dp(80)))
        }
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        stage = FrameLayout(this).apply {
            addView(wv, FrameLayout.LayoutParams(match, match))
            addView(cover, FrameLayout.LayoutParams(match, match))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(match, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(stage, LinearLayout.LayoutParams(match, 0, 1f))
        }
    }

    private fun parentMenu() {
        if (menuOpen) return
        menuOpen = true
        js(PAUSE)
        val closed = {
            menuOpen = false
            time = VideoStore.load(this)
            renderTime()
            if (resumed && !time.out) js(RESUME)
            Immersive.hide(window)
        }
        VideoStore.save(this, time)
        ParentMenu.askPin(this, onCancel = closed) { ParentMenu.videoMenu(this, closed) }
    }

    private fun goBack() {
        val wv = webView
        when {
            wv == null || timeUp || offline -> finish()
            fullscreen != null -> chrome.onHideCustomView()
            fullId != null -> leaveFull("back")
            else -> wv.evaluateJavascript("window.ponasBack?ponasBack():false") { if (it != "true") finish() }
        }
    }

    @Deprecated("Back goes one step back in the videos")
    @Suppress("DEPRECATION")
    override fun onBackPressed() = goBack()

    override fun onResume() {
        super.onResume()
        resumed = true
        Immersive.hide(window)
        webView?.onResume()
        webView?.resumeTimers()
        lastTick = SystemClock.elapsedRealtime()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(tick)
        js(PAUSE)
        VideoStore.save(this, time)
        pagePlayingAt = 0L
        fullPlaying = false
        webView?.onPause()
        webView?.pauseTimers()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Immersive.hide(window)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        destroyWebView()
        val finishing = isFinishing
        super.onDestroy()
        if (finishing) Process.killProcess(Process.myPid())
    }

    private fun destroyWebView() {
        val wv = webView ?: return
        webView = null
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.stopLoading()
        wv.destroy()
    }
}
