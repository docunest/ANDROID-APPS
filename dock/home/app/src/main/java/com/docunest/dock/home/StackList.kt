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

    /** The screen host's lines ("taskId|pkg|mode|l,t,r,b|visible|stackId|displayId|top"). Pure: tested. */
    fun parseHost(text: String): List<Task> = text.lineSequence().mapNotNull { l ->
        val p = l.split('|'); if (p.size < 8) return@mapNotNull null
        val b = p[3].split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 } ?: listOf(0, 0, 0, 0)
        Task(p[0].toIntOrNull() ?: return@mapNotNull null, p[1], p[2], b[0], b[1], b[2], b[3], p[4] == "true", p[5].toIntOrNull() ?: -1, p[6].toIntOrNull() ?: 0, p[7])
    }.toList()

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
