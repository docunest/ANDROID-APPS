package com.docunest.camper

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * The Z1 leaves the camper for a walk: everything here stops (control, microphone, camera, Bluetooth) and the hike app
 * becomes the home screen, also after a restart. Android won't let a device owner be disabled from outside, so the
 * camper app steps aside itself. The hike app's "back to camper" button ends it, and so does removing the hike app.
 */
object Pause {
    private const val TAG = "camper"
    const val HIKE = "com.docunest.hike"
    private val hikeHome = ComponentName(HIKE, "$HIKE.MainActivity")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pause", Context.MODE_PRIVATE)
    private fun hikeInstalled(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(HIKE, 0) }.isSuccess

    fun on(ctx: Context): Boolean {
        if (!prefs(ctx).getBoolean("on", false)) return false
        if (hikeInstalled(ctx)) return true
        Log.w(TAG, "paused but the hike app is gone: camper is back")
        set(ctx, false)
        return false
    }

    /** null = paused; otherwise why not. */
    fun start(ctx: Context, heaterRunning: Boolean): String? {
        if (heaterRunning) return "The diesel heater is running: switch it off first."
        if (!hikeInstalled(ctx)) return "The hike app is not installed."
        set(ctx, true)
        Log.i(TAG, "paused for a hike")
        Handler(Looper.getMainLooper()).postDelayed({
            openHike(ctx)
            ctx.stopService(Intent(ctx, CamperService::class.java))
            // the service lets go of Bluetooth, microphone and camera in onDestroy; then give the memory back too
            Handler(Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 4000)
        }, 500)
        return null
    }

    fun end(ctx: Context) {
        set(ctx, false)
        Log.i(TAG, "back from the hike")
        CamperService.start(ctx)
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    fun openHike(ctx: Context) = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_MAIN).setComponent(hikeHome).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Log.e(TAG, "open hike", it) }

    @Synchronized private fun set(ctx: Context, on: Boolean) {
        val was = prefs(ctx).getBoolean("on", false)
        prefs(ctx).edit().putBoolean("on", on).commit()
        if (on != was) saveBattery(ctx, on)
        runCatching {
            val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
            if (!dpm.isDeviceOwnerApp(ctx.packageName)) return
            val admin = ComponentName(ctx, AdminReceiver::class.java)
            dpm.clearPackagePersistentPreferredActivities(admin, HIKE)
            dpm.clearPackagePersistentPreferredActivities(admin, ctx.packageName)
            // both apps offer a home screen: name the right one each way, so a restart never asks or picks the other
            dpm.addPersistentPreferredActivity(admin, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) },
                if (on) hikeHome else ComponentName(ctx, MainActivity::class.java))
        }.onFailure { Log.e(TAG, "home screen", it) }
    }

    /** On the walk nothing uses Bluetooth and the screen is the biggest drain; both are put back for the camper. */
    @Suppress("DEPRECATION", "MissingPermission") private fun saveBattery(ctx: Context, on: Boolean) {
        val p = prefs(ctx)
        runCatching {
            val bt = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
            if (on) Handler(Looper.getMainLooper()).postDelayed({ bt.disable() }, 2500)   // after the service let go of the heater
            else bt.enable()
        }.onFailure { Log.e(TAG, "bluetooth", it) }
        runCatching {
            val dpm = ctx.getSystemService(DevicePolicyManager::class.java); val admin = ComponentName(ctx, AdminReceiver::class.java)
            val key = android.provider.Settings.System.SCREEN_OFF_TIMEOUT
            if (on) p.edit().putString("screen", android.provider.Settings.System.getString(ctx.contentResolver, key)).commit()
            // a pocket needs a lock screen; the wall screen must come up without one after a restart
            dpm.setKeyguardDisabled(admin, !on)
            dpm.setSystemSetting(admin, key, if (on) "30000" else p.getString("screen", null) ?: "60000")
        }.onFailure { Log.e(TAG, "screen time", it) }
    }

    /** Device owner installs without a tap; the session accepts nothing but the hike package, and Android checks its signature. */
    fun installHike(ctx: Context, apk: Uri) {
        val installer = ctx.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(HIKE) })
        installer.openSession(id).use { s ->
            ctx.contentResolver.openInputStream(apk)!!.use { i -> s.openWrite("hike.apk", 0, -1).use { o -> i.copyTo(o); s.fsync(o) } }
            s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, HikeInstalled::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
    }
}

/** From the hike app only (signature permission in the manifest). Result 1 = done. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.docunest.camper.RESUME" -> { Pause.end(context); resultCode = 1 }
            "com.docunest.camper.INSTALL_HIKE" -> {
                val uri = intent.data ?: return
                val pending = goAsync()
                Thread({
                    runCatching { Pause.installHike(context.applicationContext, uri) }
                        .onSuccess { pending.resultCode = 1 }.onFailure { Log.e("camper", "hike install", it) }
                    pending.finish()
                }, "hike-install").start()
            }
        }
    }
}

class HikeInstalled : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("camper", "hike install: $st ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        if (st == PackageInstaller.STATUS_SUCCESS && Pause.on(context)) Pause.openHike(context)
    }
}
