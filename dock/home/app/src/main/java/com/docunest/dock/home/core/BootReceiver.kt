package com.docunest.dock.home.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.docunest.dock.home.HomeActivity

/** The car was switched on, or Car home was just updated: the background part runs again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (updated || Prefs(app).startOnBoot) CoreService.start(app)
        if (updated && OwnApps.reopen(app)) {
            runCatching { app.startActivity(Intent(app, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            Core.whenStarted { Thread { OwnApps.startHome() }.start() } // Android may refuse the first way
        }
        // The car was switched on: out of the DVR camera view, Car home in front.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON")
            Core.whenStarted { PowerOn.onIgnition(app, intent.action!!.substringAfterLast('.')) }
    }
}
