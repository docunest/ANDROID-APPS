package com.docunest.dock.home

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONObject

/**
 * The Video panel's web part (owner, 2026-12-24): every YouTube video plays in a page of ours (assets/home/yt.html, YouTube's
 * embedded player over the whole area), wherever its address comes from: a link sent to the car, a bookmark, or a tap on
 * YouTube's own site. That site stays open underneath for looking around, but doesn't play by itself. Only a video that
 * may not be embedded plays on YouTube's page. Main thread only.
 */
@SuppressLint("SetJavaScriptEnabled")
class VideoWeb(private val context: Context, private val root: ViewGroup, /** {id, list, title, browse, player, back, clean} for the panel's header. */ private val tell: (JSONObject) -> Unit, /** The player's ☰ menu: "save", "back", "list" or "close". */ private val act: (String) -> Unit) {
    private var browser: WebView? = null
    private var player: WebView? = null
    private var lp = FrameLayout.LayoutParams(0, 0)
    private var now: YtLink? = null
    private var title = ""
    /** Not embeddable: this one may play on YouTube's page. */
    private var allowed: String? = null

    fun place(l: Int, t: Int, w: Int, h: Int) {
        lp = FrameLayout.LayoutParams(w, h).apply { leftMargin = l; topMargin = t }
        listOfNotNull(browser, player).forEach { it.layoutParams = FrameLayout.LayoutParams(lp) }
    }

    fun open(url: String) { val l = YtLink.parse(url); if (l != null) play(l) else browse(url) }

    /** From the player back to YouTube's site, where it was; on the site, one page back. */
    fun back() {
        val b = browser
        if (b == null) browse(START)
        else if (player == null) { allowed = null; now = null; if (b.canGoBack()) b.goBack() else b.loadUrl(START) }
        else { closePlayer(); allowed = null; b.visibility = View.VISIBLE; report() }
    }

    /** YouTube's site without logo, menus, ads and Shorts (assets/home/ytclean.js), or whole: that's where logging in is. Kept. */
    private val prefs = context.getSharedPreferences("video", Context.MODE_PRIVATE)
    private var clean = prefs.getBoolean("clean", true)
    private val cleaner by lazy { context.assets.open("home/ytclean.js").bufferedReader().use { it.readText() } }
    private fun tidy(v: WebView, u: String?) { if (YouTubeWindow.has(u)) v.evaluateJavascript("$cleaner\n;__clean($clean)", null) }
    fun clean(on: Boolean) { clean = on; prefs.edit().putBoolean("clean", on).apply(); browser?.let { tidy(it, it.url) }; report() }

    /** "music", "talk" (podcasts) or "": what YouTube's lists show (assets/home/ytfilter.js, channels.json). */
    private var pick = prefs.getString("pick", "").orEmpty()
    private val filter by lazy { context.assets.open("home/ytfilter.js").bufferedReader().use { it.readText() } }
    private val known by lazy { runCatching { JSONObject(context.assets.open("home/channels.json").bufferedReader().use { it.readText() }).getString("known") }.getOrDefault("") }
    private fun sift(v: WebView, u: String?) {
        if (!YouTubeWindow.has(u)) return
        if (pick.isEmpty()) { v.evaluateJavascript("window.__pick&&__pick('')", null); return }
        // The list of known channels is long: handed over once a page.
        v.evaluateJavascript("$filter\n;__pick('$pick');!!window.__knows") { r ->
            if (r == "true" || pick != "talk") return@evaluateJavascript
            v.evaluateJavascript("if(!window.__knows){window.__knows=1;__pick('talk'," + JSONObject.quote(known) + ")}", null)
        }
    }
    fun pick(mode: String) {
        pick = mode.takeIf { it in setOf("music", "talk") }.orEmpty()
        prefs.edit().putString("pick", pick).apply(); browser?.let { sift(it, it.url) }; report()
    }

    /** YouTube's page asks about channels we don't know. It can only name handles; the answer is which of them are fine. */
    private inner class Asker {
        @JavascriptInterface fun ask(handles: String) {
            val l = handles.split(' ').filter { ChannelCheck.HANDLE.matches(it) }.distinct().take(50)
            if (l.isEmpty()) return
            Thread {
                val good = runCatching { ChannelCheck.good(context, l) }.getOrElse { HomeLog.add("VIDEO", "channels: ${it.message?.take(120)}"); return@Thread }
                root.post { browser?.evaluateJavascript("window.__good&&__good(" + org.json.JSONArray(good) + ")", null) }
            }.start()
        }
    }

    private val pos = VideoPos(prefs.getString("pos", null))
    /** For the player's menu: is it saved, is there a list to go back to. */
    fun info(json: String) { player?.evaluateJavascript("window.Y&&Y.info($json)", null) }

    fun toFront() { browser?.bringToFront(); player?.bringToFront() }

    fun close() {
        CookieManager.getInstance().flush() // logins stay
        closePlayer(); browser?.let { root.removeView(it); it.destroy() }; browser = null; allowed = null
    }

    /** Wheel keys: "toggle", "next" or "prev". False = no YouTube here. */
    fun key(what: String): Boolean {
        player?.let { it.evaluateJavascript("window.Y&&Y.key('$what')", null); return true }
        val b = browser?.takeIf { YouTubeWindow.has(it.url) } ?: return false
        b.evaluateJavascript(when (what) { "next" -> NEXT; "prev" -> PREV; else -> TOGGLE }, null)
        return true
    }

    private fun browse(url: String) {
        closePlayer()
        val b = browser ?: newView().also { w ->
            w.addJavascriptInterface(Asker(), "CarPick")
            w.webViewClient = object : WebViewClient() {
                private fun seen(v: WebView, u: String?) {
                    if (YouTubeWindow.has(u)) v.evaluateJavascript(YouTubeWindow.JS, null)
                    tidy(v, u); sift(v, u)
                    val l = YtLink.parse(u)
                    if (l?.id != null && l.id == allowed) { now = l; report(); return }
                    if (YouTubeWindow.has(u)) v.evaluateJavascript(QUIET, null)
                    // A playlist's own page is for choosing; only a video starts the player.
                    if (l?.id != null) { v.evaluateJavascript(LEAVE, null); play(l) } else if (player == null) { now = null; report() }
                }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val u = r.url.toString()
                    if (r.url.scheme != "https" && r.url.scheme != "http") return true // "open in the app"
                    val l = YtLink.parse(u)?.takeIf { it.id != null && it.id != allowed } ?: return false
                    if (!r.isForMainFrame) return false
                    play(l); return true
                }
                override fun onPageStarted(v: WebView, u: String?, i: android.graphics.Bitmap?) { if (YouTubeWindow.has(u)) v.evaluateJavascript(YouTubeWindow.JS, null) }
                override fun onPageCommitVisible(v: WebView, u: String?) = seen(v, u)
                override fun onPageFinished(v: WebView, u: String?) = seen(v, u)
                /** YouTube's site changes its address without loading a page: this is where a tapped video shows up. */
                override fun doUpdateVisitedHistory(v: WebView, u: String?, reload: Boolean) = seen(v, u)
            }
            browser = w
        }
        b.visibility = View.VISIBLE
        if (b.url != url) b.loadUrl(url)
        report()
    }

    private fun play(l: YtLink) {
        if (player != null && l == now) return
        now = l; title = ""; allowed = null
        HomeLog.add("VIDEO", "player: ${l.id ?: "playlist"}${if (l.id != null && l.list != null) " in a list" else ""}")
        browser?.visibility = View.INVISIBLE
        val go = "Y.load(" + JSONObject().put("id", l.id ?: "").put("list", l.list ?: "").put("start", l.startS) + ")"
        val p = player
        if (p != null) { p.evaluateJavascript(go, null); report(); return }
        player = newView().also { w ->
            w.addJavascriptInterface(Bridge(), "Car")
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, u: String?) { now?.let { n -> v.evaluateJavascript("Y.load(" + JSONObject().put("id", n.id ?: "").put("list", n.list ?: "").put("start", n.startS) + ")", null) } }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (!r.isForMainFrame) return false
                    // The player's own links: another video plays here, the rest opens YouTube's site.
                    val u = r.url.toString()
                    if (YouTubeWindow.has(u)) v.post { open(u) }
                    return true
                }
            }
            // YouTube plays only for a page with an address (error 153 without one): our server's, nothing is loaded from there.
            val html = context.assets.open("home/yt.html").bufferedReader().use { it.readText() }
            w.loadDataWithBaseURL(BuildConfig.SERVER_URL + "/car-player", html, "text/html", "utf-8", null)
        }
        report()
    }

    private fun closePlayer() { player?.let { root.removeView(it); it.destroy() }; player = null; if (allowed == null) now = null; title = "" }

    private fun report() = tell(JSONObject().put("id", now?.id ?: "").put("list", now?.list ?: "").put("title", title).put("browse", browser != null && player != null).put("player", player != null)
        .put("back", browser?.canGoBack() == true).put("clean", clean).put("pick", pick))

    private fun newView() = WebView(context).also { w ->
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.setSupportMultipleWindows(false) // pop-up links open in the same view
        w.setBackgroundColor(0xFF000000.toInt())
        w.webChromeClient = WebChromeClient()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        root.addView(w, FrameLayout.LayoutParams(lp))
    }

    /** Heard by our page and, inside it, YouTube's: so it can only name a video. */
    private inner class Bridge {
        @JavascriptInterface fun playing(id: String, name: String) = post {
            if (id.length != 11 || player == null) return@post
            now = YtLink(id, now?.list, 0); title = name.take(200); report()
        }
        @JavascriptInterface fun at(id: String, t: Int, d: Int) = post {
            if (id.length != 11 || player == null) return@post
            if (pos.at(id, now?.list, t, d, System.currentTimeMillis())) prefs.edit().putString("pos", pos.toString()).apply()
        }
        @JavascriptInterface fun menu(what: String) = post { if (player != null && what in setOf("save", "back", "list", "close", "bar")) act(what) }
        @JavascriptInterface fun log(s: String) = HomeLog.add("VIDEO", s.take(160))
        /** May not be embedded: on YouTube's own page then. */
        @JavascriptInterface fun ownPage(id: String) = post {
            val l = YtLink(id, null, 0); if (id.length != 11 || player == null) return@post
            HomeLog.add("VIDEO", "$id may not be embedded: YouTube's page")
            allowed = id; now = l; browse(l.watch)
        }
        private fun post(what: () -> Unit) { root.post { what() } }
    }

    private companion object {
        const val START = "https://m.youtube.com/"
        /** YouTube's site is for choosing: nothing plays there (previews, or the video for a moment before our player has it). */
        const val QUIET = "(function(){if(window.__quiet)return;window.__quiet=1;var p=HTMLMediaElement.prototype;p.play=function(){return Promise.reject(new DOMException('','NotAllowedError'))};" +
            "[].forEach.call(document.querySelectorAll('video'),function(v){v.pause()})})()"
        const val LEAVE = "(function(){[].forEach.call(document.querySelectorAll('video'),function(v){v.pause()});if(/^\\/(watch|shorts|live)/.test(location.pathname)&&history.length>1)history.back()})()"
        const val TOGGLE = "(function(){var v=document.querySelector('video');if(!v)return;if(v.paused)v.play();else v.pause();})()"
        const val NEXT = "(function(){var b=document.querySelector('button[aria-label*=\"Next\" i],.ytp-next-button');if(b)b.click()})()"
        const val PREV = "(function(){var v=document.querySelector('video');if(v)v.currentTime=0})()"
    }
}
