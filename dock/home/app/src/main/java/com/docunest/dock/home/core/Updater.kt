package com.docunest.dock.home.core

import android.content.Context
import android.os.Handler
import android.os.HandlerThread

/** When to look for new builds of our apps ([OwnApps]), and the one thread installs run on, so two never overlap. */
object Updater {
    const val EVERY_MS = 3 * 60_000L
    private val worker = Handler(HandlerThread("core-update").apply { start() }.looper)

    fun post(what: () -> Unit) { worker.post(what) }

    fun checkSoon(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        worker.post {
            val prefs = Prefs(app)
            if (!force && (!prefs.autoUpdate || System.currentTimeMillis() - prefs.lastUpdateCheck in 0 until EVERY_MS - 5_000)) return@post
            // Just after a start root isn't there yet: too early, not a failed install.
            if (Root.via().startsWith("none")) return@post
            prefs.lastUpdateCheck = System.currentTimeMillis()
            runCatching { OwnApps.check(app) }.onFailure { DebugLog.log("UPD", "check failed: ${it.message}") }
        }
    }
}
