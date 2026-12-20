package com.docunest.dock

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps Car home (v2, `com.docunest.dock.home`, its own APK built from dock/home/) installed and
 * current, so it reaches the head unit without anyone at the car. CI publishes it as releases
 * "dock-home-v<build>" with dock-home.apk. Runs only after Dock's own update check found Dock
 * current ([Updater]), on the same thread, with root `pm install` like Dock's own update.
 *
 * Removed by hand after it was installed once → left alone (never forced back).
 */
object HomeInstaller {
    private const val TAG_PREFIX = "dock-home-v"
    private const val RETRY_FAILED_MS = 30 * 60_000L

    fun check(context: Context) {
        val sp = context.getSharedPreferences("home_installer", Context.MODE_PRIVATE)
        val installed = installedBuild(context)
        if (installed == null && sp.getBoolean("installedOnce", false)) return
        if (installed != null && !sp.getBoolean("installedOnce", false)) sp.edit().putBoolean("installedOnce", true).apply()

        val conn = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=30").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        sp.getString("etag", null)?.let { conn.setRequestProperty("If-None-Match", it) }
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        val (build, url) = try {
            when (conn.responseCode) {
                304 -> sp.getInt("build", 0) to sp.getString("url", null)
                200 -> {
                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    val best = (0 until arr.length()).map { arr.getJSONObject(it) }.mapNotNull { r ->
                        val b = r.optString("tag_name").removePrefix(TAG_PREFIX).takeIf { r.optString("tag_name").startsWith(TAG_PREFIX) }?.toIntOrNull()
                            ?: return@mapNotNull null
                        val assets = r.optJSONArray("assets") ?: return@mapNotNull null
                        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == "dock-home.apk" }
                            ?: return@mapNotNull null
                        b to apk.getString("browser_download_url")
                    }.maxByOrNull { it.first }
                    sp.edit().putString("etag", conn.getHeaderField("ETag")).putInt("build", best?.first ?: 0).putString("url", best?.second).apply()
                    (best?.first ?: 0) to best?.second
                }
                else -> throw java.io.IOException("GitHub ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
        if (url == null || build <= (installed ?: 0)) return
        if (sp.getInt("failedBuild", 0) == build && System.currentTimeMillis() - sp.getLong("failedAt", 0) < RETRY_FAILED_MS) return

        DebugLog.log("HOME", "Car home ${installed?.let { "v$it" } ?: "not installed"} → v$build: downloading")
        val file = File(context.cacheDir, "dock-home-$build.apk")
        try {
            download(url, file)
            val staged = "/data/local/tmp/dock-home.apk"
            val ok = Root.runLong(
                120_000,
                "settings put global verifier_verify_adb_installs 0",
                "cp '${file.absolutePath}' $staged", "chmod 644 $staged",
                "pm install -r -d $staged", "r=\$?", "rm -f $staged", "(exit \$r)",
            )
            DebugLog.log("HOME", "install Car home v$build: ${if (ok) "ok" else "FAILED"}")
            if (ok) {
                sp.edit().putBoolean("installedOnce", true).apply()
                // What Car home needs to show speed, the trip map and the sun times while other apps are in front.
                Root.run(
                    "pm grant ${HomeLink.HOME_PACKAGE} android.permission.ACCESS_FINE_LOCATION",
                    "pm grant ${HomeLink.HOME_PACKAGE} android.permission.ACCESS_COARSE_LOCATION",
                    "appops set ${HomeLink.HOME_PACKAGE} SYSTEM_ALERT_WINDOW allow",
                    // Waze in Car home's map area: Android reads these only when it starts, so set them
                    // right away; they work from the next start of the car.
                    "settings put global force_resizable_activities 1",
                    // Freeform windows off: a floating Waze stays above the home screen (owner, 2026-12-20).
                    "settings put global enable_freeform_support 0",
                )
            } else {
                sp.edit().putInt("failedBuild", build).putLong("failedAt", System.currentTimeMillis()).apply()
            }
        } finally {
            file.delete()
        }
    }

    private fun installedBuild(context: Context): Int? = try {
        val info = context.packageManager.getPackageInfo(HomeLink.HOME_PACKAGE, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun download(url: String, file: File) {
        val tmp = File(file.path + ".part")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val expected = c.contentLengthLong
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (expected > 0 && tmp.length() != expected) throw java.io.IOException("got ${tmp.length()} of $expected bytes")
        } finally {
            c.disconnect()
        }
        if (!tmp.renameTo(file)) throw java.io.IOException("can't move the download")
    }
}
