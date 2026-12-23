package com.docunest.dock.home.core

/**
 * No music app opens by itself at power-on (owner, 2026-12-23: "Spotify started, I have no idea why").
 * Our radio tells the unit "source = music" so its sound reaches the car; the unit remembers that source and at the next
 * power-on opens the app set as its music app (KEY_THIRD_APP_MUSIC_PKG, com.wits.pms KswMcuListener "memory music").
 * An app that isn't installed is set there instead: the unit looks for it, finds nothing and opens nothing.
 * (Empty would open the unit's own player; Car home would make the unit switch the sound each time it comes to the front.)
 */
object UnitMusic {
    const val NOBODY = "docunest.no.music.app"
    private const val PKG = "KEY_THIRD_APP_MUSIC_PKG"

    /** Another app is set there, and would open. The unit's own player ("cls.local…", nothing set) is left alone. */
    fun opens(pkg: String) = pkg.isNotEmpty() && pkg != "null" && pkg != NOBODY && !pkg.startsWith("cls.local") && !pkg.startsWith("com.wits")

    /** Worker thread, needs root. */
    fun quiet() {
        val now = Root.output("settings get system $PKG")?.trim() ?: return
        if (!opens(now)) return
        val ok = Root.run("settings put system $PKG $NOBODY", "settings put system KEY_THIRD_APP_MUSIC_CLS $NOBODY")
        DebugLog.log("APP", "the unit's own music app was $now, opened at power-on: ${if (ok) "none now" else "couldn't change it"}")
    }
}
