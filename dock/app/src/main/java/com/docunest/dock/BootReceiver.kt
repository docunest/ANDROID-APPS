package com.docunest.dock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Ignition on (boot / quick-boot / power) or just self-updated: bring the dock back. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        // Quick power-on is also what Car home sends to wake Dock: then the owner's stop is respected.
        val wake = intent.action == "android.intent.action.QUICKBOOT_POWERON" || intent.action == "com.htc.intent.action.QUICKBOOT_POWERON"
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED || prefs.startOnBoot) DockService.start(context, if (wake) DockService.ACTION_KICK else null)
    }
}
