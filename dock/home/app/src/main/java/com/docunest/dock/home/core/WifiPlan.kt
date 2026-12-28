package com.docunest.dock.home.core

/**
 * What the Wi-Fi doctor does next while Wi-Fi is down — pure Kotlin, fed
 * every ~2 s, unit-tested. Aggressive on purpose (owner: battery doesn't
 * matter in the van; only the iPhone hotspots + Starlink are ever used).
 *
 *  - One of *our* networks (any saved one: the iPhone hotspots, Starlink)
 *    is visible → join at once (owner, 2026-12-22: "the moment it appears"),
 *    unless Android is already mid-handshake: then it gets [JOINING_GRACE_MS].
 *    Again every [JOIN_TRY_MS], the time one try needs. No give-up, no Wi-Fi restarts.
 *  - None visible but an iPhone is connected over Bluetooth → **Bluetooth
 *    kick**: switch Bluetooth off and on. The iPhone's automation turns its
 *    hotspot on whenever the car's Bluetooth connects *or* disconnects, so
 *    this switches the hotspot back on. Not during a call; not in the first
 *    [BT_SETTLE_MS] after Bluetooth connected by itself (that already fired
 *    the automation); then spaced 45 s, 60 s, 2 min, 5 min.
 */
class WifiPlan {
    enum class Action { NONE, JOIN, RESTART_AND_JOIN, BT_KICK }

    /** [next] in [waitMs]: what the plan is waiting to do (shown on Car home's Wi-Fi page, where a tap skips the wait). */
    data class Step(val action: Action, val why: String, val next: Action? = null, val waitMs: Long = 0L)

    data class Input(
        /** ms, monotonic. */
        val t: Long,
        val connected: Boolean,
        /** wpa_supplicant is mid-join (associating / handshake / getting an address). */
        val joining: Boolean,
        /** One of our networks was in the last scan (seen in the last ~6 s). */
        val oursVisible: Boolean,
        /** An iPhone is connected to the car's Bluetooth; null = can't tell. */
        val btPhone: Boolean?,
        /** When that Bluetooth connection came up (ms), or -1. */
        val btSince: Long,
        val inCall: Boolean,
        val wifiOn: Boolean,
        /** The unit's own 4G hears a mobile network ([Cellular]); null = can't tell. Only used to wait, never to act more. */
        val coverage: Boolean? = null,
    )

    private var downSince = -1L
    private var visibleSince = -1L
    private var lastJoinAt = -1L
    private var lastVisibleAt = -1L
    var joinTries = 0
        private set
    private var lastKickAt = -1L
    var kicks = 0
        private set

    fun next(i: Input): Step {
        if (i.connected) {
            downSince = -1; visibleSince = -1; joinTries = 0; kicks = 0; lastJoinAt = -1; lastVisibleAt = -1
            return Step(Action.NONE, "connected")
        }
        if (downSince < 0) downSince = i.t
        if (!i.wifiOn) return Step(Action.NONE, "Wi-Fi is off")

        if (i.oursVisible) {
            // First sighting in this drop. A flicker in the scan results (seen 2026-11-20: visible / not visible
            // every few seconds) must not restart the wait — that delayed the first join to 43 s.
            if (visibleSince < 0) visibleSince = i.t
            lastVisibleAt = i.t
            // Our own join is mid-handshake: give it a moment.
            if (i.joining && lastJoinAt >= 0 && i.t - lastJoinAt < JOINING_GRACE_MS) return Step(Action.NONE, "joining…")
            // Android is joining by itself: a second join on top would cut it (2026-11-27).
            if (i.joining && lastJoinAt < 0 && i.t - visibleSince < JOINING_GRACE_MS) return Step(Action.NONE, "Android is joining…")
            val wait = if (joinTries == 0) 0L else JOIN_TRY_MS
            val since = if (lastJoinAt < 0) i.t - visibleSince else i.t - lastJoinAt
            if (since < wait) return Step(Action.NONE, "visible — joining in ${(wait - since + 999) / 1000} s", Action.JOIN, wait - since)
            joinTries++
            lastJoinAt = i.t
            // No automatic Wi-Fi off/on any more (2026-11-20): something on the unit already restarts Wi-Fi
            // ~65 s into a drop, and every restart wipes the scan list and any join in progress.
            return Step(Action.JOIN, "try $joinTries: join")
        }
        if (visibleSince >= 0 && i.t - lastVisibleAt > VISIBLE_FORGET_MS) visibleSince = -1

        if (i.btPhone != true) return Step(Action.NONE, if (i.btPhone == null) "no hotspot visible" else "no hotspot visible, no iPhone on Bluetooth")
        if (i.inCall) return Step(Action.NONE, "no hotspot visible — in a call, not touching Bluetooth")
        if (i.coverage == false) return Step(Action.NONE, "no hotspot visible — dead spot (the unit's 4G hears no network either), waiting")
        if (i.btSince >= 0 && i.t - i.btSince < BT_SETTLE_MS) return Step(
            Action.NONE, "Bluetooth just connected — giving the iPhone time to switch its hotspot on", Action.BT_KICK, BT_SETTLE_MS - (i.t - i.btSince),
        )
        if (i.t - downSince < KICK_AFTER_MS) return Step(Action.NONE, "no hotspot visible", Action.BT_KICK, KICK_AFTER_MS - (i.t - downSince))
        val gap = KICK_GAPS_MS[minOf(maxOf(kicks - 1, 0), KICK_GAPS_MS.size - 1)]
        if (lastKickAt >= 0 && i.t - lastKickAt < gap) return Step(
            Action.NONE, "Bluetooth kicked — next in ${(gap - (i.t - lastKickAt)) / 1000} s", Action.BT_KICK, gap - (i.t - lastKickAt),
        )
        kicks++
        lastKickAt = i.t
        return Step(Action.BT_KICK, "no hotspot visible, iPhone on Bluetooth — kick $kicks: Bluetooth off/on")
    }

    /** The owner kicked Bluetooth himself: the automatic one waits its full gap again from now. */
    fun kickedByHand(t: Long) {
        kicks++
        lastKickAt = t
    }

    companion object {
        /** Not seen for this long = gone (a scan-list flicker doesn't count). */
        const val VISIBLE_FORGET_MS = 20_000L
        /** One try: a join takes 2–5 s, asking again sooner would cut it. The try itself does nothing while Android is busy ([RootWifi] "enable"). */
        const val JOIN_TRY_MS = 5_000L
        const val JOINING_GRACE_MS = 8_000L
        const val KICK_AFTER_MS = 10_000L
        const val BT_SETTLE_MS = 25_000L
        val KICK_GAPS_MS = longArrayOf(45_000, 60_000, 120_000, 300_000)
    }
}
