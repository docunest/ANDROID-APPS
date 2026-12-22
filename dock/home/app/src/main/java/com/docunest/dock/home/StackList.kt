package com.docunest.dock.home

/**
 * Reads `am stack list` (Android 10/11): which task holds which app, in which windowing mode, with
 * which bounds. Pure: tested on real output. Used to check the primary zone's app really landed in
 * a freeform window with the zone's bounds, not assumed.
 */
object StackList {
    data class Task(val id: Int, val pkg: String, val mode: String, val l: Int, val t: Int, val r: Int, val b: Int, val visible: Boolean, val stackId: Int, val displayId: Int = 0, val top: String = "")

    private val stackRe = Regex("""^\s*Stack id=(\d+)""")
    private val displayRe = Regex("""displayId=(\d+)""")
    private val modeRe = Regex("""mWindowingMode=([a-z-]+)""")
    private val taskRe = Regex("""^\s*taskId=(\d+): ([^/\s]+)/\S*\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\](.*)$""")

    fun parse(text: String): List<Task> {
        val out = ArrayList<Task>()
        var stack = -1
        var mode = "?"
        var display = 0
        for (line in text.lineSequence()) {
            stackRe.find(line)?.let { stack = it.groupValues[1].toInt(); mode = "?"; display = displayRe.find(line)?.groupValues?.get(1)?.toInt() ?: 0 }
            if (!line.trimStart().startsWith("taskId=")) modeRe.find(line)?.let { if (mode == "?") mode = it.groupValues[1] }
            taskRe.find(line)?.let { m ->
                val g = m.groupValues
                out += Task(g[1].toInt(), g[2], mode, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), !g[7].contains("visible=false"), stack, display, g[7].substringAfter("topActivity=ComponentInfo{", "").substringBefore("}"))
            }
        }
        return out
    }

    /** The newest (first listed) task of [pkg]. */
    fun find(text: String, pkg: String): Task? = parse(text).firstOrNull { it.pkg == pkg }
}
