package com.docunest.restart

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The ways to restart the unit, one after the other, so one broken part doesn't take the button away: `su`, the unit's own
 * adb with this app's key ("Allow USB debugging?" once), Dock's HomeLink. Blocking: off the main thread.
 */
object HeadUnit {
    private const val REBOOT = "svc power reboot || reboot"
    private const val HOME = "com.docunest.dock.home"
    private const val RESTART_HOME = "am force-stop $HOME; sleep 1; am start -n $HOME/.HomeActivity"

    fun reboot(c: Context, say: (String) -> Unit) = run(c, REBOOT, "reboot", say)
    fun restartCarHome(c: Context, say: (String) -> Unit) = run(c, RESTART_HOME, "homeRestart", say)

    private fun run(c: Context, cmd: String, dock: String, say: (String) -> Unit): Boolean =
        within(10) { su(cmd) } || within(10) { adb(c, cmd, 2_000) {} } ||
            within(10) { c.contentResolver.call(Uri.parse("content://com.docunest.dock.homelink"), dock, null, null)?.getBoolean("ok", true) == true } ||
            within(95) { adb(c, cmd, 90_000) { say("Tap “Always allow” in the question on screen.") } }

    /** Before it's needed: is there a way? Asks the unit's "Allow USB debugging?" once, while everything still works. */
    fun ready(c: Context, say: (String) -> Unit): Boolean =
        within(10) { su("true") } || within(95) { adb(c, "true", 90_000) { say("Tap “Always allow” in the question on screen: then this works even when Dock doesn't.") } } ||
            within(10) { c.contentResolver.call(Uri.parse("content://com.docunest.dock.homelink"), "frozen", null, null) != null }

    private fun within(s: Long, what: () -> Boolean): Boolean {
        val x = Executors.newSingleThreadExecutor()
        return try { x.submit(Callable { runCatching(what).getOrDefault(false) }).get(s, TimeUnit.SECONDS) } catch (e: Exception) { false } finally { x.shutdownNow() }
    }

    private fun su(cmd: String): Boolean {
        val p = ProcessBuilder("su", "-c", "id -u && ($cmd)").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() == 0 && out.trim().startsWith("0")
    }

    @Synchronized private fun adb(c: Context, cmd: String, wait: Int, asks: () -> Unit): Boolean {
        val a = AdbClient(keys(c), "restart@headunit")
        try {
            a.connect(approvalTimeoutMs = wait, onNeedsApproval = asks)
            return a.shell("$cmd; echo __EXIT:\$?", 20_000).contains("__EXIT:0")
        } finally { a.close() }
    }

    private fun keys(c: Context): KeyPair {
        val priv = File(c.filesDir, "adbkey"); val pub = File(c.filesDir, "adbkey.x509"); val kf = KeyFactory.getInstance("RSA")
        if (priv.exists() && pub.exists()) runCatching { return KeyPair(kf.generatePublic(X509EncodedKeySpec(pub.readBytes())), kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes()))) }
        return KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().also { priv.writeBytes(it.private.encoded); pub.writeBytes(it.public.encoded) }
    }
}
