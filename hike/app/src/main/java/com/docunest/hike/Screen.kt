package com.docunest.hike

import android.app.Activity
import android.app.KeyguardManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

/**
 * The screen goes dark after a minute without a touch, and only the lock button lights it. The app does it itself: on this Z1
 * Android's own timer (also 60 s) was seen not to work, something kept the screen on. Android wants one yes for it ("activate
 * device admin": only to lock the screen). Without that yes the backlight goes down to almost nothing until a touch.
 */
object Screen {
    const val IDLE_MS = 60_000L
    private val ui = Handler(Looper.getMainLooper())
    private var top: Activity? = null
    private val idle = Runnable { sleep() }

    private fun admin(ctx: Context) = ComponentName(ctx, LockAdmin::class.java)
    private fun dpm(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)
    fun mayLock(ctx: Context) = dpm(ctx).isAdminActive(admin(ctx))
    fun timeout(ctx: Context) = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0)

    /** A touch, or the screen came up. */
    fun touched(a: Activity) { top = a; light(a, -1f); ui.removeCallbacks(idle); ui.postDelayed(idle, IDLE_MS) }
    fun left(a: Activity) { if (top === a) { top = null; ui.removeCallbacks(idle) } }

    private fun sleep() {
        val a = top ?: return
        if (CameraActivity.filming) { ui.postDelayed(idle, IDLE_MS); return }
        if (mayLock(a)) runCatching { Log.i("hike", "a minute without a touch: screen off"); dpm(a).lockNow() }.onFailure { Log.e("hike", "lock", it); light(a, 0.01f) }
        else light(a, 0.01f)
    }
    private fun light(a: Activity, v: Float) { val p = a.window.attributes; if (p.screenBrightness != v) { p.screenBrightness = v; a.window.attributes = p } }

    /** The lock button opens the map at once: Android's own lock screen (no code on it) goes away without a swipe. Lights nothing. */
    fun open(a: Activity) {
        val k = a.getSystemService(KeyguardManager::class.java)
        if (k.isKeyguardLocked && !k.isKeyguardSecure) runCatching { k.requestDismissKeyguard(a, null) }.onFailure { Log.e("hike", "lock screen", it) }
    }

    /** Asks for that yes, at most three times. */
    fun ask(a: Activity) {
        val p = TrackService.prefs(a); val n = p.getInt("askedLock", 0)
        if (mayLock(a) || n >= 3) return
        p.edit().putInt("askedLock", n + 1).apply()
        runCatching {
            a.startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(a))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Kad ekranas užgestų po minutės ir taupytų bateriją. Daugiau nieko."))
        }.onFailure { Log.e("hike", "ask", it) }
    }
}

/** May lock the screen, nothing else (res/xml/lock_admin.xml). */
class LockAdmin : DeviceAdminReceiver()
