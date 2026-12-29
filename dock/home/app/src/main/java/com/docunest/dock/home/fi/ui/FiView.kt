package com.docunest.dock.home.fi.ui

import android.annotation.SuppressLint
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.docunest.dock.home.fi.Fi
import com.docunest.dock.home.fi.data.DlState
import com.docunest.dock.home.fi.data.Filmai
import kotlinx.coroutines.flow.MutableStateFlow

/** The film player inside Car home's Video page: its screens, and the video on top of them while one plays. */
@SuppressLint("ViewConstructor")
class FiView(private val activity: ComponentActivity, /** A film is open: it gets the whole secondary area. */ private val playing: (Boolean) -> Unit) : FrameLayout(activity) {
    private val fi = Fi.of(activity)
    private var player: FiPlayer? = null
    /** Opened by a link: which tab to show, and an add-on address for the sign-in form. */
    private val wantTab = MutableStateFlow<String?>(null)
    private val addon = MutableStateFlow("")

    init {
        addView(ComposeView(activity).apply {
            setContent {
                MaterialTheme(darkColorScheme(primary = Ink.accent, onPrimary = Ink.bg, background = Ink.bg, surface = Ink.card, onSurface = Ink.text, onBackground = Ink.text)) {
                    Box(Modifier.fillMaxSize().background(Ink.bg)) { Root() }
                }
            }
        }, LayoutParams(-1, -1))
        fi.onPlay = { p ->
            com.docunest.dock.home.radio.Radio.pause() // no double audio; it comes back when Video closes
            player?.close()
            player = FiPlayer(activity, fi, p) { f -> removeView(f); if (player === f) { player = null; playing(false) }; fi.sync() }.also { addView(it, LayoutParams(-1, -1)); it.begin() }
            playing(true)
        }
        fi.sync()
    }

    /** A Kino link, the add-on's address or a page of filmai.in, sent to the car. */
    fun open(text: String) {
        val token = Regex("/kino\\?(?:\\S*&)?t=([A-Za-z0-9_-]{20,})").find(text)?.groupValues?.get(1)
        val a = Regex("(?:stremio|https)://\\S+/manifest\\.json", RegexOption.IGNORE_CASE).find(text)?.value
        when {
            token != null -> { fi.link(token); wantTab.value = "home" }
            a != null -> { addon.value = a; wantTab.value = "settings" }
            else -> Filmai.wanted(text).let { q -> if (q.isNotEmpty()) { fi.query.value = q; wantTab.value = "search" } }
        }
    }

    /** Steering wheel: only while a video is open. */
    fun key(code: Int): Boolean = player?.key(code) ?: false
    fun back(): Boolean = player?.let { it.close(); true } ?: false
    fun pause() { player?.pause() }
    fun close() { player?.close(); fi.onPlay = null }

    @Composable private fun Root() {
        val login by fi.login.collectAsState(); val shared by addon.collectAsState()
        var skipped by rememberSaveable { mutableStateOf(false) }
        // Downloads keep working without a login, so signing in can wait.
        if (login == null && !skipped) { SignIn(fi, shared, later = { skipped = true }) { addon.value = "" }; return }

        var tab by rememberSaveable { mutableStateOf("home") }
        val open = remember { mutableStateListOf<String>() }
        val want by wantTab.collectAsState()
        LaunchedEffect(want) { want?.let { tab = it; open.clear(); wantTab.value = null } }
        val keep = rememberSaveableStateHolder()
        val back = { if (open.isNotEmpty()) { keep.removeState(open.last()); open.removeAt(open.lastIndex) }; Unit }
        BackHandler(open.isNotEmpty() || tab != "home") { if (open.isNotEmpty()) back() else tab = "home" }

        val items by fi.downloads.items.collectAsState(); val busy = items.count { it.state == DlState.RUNNING || it.state == DlState.QUEUED }
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
                for ((id, name) in listOf("home" to "My films", "search" to "Search", "downloads" to if (busy > 0) "Downloads ($busy)" else "Downloads", "settings" to "Settings")) {
                    val on = tab == id && open.isEmpty()
                    Box(Modifier.weight(1f).height(48.dp).background(Ink.card, androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).press { open.clear(); tab = id }, Alignment.Center) { T(name, color = if (on) Ink.accent else Ink.text, bold = on, size = 16.sp, lines = 1) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val at = open.lastOrNull() ?: tab; val go = { id: String -> open.remove(id); open.add(id); Unit }
                keep.SaveableStateProvider(at) {
                    when (at) {
                        "home" -> Home(fi, go)
                        "search" -> Search(fi, go)
                        "downloads" -> DownloadsScreen(fi, go)
                        "settings" -> Settings(fi, shared) { addon.value = "" }
                        else -> TitleScreen(fi, at, back)
                    }
                }
            }
        }
    }
}
