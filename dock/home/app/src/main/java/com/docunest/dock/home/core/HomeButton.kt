package com.docunest.dock.home.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock

/**
 * The car's home button brings Car home to the front, whatever is there (owner, 2026-12-23: Spotify stayed in front of it).
 * Two ways in, because the unit drops the press in some cases (com.wits.pms CenterControlImpl.home: nothing while its "NaviApp"
 * is in front): the car's own MENU button from the controller's log ([McuKeys], code 08), and Android's Home key. Then it is
 * checked that Car home really is in front, and tried again another way if not. A phone call on the screen stays.
 */
object HomeButton {
    const val ACTION = "com.docunest.dock.home.HOME_BUTTON"
    private const val MENU = 0x08
    private const val HOME = CoreLink.HOME_PACKAGE
    private val WAYS = listOf("am start -a $ACTION -n $HOME/.HomeActivity", "am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $HOME/.HomeActivity")
    @Volatile private var lastAt = -10_000L
    private var on = false

    fun start(c: Context) {
        if (on) return
        on = true
        val app = c.applicationContext
        McuKeys.start(app)
        McuKeys.listeners += { ev -> if (ev.code == MENU && ev.pressed) pressed("the car's button") }
        @Suppress("DEPRECATION")
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(x: Context, i: Intent) {
                // Another launcher chosen on the Updates page: Android's Home key is that one's.
                if (i.getStringExtra("reason") == "homekey" && HomeScreen.current(app)?.startsWith("$HOME/") == true) pressed("the Home key")
            }
        }, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
    }

    private fun pressed(how: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAt < 1_200) return // both ways for one press, or a second tap meanwhile
        lastAt = now
        Thread({ runCatching { bring(how) }.onFailure { DebugLog.log("KEY", "home button: ${it.message}") } }, "home-button").start()
    }

    enum class Front { CAR_HOME, CALL, OTHER }
    /** From `dumpsys activity activities | grep mResumedActivity`: one line per display, Waze's own display included. */
    fun front(lines: String) = when {
        "$HOME/" in lines -> Front.CAR_HOME
        lines.contains("CallActivity") || lines.contains("com.android.incallui") -> Front.CALL
        else -> Front.OTHER
    }

    private fun look() = Root.output("dumpsys activity activities | grep mResumedActivity; true").orEmpty()

    private fun bring(how: String) {
        Thread.sleep(250) // the unit's own Home key press first
        val before = look()
        if (front(before) == Front.CALL) return
        val was = Regex("""u0 ([\w.]+)/""").findAll(before).map { it.groupValues[1] }.filter { it != Apps.WAZE }.firstOrNull() ?: "?"
        for ((i, way) in WAYS.withIndex()) {
            Root.run(way)
            Thread.sleep(600)
            if (front(look()) == Front.CAR_HOME) { DebugLog.log("KEY", "home button ($how): $was → Car home${if (i > 0) ", at the second try" else ""}"); return }
        }
        DebugLog.log("KEY", "home button ($how): Car home didn't come to the front, still ${look().trim().take(200)}")
    }
}
