package com.docunest.dock.home.core

import com.docunest.dock.home.BuildConfig
import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The owner's own apps on the head unit: kept installed and current, so they reach the car without anyone at it, and
 * what Car home's Updates page shows and does (owner, 2026-12-22). CI publishes each as releases "<prefix><build>".
 * All installed from here with root, one after the other. Installing Car home ends this very process: [BootReceiver] goes on.
 *
 * Removed by hand after it was installed once → left alone, until "Install" is tapped.
 */
object OwnApps {
    class App(val pkg: String, val name: String, val prefix: String, val asset: String)
    class Release(val build: Int, val url: String, val size: Long, val at: String)

    private const val DOCK = "com.docunest.dock"
    const val RESTART = "com.docunest.restart"
    val ALL = listOf(
        App(CoreLink.HOME_PACKAGE, "Car home", "dock-home-v", "dock-home.apk"),
        App(DOCK, "Old Dock (backup)", "dock-v", "dock.apk"),
        App(RESTART, "Restart", "dock-restart-v", "dock-restart.apk"),
    )
    private const val RETRY_FAILED_MS = 30 * 60_000L
    private fun sp(c: Context) = c.getSharedPreferences("core_own_apps", Context.MODE_PRIVATE)
    private val doing = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The newest release of [app] among GitHub's [releases]. Pure: tested. */
    fun newest(app: App, releases: JSONArray): Release? = (0 until releases.length()).map { releases.getJSONObject(it) }.mapNotNull { r ->
        val b = r.optString("tag_name").takeIf { it.startsWith(app.prefix) }?.removePrefix(app.prefix)?.toIntOrNull() ?: return@mapNotNull null
        val assets = r.optJSONArray("assets") ?: return@mapNotNull null
        val a = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == app.asset } ?: return@mapNotNull null
        Release(b, a.getString("browser_download_url"), a.optLong("size"), r.optString("published_at"))
    }.maxByOrNull { it.build }

    private fun known(c: Context, app: App): Release? = sp(c).getString("rel ${app.pkg}", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        ?.let { Release(it.getInt("build"), it.getString("url"), it.optLong("size"), it.optString("at")) }

    /** Asks GitHub what's newest. An unchanged answer (304) costs nothing. */
    fun refresh(c: Context) {
        val conn = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=100").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        sp(c).getString("etag", null)?.let { conn.setRequestProperty("If-None-Match", it) }
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        try {
            when (conn.responseCode) {
                304 -> {}
                200 -> {
                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    val e = sp(c).edit().putString("etag", conn.getHeaderField("ETag"))
                    for (a in ALL) newest(a, arr)?.let { e.putString("rel ${a.pkg}", JSONObject().put("build", it.build).put("url", it.url).put("size", it.size).put("at", it.at).toString()) }
                    e.apply()
                }
                else -> throw java.io.IOException("GitHub ${conn.responseCode}")
            }
            sp(c).edit().putLong("checkedAt", System.currentTimeMillis()).apply()
            checkFailed = false
        } finally {
            conn.disconnect()
        }
    }

    /** From [Updater], every few minutes. */
    fun check(c: Context) {
        refresh(c)
        // Car home last: its install closes this process too. Dock is only a backup now: kept current while it is there, never put back.
        for (a in ALL.sortedBy { it.pkg == CoreLink.HOME_PACKAGE }) if (a.pkg != DOCK || installed(c, DOCK) != null) runCatching { update(c, a, force = false) }.onFailure { doing.remove(a.pkg); DebugLog.log("HOME", "install ${a.name} failed: ${it.message}") }
    }

    /** Installs the newest one. [force]: also when it's the same, was removed by hand or failed just now. Blocking. */
    private fun update(c: Context, app: App, force: Boolean) {
        val sp = sp(c); val have = installed(c, app.pkg); val once = "once ${app.pkg}"
        if (!force && have == null && sp.getBoolean(once, false)) return
        if (have != null && !sp.getBoolean(once, false)) sp.edit().putBoolean(once, true).apply()
        val rel = known(c, app) ?: return
        if (!force && (rel.build <= (have ?: 0) || (sp.getInt("failed ${app.pkg}", 0) == rel.build && System.currentTimeMillis() - sp.getLong("failedAt ${app.pkg}", 0) < RETRY_FAILED_MS))) return
        // Car home fills the screen: the owner is asked first (once the file is here). The others install without anyone noticing.
        val asks = !force && have != null && app.pkg == CoreLink.HOME_PACKAGE
        if (asks && !UpdateAsk.due(c, app.pkg, rel.build)) return

        val file = File(c.coreCache, "${app.asset}-${rel.build}"); var keep = false
        c.coreCache.listFiles { f -> f.name.startsWith("${app.asset}-") && f.name !in setOf(file.name, file.name + ".part", file.name + ".part.url") }?.forEach { it.delete() }
        try {
            if (!file.exists()) { // there already after "In 30 min"
                DebugLog.log("HOME", "${app.name} ${have?.let { "v$it" } ?: "not installed"} → v${rel.build}: downloading")
                doing[app.pkg] = "Downloading…"
                download(rel.url, file)
            }
            if (asks) {
                doing[app.pkg] = "Ready to install"
                val a = UpdateAsk.ask(c, app.pkg, app.name, "2.${rel.build}", rel.build)
                keep = a == UpdateAsk.Answer.LATER
                if (a != UpdateAsk.Answer.NOW) return
            }
            doing[app.pkg] = "Installing…"
            // Car home was on the screen: BootReceiver brings it back after the install.
            if (app.pkg == CoreLink.HOME_PACKAGE && CoreLink.Now.homeSeenAt > 0 && android.os.SystemClock.elapsedRealtime() - CoreLink.Now.homeSeenAt < 90_000)
                sp.edit().putLong("reopen", System.currentTimeMillis()).commit()
            val staged = "/data/local/tmp/${app.asset}"
            val ok = Root.runLong(
                120_000,
                "settings put global verifier_verify_adb_installs 0",
                "cp '${file.absolutePath}' $staged", "chmod 644 $staged",
                "pm install -r -d $staged", "r=\$?", "rm -f $staged", "(exit \$r)",
            )
            DebugLog.log("HOME", "install ${app.name} v${rel.build}: ${if (ok) "ok" else "FAILED"}")
            if (ok) {
                sp.edit().putBoolean(once, true).remove("failed ${app.pkg}").apply()
                afterInstall(app)
            } else sp.edit().putInt("failed ${app.pkg}", rel.build).putLong("failedAt ${app.pkg}", System.currentTimeMillis()).apply()
        } finally {
            if (!keep) file.delete()
            doing.remove(app.pkg)
        }
    }

    private fun afterInstall(app: App) {
        if (app.pkg == CoreLink.HOME_PACKAGE) {
            // What Car home needs to show speed, the trip map and the sun times while other apps are in front.
            Root.run(
                "pm grant ${app.pkg} android.permission.ACCESS_FINE_LOCATION",
                "pm grant ${app.pkg} android.permission.ACCESS_COARSE_LOCATION",
                "appops set ${app.pkg} SYSTEM_ALERT_WINDOW allow",
            )
            // Updated from its own page: it was closed for the install, so back on screen.
            if (CoreLink.Now.homeSeenAt > 0 && android.os.SystemClock.elapsedRealtime() - CoreLink.Now.homeSeenAt < 90_000) startHome()
        }
        // Its button in the pull-down and its notification appear once it has run.
        if (app.pkg == RESTART) Root.run("am broadcast -f 32 -n $RESTART/.StartReceiver -a $RESTART.SHOW", "cmd statusbar add-tile $RESTART/.RestartTile")
    }

    /** Once: Car home was on the screen when its update began, moments ago. */
    fun reopen(c: Context): Boolean = sp(c).run { val t = getLong("reopen", 0); edit().remove("reopen").apply(); System.currentTimeMillis() - t in 0..5 * 60_000L }

    fun startHome() = Root.run("am start -n ${CoreLink.HOME_PACKAGE}/.HomeActivity")
    /** Car home closed completely and opened again. */
    fun restartHome() = Root.run("am force-stop ${CoreLink.HOME_PACKAGE}", "sleep 1", "am start -n ${CoreLink.HOME_PACKAGE}/.HomeActivity")

    // ---- Car home's Updates page ----
    fun json(c: Context): String {
        val out = JSONArray()
        for (a in ALL) {
            val i = runCatching { c.packageManager.getPackageInfo(a.pkg, 0) }.getOrNull(); val r = known(c, a)
            val o = JSONObject().put("pkg", a.pkg).put("name", a.name)
            if (i != null) o.put("build", installed(c, a.pkg)).put("ver", i.versionName).put("size", i.applicationInfo?.sourceDir?.let { File(it).length() } ?: 0).put("at", i.lastUpdateTime)
            if (r != null) o.put("newBuild", r.build).put("newSize", r.size).put("newAt", r.at)
            val now = doing[a.pkg]
            if (now != null) o.put("busy", now) else if (sp(c).getInt("failed ${a.pkg}", 0) == r?.build && r != null) o.put("failed", true)
            out.put(o)
        }
        return JSONObject().put("apps", out).put("checkedAt", sp(c).getLong("checkedAt", 0)).put("checking", checking).put("checkFailed", checkFailed).put("home", HomeScreen.json(c)).toString()
    }

    @Volatile private var checking = false
    @Volatile private var checkFailed = false
    /** The page's "Check now", and once when it opens. */
    fun checkNow(c: Context) {
        if (checking) return
        checking = true
        Updater.post {
            try {
                runCatching { refresh(c) }.onSuccess { checkFailed = false }.onFailure { checkFailed = true; DebugLog.log("HOME", "release check: $it") }
            } finally { checking = false }
        }
    }
    fun force(c: Context, pkg: String): Boolean {
        val app = ALL.firstOrNull { it.pkg == pkg } ?: return false
        DebugLog.log("HOME", "owner: update ${app.name} now")
        doing[pkg] = "Checking…"
        Updater.post {
            runCatching { refresh(c) }
            runCatching { update(c, app, force = true) }.onFailure { DebugLog.log("HOME", "install ${app.name} failed: ${it.message}") }
            doing.remove(pkg)
        }
        return true
    }

    private fun installed(c: Context, pkg: String): Int? = runCatching {
        val info = c.packageManager.getPackageInfo(pkg, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
    }.getOrNull()

    private fun download(url: String, file: File) {
        val tmp = File(file.path + ".part"); val of = File(file.path + ".part.url")
        // On a weak link a download breaks off often: go on where it stopped, if it's the same file (owner, 2026-12-26).
        val have = if (tmp.exists() && of.exists() && of.readText() == url) tmp.length() else 0L
        if (have == 0L) { tmp.delete(); of.writeText(url) }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        try {
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val code = c.responseCode
            // 416: nothing after what we have. Whole already, or no good: from the start next time.
            if (code == 416) { of.delete(); throw java.io.IOException("HTTP 416, starting over") }
            if (code != 200 && code != 206) throw java.io.IOException("HTTP $code")
            val more = code == 206
            val expected = c.contentLengthLong.let { if (it > 0 && more) it + have else it }
            if (more) DebugLog.log("UPDATE", "download goes on at ${have / 1024} KB")
            c.inputStream.use { input -> java.io.FileOutputStream(tmp, more).use { input.copyTo(it) } }
            if (expected > 0 && tmp.length() != expected) throw java.io.IOException("got ${tmp.length()} of $expected bytes")
            of.delete()
        } finally {
            c.disconnect()
        }
        if (!tmp.renameTo(file)) throw java.io.IOException("can't move the download")
    }
}
