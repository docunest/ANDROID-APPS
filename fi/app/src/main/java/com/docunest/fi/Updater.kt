package com.docunest.fi

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.docunest.fi.data.Http
import com.docunest.fi.data.objects
import com.docunest.fi.data.str
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** New versions come from the GitHub releases "fi-v<N>" (fi.apk). Android's installer asks for one tap. */
object Updater {
    val latest = MutableStateFlow(0)
    val status = MutableStateFlow("")

    /** Blocking. */
    fun check() = runCatching {
        val (s, text) = Http.call("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/git/matching-refs/tags/fi-v")
        if (s == 200) latest.value = JSONArray(text).objects().mapNotNull { Regex("^refs/tags/fi-v(\\d+)$").find(it.str("ref"))?.groupValues?.get(1)?.toInt() }.maxOrNull() ?: 0
    }

    /** Blocking. */
    fun install(ctx: Context) {
        val n = latest.value
        try {
            if (!ctx.packageManager.canRequestPackageInstalls()) {
                status.value = "Allow FI to install updates, then press Update again."
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return
            }
            status.value = "Downloading version 1.$n…"
            val apk = File(ctx.cacheDir, "fi.apk")
            val c = URL("https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/fi-v$n/fi.apk").openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 60_000
            if (c.responseCode != 200) throw java.io.IOException("GitHub ${c.responseCode}")
            c.inputStream.use { i -> apk.outputStream().use { i.copyTo(it) } }
            val installer = ctx.packageManager.packageInstaller
            val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName); if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
            val id = installer.createSession(p)
            installer.openSession(id).use { s ->
                s.openWrite("fi.apk", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)).intentSender)
            }
            status.value = "Installing…"
        } catch (e: Exception) { status.value = "Update failed: ${e.message}" }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> { @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Updater.status.value = "Update failed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"
        }
    }
}
