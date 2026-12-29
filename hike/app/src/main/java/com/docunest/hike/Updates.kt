package com.docunest.hike

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * The page (map, cards, nature) updates by itself from MapPal's /hike: no install, a few hundred KB at most. files.json
 * lists every file with its SHA-1; only changed ones are fetched, checked, and switched to together. Older or broken: never.
 */
object WebFiles {
    const val API = 1                       // what the page may ask of this app; a page that needs more waits for the app update
    @Volatile var version = 0L; private set
    @Volatile var downloaded = false; private set
    @Volatile var next = 0L
    private var dir: File? = null
    private var files: JSONObject? = null

    private fun root(ctx: Context) = File(ctx.filesDir, "page").apply { mkdirs() }
    private fun manifest(s: InputStream) = JSONObject(s.bufferedReader().use { it.readText() })
    private fun builtIn(ctx: Context) = manifest(ctx.assets.open("hike/files.json"))
    private fun latest(ctx: Context): File? = root(ctx).listFiles()?.filter { File(it, "files.json").exists() }?.maxByOrNull { it.name.toLongOrNull() ?: 0 }

    /** Chooses the newest complete page, once per page load, so files of two versions never mix. */
    @Synchronized fun pick(ctx: Context) {
        val own = builtIn(ctx); val d = latest(ctx)
        val m = d?.let { runCatching { manifest(File(it, "files.json").inputStream()).getJSONObject("files") }.getOrNull() }
        if (d != null && m == null) { d.deleteRecursively(); return pick(ctx) }   // cut off by a dead battery
        if (d != null && d.name.toLong() > own.getLong("v")) { dir = d; files = m; version = d.name.toLong(); downloaded = true }
        else { dir = null; files = null; version = own.getLong("v"); downloaded = false }
        root(ctx).listFiles()?.filter { it != dir && it.name != "tmp" && (it.name.toLongOrNull() ?: 0) <= version }?.forEach { it.deleteRecursively() }
    }
    fun open(ctx: Context, path: String): InputStream {
        val f = dir?.let { File(it, path.removePrefix("hike/")) }
        return if (f != null && f.canonicalPath.startsWith(dir!!.canonicalPath) && f.exists()) f.inputStream() else ctx.assets.open(path)
    }
    fun waiting(ctx: Context): Boolean = (latest(ctx)?.name?.toLongOrNull() ?: 0) > version
    fun reject(ctx: Context, v: Long) { TrackService.prefs(ctx).edit().putLong("badPage", v).apply(); File(root(ctx), "$v").deleteRecursively() }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    fun update(ctx: Context, url: String) {
        if (System.currentTimeMillis() < next) return
        next = System.currentTimeMillis() + 5 * 60_000
        val m = JSONObject(String(Net.request("$url/hike/files.json?t=${System.currentTimeMillis()}"))); val v = m.getLong("v")
        if (v <= maxOf(version, latest(ctx)?.name?.toLongOrNull() ?: 0) || v == TrackService.prefs(ctx).getLong("badPage", 0) || m.optInt("api", 1) > API) return
        val tmp = File(root(ctx), "tmp").apply { deleteRecursively(); mkdirs() }
        val want = m.getJSONObject("files"); val own = builtIn(ctx).getJSONObject("files"); var n = 0
        for (p in want.keys()) {
            require(!p.contains("..")) { "bad path" }
            val h = want.getString(p); if (own.optString(p) == h) continue          // the app already has it
            val old = dir?.let { File(it, p) }?.takeIf { files?.optString(p) == h && it.exists() }
            val b = old?.readBytes() ?: Net.request("$url/hike/" + p.split("/").joinToString("/") { Uri.encode(it) } + "?v=$v").also { n++ }
            check(sha(b) == h) { "$p arrived damaged" }
            File(tmp, p).apply { parentFile!!.mkdirs() }.writeBytes(b)
        }
        File(tmp, "files.json").writeText(m.toString())
        File(root(ctx), "$v").let { it.deleteRecursively(); check(tmp.renameTo(it)) }
        Log.i("hike", "page $v ready, $n files downloaded")
    }
}

/** New app versions from GitHub (release hike-vN, built by CI). Only native changes need this; the page updates itself. */
object Updater {
    @Volatile var status = ""
    @Volatile var next = 0L
    fun file(ctx: Context) = File(ctx.cacheDir, "hike-update.apk")

    fun newest(refs: String): Int? = JSONArray(refs).let { a -> (0 until a.length()).mapNotNull { Regex("^refs/tags/hike-v(\\d+)$").find(a.getJSONObject(it).optString("ref"))?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() }

    fun check(ctx: Context) {
        if (System.currentTimeMillis() < next || CameraActivity.open) return   // never in the middle of a video
        next = System.currentTimeMillis() + 15 * 60_000
        val n = newest(String(Net.request("https://api.github.com/repos/docunest/ANDROID-APPS/git/matching-refs/tags/hike-v"))) ?: return
        if (n <= BuildConfig.VERSION_CODE) { status = "Naujausia versija"; return }
        status = "Siunčiu versiją 1.$n…"
        val apk = file(ctx); apk.writeBytes(Net.request("https://github.com/docunest/ANDROID-APPS/releases/download/hike-v$n/hike.apk", timeout = 60_000))
        check(ctx.packageManager.getPackageArchiveInfo(apk.path, 0)?.let { it.packageName == ctx.packageName && it.versionCode > BuildConfig.VERSION_CODE } == true) { "not our update" }
        if (CameraActivity.open) { next = 0; return }
        status = "Diegiu 1.$n…"; Log.i("hike", "installing 1.$n")
        val uri = Uri.parse("content://com.docunest.hike.update/hike.apk")
        ctx.grantUriPermission("com.docunest.camper", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.sendOrderedBroadcast(Intent("com.docunest.camper.INSTALL_HIKE", uri).setComponent(ComponentName("com.docunest.camper", "com.docunest.camper.PauseReceiver")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_RECEIVER_FOREGROUND),
            null, object : BroadcastReceiver() {
                // no camper app to do it silently: Android's own installer asks for one tap
                override fun onReceive(c: Context, i: Intent) { if (resultCode != 1) { status = "Reikia patvirtinti diegimą"; ask(c, uri) } }
            }, null, 0, null, null)
    }
    private fun ask(ctx: Context, uri: Uri) = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Log.e("hike", "install", it) }
}

class UpdateProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(Updater.file(context!!), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(uri: Uri) = "application/vnd.android.package-archive"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
