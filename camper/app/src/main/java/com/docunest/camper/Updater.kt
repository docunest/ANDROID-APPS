package com.docunest.camper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-update (same idea as the car dock): CI publishes every build as release "camper-v<build>" with
 * camper.apk. Checked 2 minutes after start, then every 6 h, and on demand from the screen, the Mac (POST /api/update)
 * or remotely (command "update"). With root (`su`) or as device owner (README) it installs silently; otherwise Android's installer asks for one
 * "Update" tap on the wall screen (Android 11 asks every time; the first time also "allow this source").
 * After the install Android restarts the app (BootReceiver: MY_PACKAGE_REPLACED).
 */
object Updater {
    private const val TAG = "camper-update"
    private const val EVERY_MS = 6 * 3600_000L
    @Volatile var status = "Not checked yet"; private set
    @Volatile var latest = 0; private set
    @Volatile private var busy = false
    private var etag = ""
    private var cached: Pair<Int, String>? = null

    fun json(): JSONObject = JSONObject().put("version", BuildConfig.VERSION_NAME).put("build", BuildConfig.VERSION_CODE)
        .put("latest", latest).put("status", status).put("busy", busy)

    @Volatile private var appCtx: Context? = null

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        Thread({
            Thread.sleep(120_000L)
            while (true) {
                runCatching { check(app) }.onFailure { Log.e(TAG, "check", it); status = "Check failed: ${it.message}" }
                Thread.sleep(EVERY_MS)
            }
        }, "camper-update").apply { isDaemon = true; start() }
    }

    fun checkSoon(ctx: Context? = appCtx) {
        val app = ctx?.applicationContext ?: return
        if (!busy) Thread({ runCatching { check(app) }.onFailure { status = "Check failed: ${it.message}"; busy = false } }, "camper-update-now").start()
    }

    @Synchronized private fun check(ctx: Context) {
        busy = true
        try {
            status = "Checking…"
            val (build, url) = newest() ?: run { status = "No releases found"; return }
            latest = build
            if (build <= BuildConfig.VERSION_CODE) { status = "Up to date"; return }
            status = "Downloading v$build…"
            val apk = File(ctx.cacheDir, "camper-$build.apk")
            download(url, apk)
            status = "Installing v$build…"
            Log.i(TAG, "v${BuildConfig.VERSION_CODE} → v$build")
            if (installWithRoot(apk)) { status = "Updated to v$build, restarting"; return }
            status = installWithoutRoot(ctx, apk)
        } finally { busy = false }
    }

    /**
     * The newest camper build. Asks for the camper-v* tags only: the repo's release list is shared by all apps, and
     * after 30 releases of the others the camper's had dropped off its first page, so updates were never found.
     */
    private fun newest(): Pair<Int, String>? {
        val c = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/git/matching-refs/tags/camper-v").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        if (etag.isNotEmpty()) c.setRequestProperty("If-None-Match", etag)
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        try {
            if (c.responseCode == 304) return cached
            if (c.responseCode != 200) throw java.io.IOException("GitHub ${c.responseCode}")
            val build = newestBuild(c.inputStream.bufferedReader().use { it.readText() })
            cached = build?.let { it to "https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/camper-v$it/camper.apk" }
            etag = c.getHeaderField("ETag").orEmpty()
            return cached
        } finally { c.disconnect() }
    }

    /** Highest N of the "refs/tags/camper-vN" entries in GitHub's matching-refs reply. */
    internal fun newestBuild(refs: String): Int? {
        val arr = JSONArray(refs)
        return (0 until arr.length()).mapNotNull {
            Regex("^refs/tags/camper-v(\\d+)$").find(arr.getJSONObject(it).optString("ref"))?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull()
    }

    private fun download(url: String, file: File) {
        var last: Exception? = null
        repeat(3) {
            val tmp = File(file.path + ".part")
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
                try {
                    if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
                    val expected = c.contentLengthLong
                    c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                    if (expected > 0 && tmp.length() != expected) throw java.io.IOException("got ${tmp.length()} of $expected bytes")
                } finally { c.disconnect() }
                if (!tmp.renameTo(file)) throw java.io.IOException("can't move the download")
                return
            } catch (e: Exception) { last = e; tmp.delete(); Thread.sleep(5_000) }
        }
        throw last ?: java.io.IOException("download failed")
    }

    private fun installWithRoot(apk: File): Boolean = runCatching {
        val staged = "/data/local/tmp/camper-update.apk"
        val p = ProcessBuilder("su", "-c", "cp '${apk.absolutePath}' $staged && chmod 644 $staged && pm install -r $staged; r=\$?; rm -f $staged; exit \$r")
            .redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText()
        p.waitFor() == 0
    }.getOrDefault(false).also { if (it) apk.delete() }

    private fun installWithoutRoot(ctx: Context, apk: File): String {
        val owner = ctx.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(ctx.packageName)
        if (!owner && !ctx.packageManager.canRequestPackageInstalls()) {
            UpdateReceiver.notify(ctx, "Allow Camper to update itself", "Tap, then switch on \"Allow from this source\" (once).",
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            return "Needs permission to install updates (see the notification)"
        }
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("camper.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val result = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(result.intentSender)
        }
        apk.delete()
        return if (owner) "Installing, restarting soon" else "Update ready: tap Update on the screen"
    }
}

/** Only so the app can be made device owner, which lets it install its own updates without a tap (README). Sets no policies. */
class AdminReceiver : DeviceAdminReceiver()

/** Result of a no-root install (see [Updater]). */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }      // the kiosk is in front, so this shows "Update?"
                notify(context, "Camper update ready", "Tap to install the new version.", confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> notify(context, "Camper update failed", intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Unknown error", null)
        }
    }

    companion object {
        fun notify(context: Context, title: String, text: String, tap: Intent?) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("updates", "App updates", NotificationManager.IMPORTANCE_HIGH))
            val n = Notification.Builder(context, "updates").setSmallIcon(R.drawable.ic_camper).setContentTitle(title).setContentText(text).setAutoCancel(true)
            if (tap != null) n.setContentIntent(PendingIntent.getActivity(context, 9, tap.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            runCatching { nm.notify(9, n.build()) }
        }
    }
}
