package com.docunest.camper

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * As device owner (README: Self-update) the app grants itself the permissions it needs, so nobody has to tap
 * "Allow" on the wall screen: the microphone (dictaphone, bark alarm) and the camera.
 */
object OwnerGrants {
    val PERMISSIONS = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)

    fun apply(ctx: Context) = runCatching {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return@runCatching
        val admin = ComponentName(ctx, AdminReceiver::class.java)
        for (p in PERMISSIONS) {
            if (ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue
            val ok = dpm.setPermissionGrantState(admin, ctx.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            Log.i("camper", "self-grant $p: $ok")
        }
    }.onFailure { Log.e("camper", "self-grant", it) }
}
