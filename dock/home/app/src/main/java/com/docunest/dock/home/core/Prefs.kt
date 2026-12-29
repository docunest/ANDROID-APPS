package com.docunest.dock.home.core

import com.docunest.dock.home.BuildConfig
import android.content.Context

/** Everything the dock remembers, editable on the settings screen. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("core_dock", Context.MODE_PRIVATE)

    /** MapPal address, e.g. https://mappal.vercel.app */
    var serverUrl: String
        get() = sp.getString("serverUrl", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.SERVER_URL
        set(value) = sp.edit().putString("serverUrl", value.trim().trimEnd('/')).apply()

    /** Same value as MapPal's DOCK_INBOX_TOKEN (or its committed default). */
    var token: String
        get() = sp.getString("token", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_TOKEN
        set(value) = sp.edit().putString("token", value.trim()).apply()

    /** See-through card with the last 3 minutes when Wi-Fi drops (owner 2026-11-25). */
    var dropCard: Boolean
        // Off (owner, 2026-12-29: it covered the video). A new key, so an "on" stored before doesn't bring it back.
        get() = sp.getBoolean("dropCardAsked", false)
        set(value) = sp.edit().putBoolean("dropCardAsked", value).apply()
    /** Average speed section panel (owner 2026-11-25). */
    var avgZones: Boolean
        get() = sp.getBoolean("avgZones", true)
        set(value) = sp.edit().putBoolean("avgZones", value).apply()
    /** Police reports from Waze flash the screen edges (owner 2026-11-17). */
    var policeFlash: Boolean
        get() = sp.getBoolean("policeFlash", true)
        set(value) = sp.edit().putBoolean("policeFlash", value).apply()
    /** Waze's useful log lines into the dock's debug log while driving (WazeTap). */
    var wazeRecord: Boolean
        get() = sp.getBoolean("wazeRecord", true)
        set(value) = sp.edit().putBoolean("wazeRecord", value).apply()

    /** GPS-state dot on the floating button. */
    var gpsDot: Boolean
        get() = sp.getBoolean("gpsDot", true)
        set(value) = sp.edit().putBoolean("gpsDot", value).apply()

    /** Wi-Fi-state dot on the floating button. */
    var wifiDot: Boolean
        get() = sp.getBoolean("wifiDot", true)
        set(value) = sp.edit().putBoolean("wifiDot", value).apply()

    var startOnBoot: Boolean
        get() = sp.getBoolean("startOnBoot", true)
        set(value) = sp.edit().putBoolean("startOnBoot", value).apply()

    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(value) = sp.edit().putBoolean("autoUpdate", value).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0)
        set(value) = sp.edit().putLong("lastUpdateCheck", value).apply()

    companion object {
        // MapPal lib/dock/auth.ts DEFAULT_DOCK_TOKEN — keep in sync.
        const val DEFAULT_TOKEN = "b76a9d1d8c4afa58012625e1920abbca"
    }
}
