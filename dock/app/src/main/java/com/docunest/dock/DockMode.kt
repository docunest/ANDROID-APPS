package com.docunest.dock

import android.content.Context

/**
 * v2 by default (owner, 2026-12-20): with Car home installed, Dock runs as its backend only (root,
 * sync, debug log, remote debugging, updates, GPS/Wi-Fi doctors, trip, police alerts) and shows none
 * of v1's own screens (floating button, place cards, mini-map), so the two never fight over Waze.
 * v1 comes up only when the owner opens it: Car home's "Dock v1" button, Dock's icon, or "Show
 * button" in Dock settings. Back in Car home it goes away again. Without Car home: v1 as always.
 */
object DockMode {
    @Volatile var v1On = false

    fun carHome(c: Context): Boolean = runCatching { c.packageManager.getPackageInfo(HomeLink.HOME_PACKAGE, 0); true }.getOrDefault(false)

    /** Show v1's own screens? */
    fun ui(c: Context): Boolean = v1On || !carHome(c)
}
