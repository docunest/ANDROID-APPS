package com.docunest.dock.home.core

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Car home's Wi-Fi page (owner, 2026-12-22): what the Wi-Fi doctor knows, as data, and its buttons.
 * Read once a second while the page is open ([json]); [act] is what the owner tapped.
 */
object WifiPage {
    /** What's going on, in one line, and how long until the doctor acts by itself. */
    class Progress(val state: String, val text: String, val next: String?, val inS: Int?)

    /**
     * Pure (unit-tested). [busy] = something is running now, for [busyS] seconds; [step] = the doctor's
     * last decision, [stepAgeMs] old; [kickedAgoS] = last Bluetooth kick, null = none lately.
     */
    fun progress(
        connected: Boolean, wifiOn: Boolean, autoFix: Boolean,
        busy: String?, busyS: Int, step: WifiPlan.Step?, stepAgeMs: Long, kickedAgoS: Int?, near: String?,
    ): Progress {
        if (busy != null) return Progress("busy", "$busy… $busyS s", null, null)
        val kicked = kickedAgoS?.let { "Bluetooth was kicked $it s ago" }
        if (connected) return Progress("ok", "", null, null)
        if (!wifiOn) return Progress("waiting", "Wi-Fi is off on the head unit", null, null)
        if (!autoFix) return Progress("waiting", "Automatic fixing is off — use the buttons", null, null)
        val left = step?.takeIf { it.waitMs > 0 }?.let { ((it.waitMs - stepAgeMs).coerceAtLeast(0) + 999) / 1000 }?.toInt()
        return when (step?.next) {
            WifiPlan.Action.BT_KICK -> Progress(
                "waiting", (kicked?.let { "$it, waiting for the iPhone's hotspot" } ?: "No hotspot in range yet"), if (kicked != null) "next kick" else "Bluetooth kick", left,
            )
            WifiPlan.Action.JOIN, WifiPlan.Action.RESTART_AND_JOIN -> Progress("waiting", "${near ?: "Your network"} is in range", "joining", left)
            else -> Progress("waiting", listOfNotNull(kicked, step?.why ?: "Looking for your networks").joinToString(" — "), null, null)
        }
    }

    fun json(context: Context): String {
        val w = WifiDoctor
        val now = SystemClock.elapsedRealtime()
        fun ago(t: Long): Any = if (t > 0) (now - t) / 1000 else JSONObject.NULL
        val nets = JSONArray()
        w.nearbyNow().forEach { n ->
            nets.put(JSONObject().put("ssid", n.ssid).put("rssi", n.rssi).put("freq", n.freqMhz).put("on", w.connected && n.ssid == w.ssid).put("agoS", ago(n.at)))
        }
        val kickedAgo = w.kickedAt.takeIf { it > 0 }?.let { ((now - it) / 1000).toInt() }?.takeIf { it < 15 * 60 }
        val b = w.busy
        val p = progress(
            w.connected, w.enabled, w.autoFix, b?.what, b?.let { ((now - it.at) / 1000).toInt() } ?: 0,
            w.step, now - w.stepAt, kickedAgo, w.nearbyNow().firstOrNull()?.ssid,
        )
        val c = w.checks
        return JSONObject()
            .put("on", w.enabled).put("connected", w.connected).put("ssid", w.ssid ?: "")
            .put("rssi", w.rssi).put("mbps", w.linkMbps).put("freq", w.freqMhz)
            .put("pingMs", w.link.avgMs() ?: JSONObject.NULL).put("lossPct", (w.link.loss() * 100).toInt())
            .put("link", w.link.level().name).put("measured", w.link.count())
            // The doctor's sentences say "iPhone"; on Starlink or a campsite it's a router.
            .put("verdict", w.verdict.text.let { if (w.ssid?.contains("iPhone", true) == false) it.replace("the iPhone", "the router").replace("iPhone", "Router") else it }).put("level", w.verdict.level.name).put("internet", w.verdict.internet ?: JSONObject.NULL)
            .put("webMs", c?.httpMs ?: JSONObject.NULL).put("checkedAgoS", ago(w.checkedAt))
            .put("downS", if (!w.connected) ago(w.downSince) else JSONObject.NULL).put("upS", if (w.connected) ago(w.upSince) else JSONObject.NULL)
            .put("root", w.hasRoot == true).put("pinned", w.pinned ?: "")
            .put("phone", BtKick.phone ?: "").put("btKnown", BtKick.usable).put("btOff", if (BtPause.on) BtPause.leftS() else JSONObject.NULL).put("btCan", GocBt.present())
            .put("kicks", BtKick.summary(context) ?: "")
            .put("nets", nets)
            .put("region", WifiRegion.json())
            .put("state", p.state).put("text", p.text).put("next", p.next ?: "").put("inS", p.inS ?: JSONObject.NULL)
            .put("note", w.note?.text ?: "").put("noteAgoS", ago(w.note?.at ?: 0L))
            .toString()
    }

    /** "join <name>", "kick", "reset" or "auto". False = not one of ours. */
    fun act(context: Context, arg: String): Boolean {
        DebugLog.log("WIFI", "Car home: $arg")
        when {
            arg == "kick" -> WifiDoctor.kickNow()
            arg == "reset" -> WifiDoctor.resetNow()
            arg == "bton" -> BtPause.end()
            arg.startsWith("btoff ") -> BtPause.start(context, arg.removePrefix("btoff ").toIntOrNull() ?: 0)
            arg == "auto" -> WifiDoctor.autoNow()
            arg.startsWith("region ") -> WifiRegion.choose(arg.removePrefix("region "))
            arg.startsWith("join ") -> WifiDoctor.joinNow(arg.removePrefix("join "))
            else -> return false
        }
        return true
    }
}
