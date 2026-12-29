package com.docunest.hike

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast

/** The screen goes dark after a minute without a touch, on the whole phone; only the lock button lights it. Back in the camper the old time returns. */
object Screen {
    private const val WALK = 60_000
    private const val KEY = Settings.System.SCREEN_OFF_TIMEOUT
    fun now(ctx: Context) = Settings.System.getInt(ctx.contentResolver, KEY, 0)

    /** Android wants one yes for this ("change system settings"): asked once, when the time is too long. */
    fun apply(ctx: Context) {
        val p = TrackService.prefs(ctx); val old = now(ctx)
        if (old in 1..WALK) return
        if (Settings.System.canWrite(ctx)) {
            runCatching { Settings.System.putInt(ctx.contentResolver, KEY, WALK); p.edit().putInt("screenBefore", old).apply(); Log.i("hike", "screen off after 60 s, was $old") }.onFailure { Log.e("hike", "screen time", it) }
        } else if (!p.getBoolean("askedScreen", false)) {
            p.edit().putBoolean("askedScreen", true).apply()
            runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }.onFailure { Log.e("hike", "ask", it); return }
            Toast.makeText(ctx, "Įjunk jungiklį ir grįžk atgal: ekranas užges po minutės", Toast.LENGTH_LONG).show()
        }
    }
    /** Only if nobody (the camper app) has changed it since. */
    fun back(ctx: Context) {
        val old = TrackService.prefs(ctx).getInt("screenBefore", 0)
        if (old != 0 && now(ctx) == WALK) runCatching { Settings.System.putInt(ctx.contentResolver, KEY, old) }.onFailure { Log.e("hike", "screen time", it) }
    }
}
