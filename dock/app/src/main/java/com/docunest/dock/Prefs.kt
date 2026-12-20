package com.docunest.dock

import android.content.Context

/** Everything the dock remembers, editable on the settings screen. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("dock", Context.MODE_PRIVATE)

    /** MapPal address, e.g. https://mappal.vercel.app */
    var serverUrl: String
        get() = sp.getString("serverUrl", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.SERVER_URL
        set(value) = sp.edit().putString("serverUrl", value.trim().trimEnd('/')).apply()

    /** Same value as MapPal's DOCK_INBOX_TOKEN (or its committed default). */
    var token: String
        get() = sp.getString("token", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_TOKEN
        set(value) = sp.edit().putString("token", value.trim()).apply()

    /** "waze" (95% of drives) or "gmaps". Never asked per drive. */
    var defaultNav: String
        get() = sp.getString("defaultNav", NAV_WAZE) ?: NAV_WAZE
        set(value) = sp.edit().putString("defaultNav", value).apply()

    /** Apps on the dock screen grid, in order. */
    var gridApps: List<String>
        get() = list("gridApps", listOf(Apps.WAZE, Apps.GMAPS, Apps.YOUTUBE, Apps.SPOTIFY))
        set(value) = putList("gridApps", value)

    /** Apps in the press-and-slide menu, in order. */
    var fanApps: List<String>
        get() = list("fanApps", listOf(Apps.YOUTUBE, Apps.GMAPS))
        set(value) = putList("fanApps", value)

    /** Dashcam app — set later in settings; shown on grid and fan once set. */
    var dvrPackage: String
        get() = sp.getString("dvrPackage", "") ?: ""
        set(value) = sp.edit().putString("dvrPackage", value).apply()

    /** How many recent places appear in the press-and-slide menu. */
    var fanLinks: Int
        get() = sp.getInt("fanLinks", 6)
        set(value) = sp.edit().putInt("fanLinks", value).apply()

    var fanBookmarkHere: Boolean
        get() = sp.getBoolean("fanBookmarkHere", true)
        set(value) = sp.edit().putBoolean("fanBookmarkHere", value).apply()

    /** How Google Maps is put next to Waze — see [Split]. */
    var splitMethod: String
        get() = sp.getString("splitMethod", Split.AUTO) ?: Split.AUTO
        set(value) = sp.edit().putString("splitMethod", value).apply()

    /** Kind last picked in the 🎯 Nearest list (Nearest.KINDS id). */
    var nearKind: String
        get() = sp.getString("nearKind", "fuel") ?: "fuel"
        set(value) = sp.edit().putString("nearKind", value).apply()

    var fanNearby: Boolean
        get() = sp.getBoolean("fanNearby", true)
        set(value) = sp.edit().putBoolean("fanNearby", value).apply()

    var bubbleSizeDp: Int
        get() = sp.getInt("bubbleSizeDp", 50)
        set(value) = sp.edit().putInt("bubbleSizeDp", value).apply()

    /** Idle opacity, percent. Fully opaque while touched. */
    var bubbleAlpha: Int
        get() = sp.getInt("bubbleAlpha", 45)
        set(value) = sp.edit().putInt("bubbleAlpha", value).apply()

    var bubbleX: Int
        get() = sp.getInt("bubbleX", 0)
        set(value) = sp.edit().putInt("bubbleX", value).apply()

    var bubbleY: Int
        get() = sp.getInt("bubbleY", 300)
        set(value) = sp.edit().putInt("bubbleY", value).apply()

    /** Split screen: Waze on the right, Google Maps on the left (owner's choice 2026-11-13). */
    var wazeOnRight: Boolean
        get() = sp.getBoolean("wazeOnRight", true)
        set(value) = sp.edit().putBoolean("wazeOnRight", value).apply()

    /** The keyboard in use before switching to the Dock keyboard (to switch back). */
    var previousKeyboard: String
        get() = sp.getString("previousKeyboard", "") ?: ""
        set(value) = sp.edit().putString("previousKeyboard", value).apply()

    /** Satellites drawn around the van on the dock map (🛰 chip). */
    /** Round GTA-style mini-map over Waze (owner 2026-11-16: "I want this to be visible" — on by default). */
    var miniMap: Boolean
        get() = sp.getBoolean("miniMap", true)
        set(value) = sp.edit().putBoolean("miniMap", value).apply()
    /** Owner 2026-11-17: "shrink the bubble by 30 %" (was 240; new key so it applies once). */
    var miniSizeDp: Int
        get() = sp.getInt("miniSizeDp2", 168)
        set(value) = sp.edit().putInt("miniSizeDp2", value).apply()
    /** Mini-map mode: "auto" or a MiniModes.Mode name. */
    var miniMode: String
        get() = sp.getString("miniMode", MiniModes.AUTO) ?: MiniModes.AUTO
        set(value) = sp.edit().putString("miniMode", value).apply()
    var miniX: Int
        get() = sp.getInt("miniX", -1)
        set(value) = sp.edit().putInt("miniX", value).apply()
    var miniY: Int
        get() = sp.getInt("miniY", -1)
        set(value) = sp.edit().putInt("miniY", value).apply()
    /** See-through card with the last 3 minutes when Wi-Fi drops (owner 2026-11-25). */
    var dropCard: Boolean
        get() = sp.getBoolean("dropCard", true)
        set(value) = sp.edit().putBoolean("dropCard", value).apply()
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
    /** Mini-map zoom set with the ring: metres across, 0 = Auto. */
    var miniSpanM: Int
        get() = sp.getInt("miniSpanM", 0)
        set(value) = sp.edit().putInt("miniSpanM", value).apply()
    /** Dock map full width (list hidden, ⤢ button). */
    var mapWideReset100: Boolean
        get() = sp.getBoolean("mapWideReset100", false)
        set(value) = sp.edit().putBoolean("mapWideReset100", value).apply()

    var mapWide: Boolean
        get() = sp.getBoolean("mapWide", false)
        set(value) = sp.edit().putBoolean("mapWide", value).apply()
    /** Dock map view: auto / route / a span in km (1, 3, 8, 25, 80, 250). */
    var mapView: String
        get() = sp.getString("mapView", MapViews.AUTO) ?: MapViews.AUTO
        set(value) = sp.edit().putString("mapView", value).apply()

    var skyOnMap: Boolean
        get() = sp.getBoolean("skyOnMap", true)
        set(value) = sp.edit().putBoolean("skyOnMap", value).apply()

    /** GPS-state dot on the floating button. */
    var gpsDot: Boolean
        get() = sp.getBoolean("gpsDot", true)
        set(value) = sp.edit().putBoolean("gpsDot", value).apply()

    /** Wi-Fi-state dot on the floating button. */
    var wifiDot: Boolean
        get() = sp.getBoolean("wifiDot", true)
        set(value) = sp.edit().putBoolean("wifiDot", value).apply()

    /** When the owner stopped Dock ("Hide button" / stop): wake-ups from Car home leave it off for 2 h or until it's opened. */
    var userStoppedAt: Long
        get() = sp.getLong("userStoppedAt", 0L)
        set(value) = sp.edit().putLong("userStoppedAt", value).apply()

    val userStopped: Boolean get() = userStoppedAt > 0 && System.currentTimeMillis() - userStoppedAt < 2 * 3_600_000L

    var startOnBoot: Boolean
        get() = sp.getBoolean("startOnBoot", true)
        set(value) = sp.edit().putBoolean("startOnBoot", value).apply()

    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(value) = sp.edit().putBoolean("autoUpdate", value).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0)
        set(value) = sp.edit().putLong("lastUpdateCheck", value).apply()

    var updateEtag: String
        get() = sp.getString("updateEtag", "") ?: ""
        set(value) = sp.edit().putString("updateEtag", value).apply()

    var failedBuild: Int
        get() = sp.getInt("failedBuild", 0)
        set(value) = sp.edit().putInt("failedBuild", value).apply()

    var failedAt: Long
        get() = sp.getLong("failedAt", 0)
        set(value) = sp.edit().putLong("failedAt", value).apply()

    /** Last answer from GitHub, reused when it says "not modified" (304). */
    fun cachedRelease(): Updater.Release? {
        val build = sp.getInt("relBuild", 0)
        val url = sp.getString("relUrl", null)
        return if (build > 0 && url != null) Updater.Release(build, url) else null
    }

    fun cacheRelease(rel: Updater.Release?, etag: String) = sp.edit()
        .putInt("relBuild", rel?.build ?: 0)
        .putString("relUrl", rel?.apkUrl)
        .putString("updateEtag", etag)
        .apply()

    var rootGranted: Boolean
        get() = sp.getBoolean("rootGranted", false)
        set(value) = sp.edit().putBoolean("rootGranted", value).apply()

    private fun list(key: String, default: List<String>): List<String> =
        sp.getString(key, null)?.split(',')?.filter { it.isNotBlank() } ?: default

    private fun putList(key: String, value: List<String>) = sp.edit().putString(key, value.joinToString(",")).apply()

    companion object {
        const val NAV_WAZE = "waze"
        const val NAV_GMAPS = "gmaps"
        // MapPal lib/dock/auth.ts DEFAULT_DOCK_TOKEN — keep in sync.
        const val DEFAULT_TOKEN = "b76a9d1d8c4afa58012625e1920abbca"
    }
}
