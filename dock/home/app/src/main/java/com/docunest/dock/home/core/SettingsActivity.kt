package com.docunest.dock.home.core

import com.docunest.dock.home.BuildConfig
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** One-time setup on the head unit (done parked — nothing here is needed while driving). */
class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Palette.BG); addView(col) })

        section("Permissions")
        val overlay = Settings.canDrawOverlays(this)
        val location = Locator.hasPermission(this)
        col.addView(label("Display over other apps: ${if (overlay) "✓" else "✗"}    Location: ${if (location) "✓" else "✗"}", 15f))
        row(
            bigButton("Grant all with root", Palette.BLUE, 15f) {
                Thread {
                    val ok = Root.grantAll(this)
                    runOnUiThread {
                        Toast.makeText(this, if (ok) "Granted" else "Root refused — use the buttons instead", Toast.LENGTH_LONG).show()
                        if (ok) CoreService.start(this)
                        render()
                    }
                }.start()
            },
            bigButton("Overlay…", Palette.CARD_HI, 15f) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            bigButton("Location…", Palette.CARD_HI, 15f) {
                val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
                requestPermissions(perms.toTypedArray(), 1)
            },
        )
        switch("Start by itself when the car starts", prefs.startOnBoot) { prefs.startOnBoot = it }

        section("Server (MapPal)")
        val url = field(prefs.serverUrl, "https://your-mappal.vercel.app")
        val token = field(prefs.token, "token")
        row(
            bigButton("Save + test", Palette.BLUE, 15f) {
                prefs.serverUrl = url.text.toString()
                prefs.token = token.text.toString()
                Thread {
                    val msg = runCatching { Api(this).call("GET", "/api/dock/items?since=2100-01-01T00:00:00Z"); "Connected ✓" }
                        .getOrElse { it.message ?: "Failed" }
                    runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                    Sync.pollSoon()
                }.start()
            },
        )
        col.addView(label(Store.status, 13f, Palette.MUTED))

        section("Offline map data")
        col.addView(label(OfflinePacks.installed(this).let { i ->
            if (i.isEmpty()) "Nothing installed — fuel, rest areas, camper services … for driving with no signal."
            else "Installed: " + i.keys.joinToString { OfflinePacks.COUNTRIES[it] ?: it } + " · " + OfflinePacks.status
        }, 13f, Palette.MUTED))
        row(bigButton("🗺 Offline map data (Spain, Portugal, France, Italy, Germany)", Palette.BLUE, 15f) {
            startActivity(Intent(this, OfflineDataActivity::class.java))
        })

        section("Network")
        switch("When Wi-Fi drops: a card over the screen with the last 3 minutes (tap = dashboard). Off: only the Wi-Fi icon turns red", prefs.dropCard) { prefs.dropCard = it }
        row(bigButton("📊 Network dashboard", Palette.BLUE, 14f) { startActivity(Intent(this, NetDashActivity::class.java)) })

        section("Police ahead (from Waze)")
        col.addView(label("When Waze has a police report ahead (along the route, or in front of you without one) the " +
            "screen edges flash red / blue with \"🚓 POLICE · 650 m\" at the top — about 90 s before you get there " +
            "(1.5–4 km), and for anything within 500 m whatever the direction (better too many than too few). Touches go through; the middle of the screen stays clear. Reads Waze's detail log " +
            "on this unit; nothing is sent anywhere.\n" + policeStatus(), 13f, Palette.MUTED))
        switch("Flash for police ahead", prefs.policeFlash) { prefs.policeFlash = it }
        switch("Record Waze details while driving (road type, turns, reports → debug log)", prefs.wazeRecord) {
            prefs.wazeRecord = it; WazeTap.enabled = it
        }
        switch("Average speed sections: panel with your average while inside one", prefs.avgZones) { prefs.avgZones = it }
        row(bigButton("⏱ Test the average-speed panel (8 s)", Palette.CARD_HI, 14f) {
            CoreService.start(this, CoreService.ACTION_ZONE_TEST)
            Toast.makeText(this, "Close this screen to see it over Waze", Toast.LENGTH_SHORT).show()
        })
        row(bigButton("🚓 Test the flash (6 s)", Palette.RED, 14f) {
            CoreService.start(this, CoreService.ACTION_POLICE_TEST)
            Toast.makeText(this, "Close this screen to see it over Waze", Toast.LENGTH_SHORT).show()
        })
        row(bigButton("Turn Waze's detail log back on", Palette.CARD_HI, 14f) {
            AlertDialog.Builder(this).setMessage("Waze closes for a few seconds and reopens (navigation resumes). Do it now?")
                .setPositiveButton("Do it") { _, _ ->
                    Thread {
                        val ok = Police.enableDebug()
                        runOnUiThread { Toast.makeText(this, if (ok) "Done — Waze restarted" else "Couldn't (root?)", Toast.LENGTH_LONG).show() }
                    }.start()
                }.setNegativeButton("Not now", null).show()
        })

        section("iDrive")
        row(bigButton("🧪 iDrive test (records every control)", Palette.CARD_HI, 15f) {
            startActivity(Intent(this, IDriveLabActivity::class.java))
        })

        section("GPS")
        col.addView(label("Auto doctor: watches the GPS while the car is on and starts the GPS doctor's fixes by itself when it breaks. Waits out tunnels, underground car parks and places where the GPS always drops.", 13f, Palette.MUTED))
        switch("GPS auto doctor", AutoDoctor.enabled(this)) { AutoDoctor.setEnabled(this, it) }
        col.addView(label("Parked position: after a start with no sky (garage), give Waze the last saved GPS position until the van moves, so a route can be set. The real GPS is paused meanwhile and gets it back at once when you drive or the sky shows.", 13f, Palette.MUTED))
        switch("Show parked position after start", ParkedPosition.enabled(this)) { ParkedPosition.setEnabled(this, it) }

        section("Updates")
        col.addView(label("Build ${BuildConfig.VERSION_CODE}. New builds from GitHub install by themselves (root), checked at the start and every 3 min.", 13f, Palette.MUTED))
        switch("Install updates automatically", prefs.autoUpdate) { prefs.autoUpdate = it }
        row(bigButton("Check now", Palette.CARD_HI, 15f) {
            Updater.checkSoon(this, force = true)
            Toast.makeText(this, "Checking… a new one shows a card once it is downloaded", Toast.LENGTH_LONG).show()
        })
    }

    private fun policeStatus(): String {
        val log = when (Police.debugLog) { true -> "Waze detail log: on ✓"; false -> "⚠ Waze detail log is OFF — no police reports until it's back on"; null -> "Waze detail log: not checked yet" }
        val n = Police.reports.size
        return "$log · ${Police.status}" + if (n > 0) " · $n report${if (n == 1) "" else "s"} known now" else ""
    }

    private fun section(title: String) {
        col.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(18)) })
        col.addView(label(title, 20f, bold = true))
    }

    private fun row(vararg views: View) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
        views.forEach { r.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(56)).apply { marginEnd = dp(8) }) }
        col.addView(r)
    }

    private fun field(value: String, hint: String) = EditText(this).apply {
        setText(value)
        this.hint = hint
        setTextColor(Palette.TEXT)
        setHintTextColor(Palette.MUTED)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        isSingleLine = true
    }.also { col.addView(it) }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun switch(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
        col.addView(Switch(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(Palette.TEXT)
            isChecked = value
            minHeight = dp(48)
            setOnCheckedChangeListener { _, c -> onChange(c) }
        })
    }

}
