package com.docunest.dock.home.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder

/**
 * The unit's own full-screen call page, off or on (owner, 2026-12-23: a small card of ours instead, see [Calls]).
 * Its Bluetooth app starts the page inside a try/catch ("open call view failed"), so with the page off the call goes on.
 * `pm disable` would stop that whole app, services included; only the direct call can say DONT_KILL_APP. So this class is
 * also run by itself as root: `app_process … CallScreen 2`.
 */
object CallScreen {
    private const val PKG = "com.wits.ksw.bt"
    private const val PAGE = "com.wits.ksw.bt.Bt6CallActivity"

    @JvmStatic fun main(args: Array<String>) {
        val state = args[0].toInt() // 1 = on, 2 = off (PackageManager.COMPONENT_ENABLED_STATE_…)
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "package") as IBinder
        val pm = Class.forName("android.content.pm.IPackageManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val int = Int::class.javaPrimitiveType
        Class.forName("android.content.pm.IPackageManager").getMethod("setComponentEnabledSetting", ComponentName::class.java, int, int, int)
            .invoke(pm, ComponentName(PKG, PAGE), state, PackageManager.DONT_KILL_APP, 0)
        println("done")
    }

    fun isOff(context: Context): Boolean? = runCatching {
        context.packageManager.getComponentEnabledSetting(ComponentName(PKG, PAGE)) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }.getOrNull()

    /** Worker thread, needs root. */
    fun set(context: Context, off: Boolean) {
        val now = isOff(context) ?: return // no such app: another unit
        if (now == off) return
        val out = Root.output("CLASSPATH=${context.applicationInfo.sourceDir} app_process /system/bin ${CallScreen::class.java.name} ${if (off) 2 else 1} 2>&1 | tail -3")
        DebugLog.log("BT", "the unit's own call page ${if (off) "off" else "on"}: ${if (isOff(context) == off) "done" else "FAILED ${out?.take(200)}"}")
    }
}
