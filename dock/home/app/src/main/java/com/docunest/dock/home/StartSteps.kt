package com.docunest.dock.home

/**
 * What happens between "power on" and the map, in plain words with the time each step took (owner, 2026-12-23: Waze took a
 * minute longer than usual and nothing said why). Shown behind the small ⓘ while Waze starts, and in Settings afterwards.
 * Pure: tested.
 */
class StartSteps(private val clock: () -> Long) {
    class Step(val what: String, val from: Long, val to: Long?)
    private val steps = ArrayList<Step>()
    @Volatile var running = false
        private set

    /** [bootAgoMs]: just after power-on, what came before Car home could begin. */
    @Synchronized fun start(bootAgoMs: Long? = null) {
        steps.clear(); running = true
        if (bootAgoMs != null) steps += Step("Screen switched on", clock() - bootAgoMs, clock())
    }
    /** Ends the step before. The same one again goes on. */
    @Synchronized fun step(what: String) {
        if (!running || steps.lastOrNull()?.let { it.to == null && it.what == what } == true) return
        close(); steps += Step(what, clock(), null)
    }
    @Synchronized fun end() { if (running) { close(); running = false } }
    private fun close() { steps.lastOrNull()?.takeIf { it.to == null }?.let { steps[steps.size - 1] = Step(it.what, it.from, clock()) } }

    @Synchronized fun totalMs(): Long = if (steps.isEmpty()) 0 else (steps.last().to ?: clock()) - steps.first().from

    /** "✓ Opening Waze · 1.2 s", the running one with "…". */
    @Synchronized fun lines(): List<String> = steps.map { s -> (if (s.to == null) "… " else "✓ ") + s.what + " · " + secs((s.to ?: clock()) - s.from) }
    /** One line for the log and Settings. */
    @Synchronized fun summary(): String = if (steps.isEmpty()) "" else secs(totalMs()) + " = " + steps.joinToString(", ") { it.what + " " + secs((it.to ?: clock()) - it.from) }

    private fun secs(ms: Long) = if (ms < 9_950) "%.1f s".format(java.util.Locale.US, ms / 1000.0) else "${(ms + 500) / 1000} s"
}
