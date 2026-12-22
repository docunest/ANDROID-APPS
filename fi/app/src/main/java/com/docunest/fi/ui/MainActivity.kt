package com.docunest.fi.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.docunest.fi.App
import com.docunest.fi.Updater
import com.docunest.fi.data.DlState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as App
    /** Opened by a link: which tab to show, and an add-on address for the sign-in form. */
    private val wantTab = MutableStateFlow<String?>(null)
    private val addon = MutableStateFlow("")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state == null) take(intent)
        app.startDownloads()
        app.scope.launch(Dispatchers.IO) { Updater.check() }
        setContent {
            MaterialTheme(darkColorScheme(primary = Ink.accent, onPrimary = Ink.bg, background = Ink.bg, surface = Ink.card, onSurface = Ink.text, onBackground = Ink.text)) {
                Box(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding()) { Root() }
            }
        }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i) }
    override fun onStart() { super.onStart(); app.sync() }

    private fun take(i: Intent) {
        i.getStringExtra("tab")?.let { wantTab.value = it }
        val text = i.dataString ?: i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val token = Regex("[?&]t=([A-Za-z0-9_-]{20,})").find(text)?.groupValues?.get(1)
        val page = Regex("https://(?:www\\.)?filmai\\.in(?:/\\S*)?", RegexOption.IGNORE_CASE).find(text)?.value
        val a = Regex("(?:stremio|https)://\\S+/manifest\\.json", RegexOption.IGNORE_CASE).find(text)?.value
        if (a != null) { addon.value = a; wantTab.value = "settings" } else if (token != null && ("/kino" in text || text.startsWith("fi:"))) { app.link(token); wantTab.value = "home" }
        else if (page != null) com.docunest.fi.data.Filmai.wanted(page).let { q -> if (q.isNotEmpty()) { app.query.value = q; wantTab.value = "search" } }
    }

    @Composable private fun Root() {
        val login by app.login.collectAsState(); val shared by addon.collectAsState()
        var skipped by rememberSaveable { mutableStateOf(false) }
        // Downloads keep working without a login, so signing in can wait.
        if (login == null && !skipped) { SignIn(app, shared, later = { skipped = true }) { addon.value = "" }; return }

        var tab by rememberSaveable { mutableStateOf("home") }
        val open = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf<String>() }
        val want by wantTab.collectAsState()
        LaunchedEffect(want) { want?.let { tab = it; open.clear(); wantTab.value = null } }
        val keep = rememberSaveableStateHolder()
        BackHandler(open.isNotEmpty() || tab != "home") { if (open.isNotEmpty()) { keep.removeState(open.last()); open.removeAt(open.lastIndex) } else tab = "home" }

        val items by app.downloads.items.collectAsState()
        Column {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val at = open.lastOrNull() ?: tab; val go = { id: String -> open.remove(id); open.add(id); Unit }
                keep.SaveableStateProvider(at) {
                    when (at) {
                        "home" -> Home(app, go) { tab = it }
                        "search" -> Search(app, go)
                        "downloads" -> DownloadsScreen(app, go)
                        "settings" -> Settings(app, shared) { addon.value = "" }
                        else -> TitleScreen(app, at) { if (open.isNotEmpty()) open.removeAt(open.lastIndex) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(Ink.card).padding(horizontal = 4.dp)) {
                val busy = items.count { it.state == DlState.RUNNING || it.state == DlState.QUEUED }
                for ((id, name) in listOf("home" to "My films", "search" to "Search", "downloads" to if (busy > 0) "Downloads ($busy)" else "Downloads", "settings" to "Settings")) {
                    val on = open.isEmpty() && tab == id
                    Box(Modifier.weight(1f).height(56.dp).press { open.clear(); tab = id }, Alignment.Center) { T(name, color = if (on) Ink.accent else Ink.dim, bold = on, size = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp), lines = 1) }
                }
            }
        }
    }
}
