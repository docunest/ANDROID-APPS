package com.docunest.camper

/** One kept log line. [at] = epoch ms. */
data class LogLine(val at: Long, val level: String, val tag: String, val msg: String)

/**
 * Decides which lines of the app's own logcat are kept for upload (pure, unit-tested; reading and sending: [LogShip]).
 * - everything the app logs itself; from Android's libraries only warnings and errors, plus the web UI's console;
 * - the same message again within [REPEAT_MS] is counted, not stored: a device that is off would otherwise
 *   write a stack trace every 30 s. A stack trace follows the fate of its first line and is cut after [STACK] lines;
 * - keys from camper.env are blanked, and other people's Bluetooth devices seen in a scan are left out.
 */
class LogFilter(secrets: Collection<String>) {
    companion object {
        const val REPEAT_MS = 10 * 60_000L
        private const val STACK = 12
        private const val CRASH_STACK = 60
        private const val FOREIGN_PER_MIN = 60
        private val OWN = setOf("Camper", "camper-update", "camper-log", "dictaphone", "AndroidRuntime")
        private val LINE = Regex("""^\s*(\d+)\.(\d{3})\d*\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.*?)\s*: (.*)$""")
        private val STACK_LINE = Regex("""^\s+at |^\s*\.\.\. \d+ more|^\s*Caused by: |^\s*Suppressed: """)
        private val SCAN = Regex("""(heater scan: no name match; saw \d+ devices).*""")
    }

    private val secrets = secrets.filter { it.length >= 8 }.sortedByDescending { it.length }
    private class Seen(var since: Long, var dropped: Int)
    private val seen = LinkedHashMap<String, Seen>()
    private class Trace(val tag: String, val kept: Boolean, var left: Int)
    private val traces = HashMap<String, Trace>()   // by thread: the message whose stack trace may follow
    private var minute = 0L
    private var foreign = 0

    /** A line of `logcat -v threadtime -v epoch` → its time and what to keep (nothing, the line, or a repeat count + the line). */
    fun accept(raw: String): Pair<Long, List<LogLine>>? {
        val m = LINE.find(raw) ?: return null
        val (sec, ms, pid, tid, level, tag, text) = m.destructured
        val at = sec.toLong() * 1000 + ms.toLong()
        return at to keep(at, "$pid/$tid", level, tag, text)
    }

    private fun keep(at: Long, thread: String, level: String, tag: String, text: String): List<LogLine> {
        val own = tag in OWN
        if (!own && level !in setOf("W", "E", "F", "A") && !(tag == "chromium" && "CONSOLE" in text)) return emptyList()
        if (STACK_LINE.containsMatchIn(text)) {
            val t = traces[thread]
            if (t != null && t.tag == tag) {
                if (!t.kept || t.left <= 0) return emptyList()
                t.left--
                return listOf(LogLine(at, level, tag, clean(text)))
            }
        }
        val msg = clean(text)
        val key = "$level$tag$msg"
        val s = seen[key]
        // AndroidRuntime = a crash: every line counts, never treated as a repeat
        if (tag != "AndroidRuntime" && s != null && at - s.since in 0 until REPEAT_MS) {
            s.dropped++
            traces[thread] = Trace(tag, false, 0)
            return emptyList()
        }
        if (!own) {
            if (at / 60_000 != minute) { minute = at / 60_000; foreign = 0 }
            if (++foreign > FOREIGN_PER_MIN) { traces[thread] = Trace(tag, false, 0); return emptyList() }
        }
        seen.remove(key)
        seen[key] = Seen(at, 0)
        if (seen.size > 500) seen.remove(seen.keys.first())
        if (traces.size > 200) traces.clear()
        traces[thread] = Trace(tag, true, if (tag == "AndroidRuntime") CRASH_STACK else STACK)
        val out = LogLine(at, level, tag, msg)
        return if (s != null && s.dropped > 0) listOf(LogLine(at, level, tag, "(${s.dropped} more times since the last one) $msg")) else listOf(out)
    }

    fun clean(text: String): String {
        var t = SCAN.replace(text, "$1")
        for (s in secrets) t = t.replace(s, "***")
        return t.take(2000)
    }
}
