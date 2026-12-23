package lt.eb07.ponas

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * The child's home screen (and the device launcher). A fixed top bar with tabs: ☀ balance, 📚 learning,
 * 🎈 play, 🧩 other (apps, camera). Every enabled game installs itself (SyncManager); the parent
 * only hides games. Works in both orientations.
 *  - small ⬇ button (bottom-right): PIN, then the games screen (hide / show);
 *  - hold the top-right corner for 3 s: PIN, then the parent menu.
 */
class HomeActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var scroll: ScrollView
    private lateinit var grid: GridLayout
    private lateinit var emptyPanel: LinearLayout
    private lateinit var emptyImage: ImageView
    private lateinit var emptyText: TextView
    private lateinit var emptyProgress: ProgressBar

    private var renderedSignature: String? = null
    private var lastLaunchAt = 0L

    /** Set by the parent menu's "Refresh" so we can report the result with a toast. */
    var reportNextSyncResult = false

    private val openParentMenu = Runnable { ParentMenu.askPin(this) { ParentMenu.showMenu(this) } }
    private val syncListener = Runnable { onSyncStateChanged() }

    /** While nothing has ever been downloaded, keep retrying so the catalog arrives soon after Wi‑Fi. */
    private val emptyRetry = object : Runnable {
        override fun run() {
            if (Store.loadCatalog(this@HomeActivity).isEmpty()) {
                SyncManager.maybeSync(this@HomeActivity)
                handler.postDelayed(this, 31_000)
            }
        }
    }

    // Version badge (bottom-left, like the dock's): "v9 · Up to date", spinner while busy; tap = check now.
    private lateinit var versionText: TextView
    private lateinit var versionSpinner: ProgressBar
    private val updaterListener: () -> Unit = { renderVersion() }
    private val updateLoop = object : Runnable {
        override fun run() {
            Updater.maybeCheck(this@HomeActivity)
            handler.postDelayed(this, Updater.EVERY_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Immersive.hide(window)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        Immersive.hide(window)
        SyncManager.addListener(syncListener)
        renderSuns()
        render()
        // First start with auto-install: fetch the catalog now so every enabled game arrives at once.
        val p = Store.prefs(this)
        if (!p.getBoolean("auto_install_v1", false)) { p.edit().putBoolean("auto_install_v1", true).apply(); SyncManager.maybeSync(this, force = true) }
        else SyncManager.maybeSync(this)
        Updater.addListener(updaterListener)
        renderVersion()
        handler.removeCallbacks(updateLoop)
        handler.post(updateLoop)
        handler.removeCallbacks(barTick)
        handler.post(barTick)
        FakeGps.start(this)
        handler.removeCallbacks(emptyRetry)
        handler.postDelayed(emptyRetry, 31_000)
    }

    override fun onPause() {
        SyncManager.removeListener(syncListener)
        Updater.removeListener(updaterListener)
        handler.removeCallbacks(updateLoop)
        handler.removeCallbacks(barTick)
        handler.removeCallbacks(openParentMenu)
        handler.removeCallbacks(emptyRetry)
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // the top bar is one row in landscape and two in portrait: rebuild it
        setContentView(buildUi())
        renderedSignature = null
        grid.post { render(); renderVersion() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Immersive.hide(window)
    }

    @Deprecated("Back does nothing on the home screen")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Intentionally empty: back must not leave the home screen.
    }

    private fun onSyncStateChanged() {
        render()
        if (reportNextSyncResult && !SyncManager.catalogRunning) {
            reportNextSyncResult = false
            val err = Store.prefs(this).getString(Store.KEY_LAST_ERROR, null)
            val msg = if (err == null) "Games are up to date" else "Sync problem:\n$err"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    // ---- UI -------------------------------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    @SuppressLint("ClickableViewAccessibility")
    private fun versionBadge(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(0x33FFFFFF)
            setStroke(dp(1), 0x338D6E63)
        }
        alpha = 0.7f
        setPadding(dp(10), 0, dp(12), 0)
        isClickable = true
        contentDescription = "App version, tap to check for updates"
        setOnClickListener { Updater.checkNow(this@HomeActivity) }
        versionSpinner = ProgressBar(context).apply { isIndeterminate = true }
        addView(versionSpinner, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
        versionText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#5D4037"))
            maxLines = 1
            maxWidth = dp(260)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        addView(versionText)
    }

    private fun renderVersion() {
        if (!::versionText.isInitialized) return
        versionText.text = "v${BuildConfig.VERSION_CODE} · ${Updater.status}"
        versionSpinner.visibility = if (Updater.busy) View.VISIBLE else View.GONE
    }

    // ---- Tabs (owner 2026-12-19): balance first and always visible, then learning, play, other ----
    private val tabs = listOf("suns", "learning", "fun", "other")   // + "stats" (the ⏱ button)
    private var tab = "learning"
    private val tabViews = HashMap<String, TextView>()
    private lateinit var walletPanel: LinearLayout

    private fun tabLabel(key: String): String = when (key) {
        "suns" -> "☀️ ${Suns.balance(this)}"
        "learning" -> if (narrow()) "📚" else "📚 Mokomės"
        "fun" -> if (narrow()) "🎈" else "🎈 Žaidžiam"
        else -> if (narrow()) "🧩" else "🧩 Kita"
    }
    private fun narrow(): Boolean = resources.displayMetrics.widthPixels / resources.displayMetrics.density < 760

    private fun selectTab(key: String) {
        tab = key
        Store.prefs(this).edit().putString("home_tab", key).apply()
        renderTabs()
        renderedSignature = null
        render()
        scroll.scrollTo(0, 0)
    }

    private fun renderTabs() {
        if (::timeChip.isInitialized) {
            val min = (Suns.secondsToday(this) + VideoStore.load(this).total) / 60
            timeChip.text = if (min < 60) "⏱ $min min" else "⏱ ${min / 60} h ${min % 60} min"
            val now = java.util.Calendar.getInstance()
            clockText.text = String.format(java.util.Locale.US, "%d:%02d", now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE))
            (timeChip.background as GradientDrawable).setColor(if (tab == "stats") Color.parseColor("#8D6E63") else 0x55FFFFFF)
            timeChip.setTextColor(if (tab == "stats") Color.WHITE else Color.parseColor("#5D4037"))
        }
        for ((key, v) in tabViews) {
            val on = key == tab
            v.text = tabLabel(key)
            v.setTextColor(if (on) Color.WHITE else Color.parseColor(if (key == "suns") "#F57F17" else "#5D4037"))
            (v.background as GradientDrawable).setColor(
                if (on) Color.parseColor(if (key == "suns") "#FFA000" else "#8D6E63")
                else if (key == "suns") Color.parseColor("#FFF8E1") else 0x55FFFFFF)
        }
    }

    private fun portrait(): Boolean = resources.displayMetrics.heightPixels > resources.displayMetrics.widthPixels

    private fun buildTopBar(): View {
        tabViews.clear()
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0x22FFFFFF)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(6), dp(4))
        }
        outer.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // portrait: the clock row goes under the tabs (not enough width for one row)
        val info = if (portrait()) LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(8), 0, dp(6), dp(4))
            outer.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else bar
        for (key in tabs) {
            val t = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (key == "suns") 24f else 19f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(14), 0, dp(14), 0)
                background = GradientDrawable().apply { cornerRadius = dp(26).toFloat() }
                isHapticFeedbackEnabled = false
                setOnClickListener { selectTab(key) }
            }
            tabViews[key] = t
            bar.addView(t, LinearLayout.LayoutParams(0, dp(54), if (key == "suns") 1.1f else 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        // Played today (tap: stats), the time in numbers, and a real clock face (under the parent's hot corner).
        timeChip = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(12), 0, dp(12), 0)
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat() }
            setOnClickListener { selectTab("stats") }
        }
        info.addView(timeChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)).apply { setMargins(dp(6), 0, dp(6), 0) })
        clockText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#3E2723"))
            gravity = Gravity.CENTER
        }
        info.addView(clockText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)).apply { setMargins(dp(2), 0, dp(6), 0) })
        info.addView(ClockView(this), LinearLayout.LayoutParams(dp(58), dp(58)))
        // portrait: the parent's hot corner sits over the tabs row's right end, so leave it free
        if (info !== bar) bar.setPadding(dp(8), dp(4), dp(66), dp(4))
        return outer
    }

    private lateinit var timeChip: TextView
    private lateinit var clockText: TextView
    private val barTick = object : Runnable { override fun run() { renderTabs(); handler.postDelayed(this, 20_000) } }

    private fun buildUi(): View {
        tab = Store.prefs(this).getString("home_tab", "learning")?.takeIf { it in tabs } ?: "learning"
        val root = FrameLayout(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(buildTopBar(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        // Bottom padding: the last row scrolls clear of the version badge and the install button.
        grid = GridLayout(this).apply { setPadding(dp(8), dp(4), dp(8), dp(64)) }
        content.addView(grid, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        walletPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(72))
            visibility = View.GONE
        }
        content.addView(walletPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        emptyPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(16))
            visibility = View.GONE
        }
        emptyImage = ImageView(this)
        emptyProgress = ProgressBar(this).apply { isIndeterminate = true }
        emptyText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(Color.parseColor("#5D4037"))
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        emptyPanel.addView(emptyImage, LinearLayout.LayoutParams(dp(110), dp(110)))
        emptyPanel.addView(emptyProgress, LinearLayout.LayoutParams(dp(64), dp(64)))
        emptyPanel.addView(emptyText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(emptyPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        scroll.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.addView(versionBadge(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(10), 0, 0, dp(14))
        })

        // Small, quiet button for the parent (PIN protected): fine-tune which games show.
        val install = ImageView(this).apply {
            setImageResource(R.drawable.ic_install)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x33FFFFFF)
                setStroke(dp(2), 0x338D6E63)
            }
            alpha = 0.55f
            contentDescription = "Games (parent)"
            setOnClickListener {
                ParentMenu.askPin(this@HomeActivity) {
                    startActivity(Intent(this@HomeActivity, InstallActivity::class.java))
                }
            }
        }
        root.addView(install, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(10), dp(10))
        })

        // Invisible hot corner for the parent menu: hold 3 seconds.
        val corner = View(this)
        corner.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> handler.postDelayed(openParentMenu, 3000)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(openParentMenu)
            }
            true
        }
        root.addView(corner, FrameLayout.LayoutParams(dp(66), dp(66), Gravity.TOP or Gravity.END))
        renderTabs()
        return root
    }

    /** Called on resume and after the parent changes suns: the balance tab label and panel. */
    fun renderSuns() {
        if (tabViews.isEmpty()) return
        renderTabs()
        if (tab == "suns") { renderedSignature = null; render() }
    }

    /** Columns and tile size for the current orientation: ≥ 140 dp tiles, 2+ columns. */
    private fun layoutFor(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val w = dm.widthPixels - dp(16)
        val margin = dp(8)
        var cols = maxOf(2, w / (dp(170) + 2 * margin))
        var size = w / cols - 2 * margin
        if (size > dp(230)) { cols += 1; size = w / cols - 2 * margin }
        return cols to size.coerceAtLeast(dp(140))
    }


    /** Re-render even if nothing in the games changed (the parent edited the app tiles). */
    fun rerender() {
        renderedSignature = null
        render()
    }

    fun render() {
        // The group comes from the newest catalog, so moving a game to another section needs only
        // a site update (installed.json keeps what the game had when it was installed).
        val catalogGroups = Store.loadCatalog(this).associate { (g, _) -> g.id to g.group }
        val hidden = Store.hidden(this)
        val games = Store.loadInstalled(this).filter { it.id !in hidden }
            .map { g -> catalogGroups[g.id]?.let { g.copy(group = it) } ?: g }
            .sortedWith(compareBy({ it.order }, { it.title }))
        val catalogEmpty = Store.loadCatalog(this).isEmpty()
        val running = SyncManager.catalogRunning
        val (cols, size) = layoutFor()
        val apps = AppShortcuts.onHome(this)
        val balance = Suns.balance(this)
        val canPlay = !Suns.enforced(this) || balance > 0 || Suns.playLeft(this) > 0
        val video = VideoStore.load(this)
        val videoLabel = if (video.unlimited) "Video ∞" else "Video · ${(video.left + 59) / 60} min"
        val sig = tab + "#" + videoLabel + "#" + video.total / 60 + "#" + games.joinToString("|") { "${it.id}:${it.hash}:${it.title}:${it.color}:${it.order}:${it.group}" } +
            "#" + apps.joinToString(",") { it.pkg } +
            "#$cols#$size#${games.isEmpty()}#$catalogEmpty#$running#$balance#$canPlay" +
            (if (tab == "suns" || tab == "stats") "#" + Suns.get(this, "wallet") + Suns.get(this, "plan") + Suns.get(this, "days") else "")
        if (sig == renderedSignature) return
        renderedSignature = sig

        grid.removeAllViews()
        grid.columnCount = cols
        val panel = tab == "suns" || tab == "stats"
        walletPanel.visibility = if (panel) View.VISIBLE else View.GONE
        grid.visibility = if (panel) View.GONE else View.VISIBLE
        if (tab == "suns") { renderWallet(games, size); emptyPanel.visibility = View.GONE; return }
        if (tab == "stats") { renderStats(games); emptyPanel.visibility = View.GONE; return }

        val known = setOf("learning", "fun", "other")
        val inTab = games.filter { (if (it.group in known) it.group else "other") == tab }
        if (tab == "fun") {
            // Curated YouTube: has its own time limits, costs no suns.
            grid.addView(makeTile(videoLabel, Color.parseColor("#E53935"), null, R.drawable.ic_video, size) {
                startActivity(VideoActivity.intent(this))
            }.apply { if (video.out) alpha = 0.45f })
        }
        for (g in inTab) {
            val bmp = loadIcon(File(Store.gameDir(this, g.id, g.hash), g.icon), size)
            val t = makeTile(g.title, parseColor(g.color), bmp, null, size) { openGame(g) }
            // no suns: play tiles look asleep (the game itself then shows "learn → ☀")
            if (g.group == "fun" && !canPlay) t.alpha = 0.45f
            grid.addView(t)
        }
        if (tab == "other") {
            grid.addView(makeTile("Kamera", Color.parseColor("#7E57C2"), null, R.drawable.ic_camera, size) {
                openCamera()
            })
            // Android apps the parent put on the home screen (parent menu → Apps on home screen).
            for (a in apps) {
                val icon = AppShortcuts.icon(this, a.pkg, (size * 0.6f).toInt())
                grid.addView(makeTile(a.label, Color.parseColor("#ECEFF1"), icon, null, size) {
                    if (!AppShortcuts.launch(this, a.pkg)) Toast.makeText(this, a.label, Toast.LENGTH_SHORT).show()
                })
            }
        }

        if (games.isEmpty()) {
            emptyPanel.visibility = View.VISIBLE
            when {
                catalogEmpty && running -> {
                    emptyImage.visibility = View.GONE
                    emptyProgress.visibility = View.VISIBLE
                    emptyText.text = "Kraunama…"
                }
                catalogEmpty -> {
                    emptyImage.visibility = View.VISIBLE
                    emptyImage.setImageResource(R.drawable.ic_wifi)
                    emptyProgress.visibility = View.GONE
                    emptyText.text = "Prijunkite Wi‑Fi\nConnect Wi‑Fi"
                }
                else -> {
                    emptyImage.visibility = View.GONE
                    emptyProgress.visibility = View.VISIBLE
                    emptyText.text = "Žaidimai kraunami…"
                }
            }
        } else {
            emptyPanel.visibility = View.GONE
        }
    }

    private fun mins(sec: Int): String = if (sec < 3600) "${sec / 60} min" else "${sec / 3600} h ${sec % 3600 / 60} min"

    /** The ⏱ page: today by game, and the last 7 days (learning / play minutes, suns). */
    private fun renderStats(games: List<Game>) {
        walletPanel.removeAllViews()
        val days = Suns.days(this)
        val today = days.optJSONObject(Suns.todayKey())
        fun line(text: String, sp: Float, bold: Boolean = false, color: String = "#5D4037") = TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(color))
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, dp(3))
        }
        val learn = today?.optInt("learn") ?: 0
        val play = today?.optInt("play") ?: 0
        val other = today?.optInt("other") ?: 0
        walletPanel.addView(line("⏱ Šiandien: ${mins(learn + play + other + VideoStore.load(this).total)}", 30f, true, "#3E2723"))
        walletPanel.addView(line("📚 Mokėsi ${mins(learn)}    🎈 Žaidė ${mins(play)}" + (if (other > 0) "    🧩 ${mins(other)}" else ""), 19f, true))
        walletPanel.addView(line("☀️ Uždirbo ${today?.optInt("earned") ?: 0}    ☀️ Išleido ${today?.optInt("spent") ?: 0}", 19f))
        val video = VideoStore.load(this).total
        if (video > 0) walletPanel.addView(line("📺 Video ${mins(video)}", 19f, true))
        // per game today, longest first
        val per = today?.optJSONObject("games")
        if (per != null && per.length() > 0) {
            val titles = games.associate { it.id to it.title }
            val list = per.keys().asSequence().map { it to per.optInt(it) }.filter { it.second >= 30 }.sortedByDescending { it.second }.toList()
            walletPanel.addView(line("", 6f))
            for ((id, sec) in list.take(12)) walletPanel.addView(line("${titles[id] ?: id}: ${mins(sec)}", 16f))
        }
        // last 7 days
        walletPanel.addView(line("", 8f))
        walletPanel.addView(line("7 dienos", 20f, true, "#3E2723"))
        val cal = java.util.Calendar.getInstance()
        for (i in 0 until 7) {
            val k = "${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.MONTH) + 1}-${cal.get(java.util.Calendar.DAY_OF_MONTH)}"
            val r = days.optJSONObject(k)
            val label = if (i == 0) "Šiandien" else String.format(java.util.Locale.US, "%02d-%02d", cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH))
            walletPanel.addView(line(if (r == null) "$label: —" else "$label: 📚 ${mins(r.optInt("learn"))} · 🎈 ${mins(r.optInt("play"))} · ☀️ +${r.optInt("earned")} −${r.optInt("spent")}", 15f))
            cal.add(java.util.Calendar.DAY_OF_MONTH, -1)
        }
    }

    /** The ☀ tab: how many suns, what today brought, play time left, and where suns come from. */
    private fun renderWallet(games: List<Game>, size: Int) {
        walletPanel.removeAllViews()
        val n = Suns.balance(this)
        walletPanel.addView(TextView(this).apply {
            text = "☀️ $n"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 64f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F57F17"))
            gravity = Gravity.CENTER
        })
        // the suns themselves, so a child who can't read numbers sees how many
        if (n > 0) walletPanel.addView(TextView(this).apply {
            text = "☀️".repeat(minOf(n, 20)) + if (n > 20) " +" else ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        })
        val today = Suns.earnedToday(this)
        val left = Suns.playLeft(this)
        val info = buildString {
            append("Šiandien uždirbta: ").append(today).append(" ☀️")
            if (left > 0) append("   ·   Žaidimo liko: ").append((left + 59) / 60).append(" min")
            append("\n1 ☀️ = ").append(Suns.playSec(this@HomeActivity) / 60).append(" min žaidimo")
        }
        walletPanel.addView(TextView(this).apply {
            text = info
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(Color.parseColor("#5D4037"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(14))
        })
        // focus lessons from the learning plan: the quickest way to new suns
        val focus = Suns.focusGames(this)
        val picks = games.filter { it.id in focus.keys }
        if (picks.isNotEmpty()) {
            walletPanel.addView(TextView(this).apply {
                text = "⭐ Daugiau ☀️ čia"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#5D4037"))
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(4))
            })
            val row = GridLayout(this).apply { columnCount = maxOf(2, layoutFor().first) }
            for (g in picks) {
                val bmp = loadIcon(File(Store.gameDir(this, g.id, g.hash), g.icon), size)
                val mult = focus[g.id] ?: 2
                row.addView(makeTile("${g.title} ×$mult", parseColor(g.color), bmp, null, size) { openGame(g) })
            }
            walletPanel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
    }

    private fun parseColor(s: String): Int =
        try { Color.parseColor(s) } catch (_: Exception) { Color.parseColor("#4CAF50") }

    private fun loadIcon(f: File, targetPx: Int): Bitmap? {
        if (!f.isFile) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetPx) sample *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) {
            null
        }
    }

    private fun makeTile(
        label: String,
        color: Int,
        bitmap: Bitmap?,
        iconRes: Int?,
        size: Int,
        onTap: () -> Unit,
    ): View {
        val dark = isLight(color)
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dpf(28f)
                setColor(color)
            }
            elevation = dpf(3f)
            contentDescription = label
            isHapticFeedbackEnabled = false
        }

        val iconLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        when {
            bitmap != null -> tile.addView(ImageView(this).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, iconLp)
            iconRes != null -> tile.addView(ImageView(this).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, iconLp)
            else -> tile.addView(TextView(this).apply {
                text = label.take(1).uppercase()
                setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.4f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (dark) Color.parseColor("#3E2723") else Color.WHITE)
            }, iconLp)
        }

        tile.addView(TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(if (dark) Color.parseColor("#3E2723") else Color.WHITE)
            if (!dark) setShadowLayer(dpf(2f), 0f, dpf(1f), 0x66000000)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        tile.setOnClickListener { v ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastLaunchAt < 1500) return@setOnClickListener
            lastLaunchAt = now
            v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).withEndAction {
                v.scaleX = 1f
                v.scaleY = 1f
                onTap()
            }.start()
        }

        val m = dp(8)
        tile.layoutParams = GridLayout.LayoutParams().apply {
            width = size
            height = size
            setMargins(m, m, m, m)
        }
        return tile
    }

    private fun isLight(color: Int): Boolean {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return lum > 186
    }

    // ---- Actions --------------------------------------------------------------------------

    private fun openGame(g: Game) {
        startActivity(GameActivity.intent(this, g))
    }

    private fun openCamera() {
        val explicit = Intent(Intent.ACTION_MAIN).setComponent(
            ComponentName("com.softwinner.camera2", "com.softwinner.camera2.CameraLauncher"))
        try {
            startActivity(explicit)
        } catch (_: Exception) {
            try {
                startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            } catch (_: Exception) {
                Toast.makeText(this, "Camera not available", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
