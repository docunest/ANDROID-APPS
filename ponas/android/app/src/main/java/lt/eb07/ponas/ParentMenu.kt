package lt.eb07.ponas

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** PIN-protected menu for the parent. Plain AlertDialogs: no extra screens, no extra RAM. */
object ParentMenu {

    private const val DIALOG_THEME = android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

    fun askPin(home: Activity, onCancel: () -> Unit = {}, onOk: () -> Unit) {
        if (home.isFinishing) return
        val input = pinField(home, "PIN")
        val dialog = AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle("Parent PIN")
            .setView(padded(home, input))
            .setPositiveButton("OK") { _, _ ->
                if (input.text.toString() == Store.pin(home)) {
                    onOk()
                } else {
                    Toast.makeText(home, "Wrong PIN", Toast.LENGTH_SHORT).show()
                    onCancel()
                }
            }
            .setNegativeButton("Cancel") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    fun showMenu(home: HomeActivity) {
        val items = arrayOf(
            "Games: hide / show",
            "Refresh games now",
            "Sync status and last error",
            "Open Android Settings",
            "Open normal launcher",
            "Change PIN",
            "Versions",
            "App update",
            "Apps on home screen",
            "Suns ☀ (wallet, play time)",
            "Video time 📺",
        )
        AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle("Ponas – parent menu")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> home.startActivity(Intent(home, InstallActivity::class.java))
                    1 -> refresh(home)
                    2 -> showText(home, "Sync status", statusText(home))
                    3 -> startSafely(home, Intent(Settings.ACTION_SETTINGS))
                    4 -> openLauncher3(home)
                    5 -> changePin(home)
                    6 -> showText(home, "Versions", versionsText(home))
                    7 -> showUpdate(home)
                    8 -> pickApps(home)
                    9 -> sunsMenu(home)
                    10 -> videoMenu(home) { home.rerender() }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Sun wallet: learning games earn suns, fun games cost 1 sun per 2 minutes (rules in ponas.js). */
    private fun sunsMenu(home: HomeActivity) {
        val on = Suns.enforced(home)
        val items = arrayOf("+1 ☀", "+5 ☀", "−1 ☀", if (on) "Fun games cost suns: ON (tap to turn off)" else "Fun games cost suns: OFF (tap to turn on)")
        AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle("Suns: ${Suns.balance(home)} ☀")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> Suns.add(home, 1)
                    1 -> Suns.add(home, 5)
                    2 -> Suns.add(home, -1)
                    3 -> Suns.setEnforced(home, !on)
                }
                home.renderSuns()
                sunsMenu(home)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Video time (VideoTime.kt): also opened from the player's 🔒, after the same PIN. */
    fun videoMenu(a: Activity, onDone: () -> Unit) {
        val t = VideoStore.load(a)
        val items = arrayOf("+10 min", "+25 min", if (t.unlimited) "Unlimited: ON (tap to turn off)" else "Unlimited until the end of today", "Stop now (next session after the break)")
        AlertDialog.Builder(a, DIALOG_THEME)
            .setTitle((if (t.unlimited) "Video: unlimited today" else "Video: ${(t.left + 59) / 60} min left") + " · watched ${t.total / 60} min")
            .setItems(items) { _, which ->
                val now = System.currentTimeMillis()
                VideoStore.save(a, when (which) {
                    0 -> t.addExtra(10 * 60, now)
                    1 -> t.addExtra(25 * 60, now)
                    2 -> t.setUnlimited(!t.unlimited, now)
                    else -> t.endSession(now)
                })
                onDone()
            }
            .setNegativeButton("Close") { _, _ -> onDone() }
            .setOnCancelListener { onDone() }
            .show()
    }

    /** Tick the Android apps that get a tile on the home screen (under Kita). */
    private fun pickApps(home: HomeActivity) {
        val all = AppShortcuts.launchable(home)
        val chosen = AppShortcuts.chosen(home).toMutableList()
        val checked = BooleanArray(all.size) { all[it].pkg in chosen }
        AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle("Apps on home screen")
            .setMultiChoiceItems(all.map { it.label }.toTypedArray(), checked) { _, which, on -> checked[which] = on }
            .setPositiveButton("Save") { _, _ ->
                // keep the earlier order, new ones at the end
                val picked = all.filterIndexed { i, _ -> checked[i] }.map { it.pkg }
                AppShortcuts.save(home, chosen.filter { it in picked } + picked.filter { it !in chosen })
                home.rerender()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Self-update status (Updater), with "check now" and the one-time "allow installs" switch. */
    private fun showUpdate(home: HomeActivity) {
        val allowed = home.packageManager.canRequestPackageInstalls()
        val text = buildString {
            append("App build: ").append(BuildConfig.VERSION_CODE).append(" (").append(BuildConfig.VERSION_NAME).append(")\n")
            append("Installs from Ponas allowed: ").append(if (allowed) "yes" else "NO — tap Allow").append("\n\n")
            append("Last check: ").append(Updater.lastStatus(home).ifEmpty { "not yet" })
        }
        AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle("App update")
            .setMessage(text)
            .setPositiveButton("Check now") { _, _ ->
                Updater.checkNow(home)
                toast(home, "Checking for a new build…")
            }
            .setNeutralButton("Allow") { _, _ -> startSafely(home, Updater.permissionIntent(home)) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun refresh(home: HomeActivity) {
        home.reportNextSyncResult = true
        if (SyncManager.maybeSync(home, force = true)) {
            Toast.makeText(home, "Refreshing…", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(home, "A sync is already running", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fmt(t: Long): String =
        if (t <= 0L) "never" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))

    private fun statusText(home: HomeActivity): String {
        val p = Store.prefs(home)
        val err = p.getString(Store.KEY_LAST_ERROR, null)
        return buildString {
            append("State: ").append(if (SyncManager.isRunning) "syncing…" else "idle").append('\n')
            append("Last attempt: ").append(fmt(p.getLong(Store.KEY_LAST_ATTEMPT, 0))).append('\n')
            append("Last success: ").append(fmt(p.getLong(Store.KEY_LAST_OK, 0))).append('\n')
            append("Games installed: ").append(Store.loadInstalled(home).size).append("\n\n")
            if (err == null) {
                append("Last error: none")
            } else {
                append("Last error (").append(fmt(p.getLong(Store.KEY_LAST_ERROR_AT, 0))).append("):\n")
                append(err)
            }
            append("\n\nSource: ").append(SyncManager.MANIFEST_URL)
            append("\n\n").append(FakeGps.statusText(home))
        }
    }

    private fun versionsText(home: HomeActivity): String {
        val info = home.packageManager.getPackageInfo(home.packageName, 0)
        @Suppress("DEPRECATION")
        val code = info.versionCode
        val manifestVersion = Store.prefs(home).getLong(Store.KEY_MANIFEST_VERSION, 0)
        return buildString {
            append("App: ").append(info.versionName).append(" (").append(code).append(")\n")
            append("Package: ").append(home.packageName).append('\n')
            append("Manifest version: ").append(manifestVersion)
            if (manifestVersion > 0) append(" (").append(fmt(manifestVersion * 1000)).append(")")
            append("\n\nGames:\n")
            val games = Store.loadInstalled(home)
            if (games.isEmpty()) append("(none)")
            for (g in games) {
                append("• ").append(g.title).append(" [").append(g.id).append("] v").append(g.version)
                    .append(" · ").append(g.hash.take(10)).append('\n')
            }
        }
    }

    private fun changePin(home: HomeActivity) {
        val a = pinField(home, "New PIN (4 digits)")
        val b = pinField(home, "Repeat new PIN")
        val box = LinearLayout(home).apply {
            orientation = LinearLayout.VERTICAL
            addView(a)
            addView(b)
        }
        AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle("Change PIN")
            .setView(padded(home, box))
            .setPositiveButton("Save") { _, _ ->
                val p1 = a.text.toString()
                val p2 = b.text.toString()
                when {
                    !Regex("^[0-9]{4}$").matches(p1) -> toast(home, "PIN must be 4 digits")
                    p1 != p2 -> toast(home, "PINs don't match")
                    else -> {
                        Store.setPin(home, p1)
                        toast(home, "PIN changed")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openLauncher3(home: HomeActivity) {
        val i = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage("com.android.launcher3")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startSafely(home, i)) {
            home.packageManager.getLaunchIntentForPackage("com.android.launcher3")?.let {
                startSafely(home, it)
            }
        }
    }

    private fun startSafely(home: HomeActivity, i: Intent): Boolean = try {
        home.startActivity(i)
        true
    } catch (e: Exception) {
        toast(home, "Can't open: ${e.message}")
        false
    }

    private fun showText(home: HomeActivity, title: String, text: String) {
        val tv = TextView(home).apply {
            this.text = text
            setTextIsSelectable(true)
            textSize = 14f
        }
        val scroll = ScrollView(home).apply { addView(padded(home, tv)) }
        AlertDialog.Builder(home, DIALOG_THEME)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun pinField(home: Activity, hint: String) = EditText(home).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(InputFilter.LengthFilter(4))
        isSingleLine = true
    }

    private fun padded(home: Activity, v: android.view.View): LinearLayout {
        val pad = (20 * home.resources.displayMetrics.density).toInt()
        return LinearLayout(home).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(v)
        }
    }

    private fun toast(home: HomeActivity, msg: String) =
        Toast.makeText(home, msg, Toast.LENGTH_SHORT).show()
}
