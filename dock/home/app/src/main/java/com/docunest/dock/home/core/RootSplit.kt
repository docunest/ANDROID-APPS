package com.docunest.dock.home.core

import android.app.ActivityManager

/**
 * Run as root (`app_process`, through [Root] — the unit's own adb) to put an
 * app's existing task into the split-screen primary half with Android 10's
 * own IActivityTaskManager.setTaskWindowingModeSplitScreenPrimary — what
 * System UI does when you split by hand. Then anything launched "adjacent"
 * lands in the other half.
 *
 *   primary <package> [left|right]   prints "ok <taskId> <result>" or the problem
 *   (left/top = SPLIT_SCREEN_CREATE_MODE_TOP_OR_LEFT 0, right/bottom = BOTTOM_OR_RIGHT 1)
 *   fullscreen <package>   the app's task fills its display (Car home's embedded display after a move)
 *   freeform <package> <l> <t> <r> <b>   Car home's primary zone: the app's existing task becomes a
 *   freeform window with these bounds (setTaskWindowingMode + resizeTask), keeping its route.
 */
object RootSplit {
    @JvmStatic
    fun main(args: Array<String>) {
        println(runCatching { run(args) }.getOrElse { "error ${it.javaClass.simpleName}: ${it.message}" })
    }

    private fun run(args: Array<String>): String {
        if (args.getOrNull(0) == "freeform") return freeform(args)
        if (args.getOrNull(0) == "fullscreen") return fullscreen(args)
        if (args.getOrNull(0) != "primary") return "error usage: primary <package>"
        val pkg = args.getOrNull(1) ?: return "error no package"
        val createMode = if (args.getOrNull(2) == "right") 1 else 0
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val getTasks = atm.javaClass.methods.first { it.name == "getTasks" && it.parameterTypes.size == 1 }
        @Suppress("UNCHECKED_CAST")
        val tasks = getTasks.invoke(atm, 50) as List<ActivityManager.RunningTaskInfo>
        val task = tasks.firstOrNull { it.baseActivity?.packageName == pkg || it.topActivity?.packageName == pkg }
            ?: return "missing no running task for $pkg"
        val id = task.taskId
        val m = atm.javaClass.methods.first { it.name == "setTaskWindowingModeSplitScreenPrimary" }
        // (taskId, createMode = TOP_OR_LEFT, toTop, animate, initialBounds, showRecents)
        val r = when (m.parameterTypes.size) {
            6 -> m.invoke(atm, id, createMode, true, false, null, false)
            5 -> m.invoke(atm, id, createMode, true, false, null)
            else -> return "error unexpected signature (${m.parameterTypes.size} params)"
        }
        return "ok $id $r"
    }

    private fun freeform(args: Array<String>): String {
        val pkg = args.getOrNull(1) ?: return "error no package"
        val n = args.drop(2).map { it.toIntOrNull() ?: return "error bad bounds" }
        if (n.size != 4) return "error usage: freeform <package> <l> <t> <r> <b>"
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val getTasks = atm.javaClass.methods.first { it.name == "getTasks" && it.parameterTypes.size == 1 }
        @Suppress("UNCHECKED_CAST")
        val tasks = getTasks.invoke(atm, 50) as List<ActivityManager.RunningTaskInfo>
        val task = tasks.firstOrNull { it.baseActivity?.packageName == pkg || it.topActivity?.packageName == pkg }
            ?: return "missing no running task for $pkg"
        val id = task.taskId
        // WINDOWING_MODE_FREEFORM = 5; toTop so the window shows over the home page's hole.
        atm.javaClass.methods.first { it.name == "setTaskWindowingMode" }.invoke(atm, id, 5, true)
        val resize = atm.javaClass.methods.first { it.name == "resizeTask" }
        resize.invoke(atm, id, android.graphics.Rect(n[0], n[1], n[2], n[3]), 0)
        return "ok $id"
    }

    private fun fullscreen(args: Array<String>): String {
        val pkg = args.getOrNull(1) ?: return "error no package"
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val getTasks = atm.javaClass.methods.first { it.name == "getTasks" && it.parameterTypes.size == 1 }
        @Suppress("UNCHECKED_CAST")
        val tasks = getTasks.invoke(atm, 50) as List<ActivityManager.RunningTaskInfo>
        val task = tasks.firstOrNull { it.baseActivity?.packageName == pkg || it.topActivity?.packageName == pkg }
            ?: return "missing no running task for $pkg"
        // WINDOWING_MODE_FULLSCREEN = 1
        atm.javaClass.methods.first { it.name == "setTaskWindowingMode" }.invoke(atm, task.taskId, 1, true)
        return "ok ${task.taskId}"
    }
}
