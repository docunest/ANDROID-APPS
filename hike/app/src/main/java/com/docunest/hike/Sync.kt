package com.docunest.hike

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Sends the walk, finds and photos to the family page whenever there is internet (a parent's hotspot is enough), and
 * fetches where the others are. Everything waits in the database meanwhile; a resend is harmless (the server ignores repeats).
 */
class Sync(private val ctx: Context) {
    companion object {
        @Volatile var lastOk = 0L
        @Volatile var othersAt = ""
        @Volatile private var now: Sync? = null
        /** Now, and look for updates too. */
        fun soonAll() { Updater.next = 0; WebFiles.next = 0; soon() }
        fun soon() { now?.let { synchronized(it.lock) { it.asked = true; it.lock.notifyAll() } } }
        fun othersFile(ctx: Context) = File(ctx.filesDir, "others.json")
    }
    private val lock = Object()
    private var asked = false
    @Volatile private var on = true
    private val db = Db.get(ctx)
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val back = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
            val v = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED); if (v && !valid) { up.acquire(15_000); soonAll() }; valid = v
        }
        override fun onLost(n: Network) { valid = false }
    }
    @Volatile private var valid = false
    // during a rest the processor sleeps: stay up long enough to send (the limit frees it if the network hangs)
    private val up = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hike:sync").apply { setReferenceCounted(false) }

    fun start() {
        now = this
        lastOk = TrackService.prefs(ctx).getLong("lastSync", 0); if (othersFile(ctx).exists()) othersAt = "file"
        runCatching { cm.registerDefaultNetworkCallback(back) }
        Thread({
            while (on) {
                if (Net.online(ctx)) {
                    up.acquire(180_000)
                    runCatching { round() }.onFailure { Log.w("hike", "sync: $it") }
                    updates()   // on its own: a sync that fails must never keep the fix for it away
                    up.release()
                }
                synchronized(lock) {
                    val screen = ctx.getSystemService(PowerManager::class.java).isInteractive
                    if (!asked) lock.wait(if (screen) 20_000L else 120_000L)
                    asked = false
                }
            }
        }, "hike-sync").apply { isDaemon = true }.start()
    }
    fun stop() { on = false; if (now === this) now = null; runCatching { cm.unregisterNetworkCallback(back) }; synchronized(lock) { lock.notifyAll() } }

    private fun updates() {
        Cfg.url(ctx)?.let { url -> runCatching { WebFiles.update(ctx, url) }.onFailure { Log.w("hike", "page update: $it") } }
        runCatching { Updater.check(ctx) }.onFailure { Log.w("hike", "app update: $it"); Updater.status = "Nepavyko patikrinti" }
    }

    private fun round() {
        val url = Cfg.url(ctx) ?: return; val token = Cfg.token(ctx) ?: return
        do {
            val pts = db.unsentPoints(); val finds = db.finds(onlyUnsent = true)
            val bm = ctx.getSystemService(BatteryManager::class.java)
            val body = JSONObject().put("who", "Z1").put("points", pts).put("finds", finds)
                .put("state", JSONObject().put("battery", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("charging", bm.isCharging).put("version", BuildConfig.VERSION_NAME).put("recording", TrackService.recording(ctx))
                    .put("rest", TrackService.rest ?: "no").put("screen", ctx.getSystemService(PowerManager::class.java).isInteractive).put("page", WebFiles.version).put("remote", true))
                .put("remote", true)
            TrackService.fix?.let { body.put("at", JSONArray().put(it.t).put(it.lon).put(it.lat).put(it.alt ?: JSONObject.NULL).put(Math.round(it.acc))) }
            val o = JSONObject(String(Net.request("$url/api/hike/sync", token, body.toString().toByteArray())))
            Remote.take(ctx, o.remove("commands") as? JSONArray)
            val r = o.toString()
            db.pointsSent(pts); db.findsSent(finds)
            othersFile(ctx).writeText(r); othersAt = System.currentTimeMillis().toString()
        } while (on && pts.length() == 500)
        for (p in db.photos("sent=0")) {
            val f = Cfg.photoFile(ctx, p.id); if (!f.exists()) { if (System.currentTimeMillis() - p.t > 3_600_000) db.photoSent(p.id); continue }   // its small copy may still be on the way
            val at = if (p.lon != null) "&lon=${p.lon}&lat=${p.lat}" else ""
            try { Net.request("$url/api/hike/photo?id=${p.id}&t=${p.t}&kind=${p.kind}&who=Z1$at", token, f.readBytes(), "image/jpeg", 60_000); db.photoSent(p.id) }
            catch (e: java.io.IOException) { if (e.message?.startsWith("HTTP 4") != true) throw e; Log.w("hike", "photo ${p.id} refused: $e") }   // the next ones still go
        }
        lastOk = System.currentTimeMillis(); TrackService.prefs(ctx).edit().putLong("lastSync", lastOk).apply()
    }
}
