package com.docunest.fi.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.docunest.fi.App
import com.docunest.fi.BuildConfig
import com.docunest.fi.Updater
import com.docunest.fi.data.Filmai
import com.docunest.fi.data.HttpError
import com.docunest.fi.domain.Logic
import com.docunest.fi.domain.Title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable fun Field(value: String, set: (String) -> Unit, label: String, m: Modifier = Modifier, secret: Boolean = false, type: KeyboardType = KeyboardType.Text, action: ImeAction = ImeAction.Next, done: () -> Unit = {}) = OutlinedTextField(
    value, set, m.fillMaxWidth(), label = { T(label, size = 14.sp, color = Ink.dim) }, singleLine = true, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, if (secret) KeyboardType.Password else type, action), keyboardActions = if (action == ImeAction.Next) KeyboardActions.Default else KeyboardActions(onAny = { done() }),
)

/** Checked by filmai.in itself, from this device; the login goes nowhere else. */
@Composable fun SignInForm(app: App, shared: String, done: () -> Unit) {
    val old = remember { app.login.value }
    var user by rememberSaveable { mutableStateOf(old?.username.orEmpty()) }
    var pass by remember { mutableStateOf("") } // never written to saved state
    var server by rememberSaveable { mutableStateOf(old?.server ?: "https://filmai.in") }
    var addon by rememberSaveable { mutableStateOf(old?.addon?.let { "$it/manifest.json" }.orEmpty()) }
    LaunchedEffect(shared) { if (shared.isNotEmpty()) addon = shared }
    var show by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val go: () -> Unit = {
        if (!busy) scope.launch {
            busy = true; error = ""
            try { app.signIn(Filmai.parse(server, user, pass.ifEmpty { if (user == old?.username) old.password else "" }, addon)); app.sync(); done() } catch (e: HttpError) { error = e.message.orEmpty() }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field(user, { user = it }, "filmai.in username")
        Field(pass, { pass = it }, if (old != null) "Password (empty = keep)" else "Password", secret = !show)
        Field(addon, { addon = it }, "Add-on address (optional)", type = KeyboardType.Uri, action = ImeAction.Done, done = go)
        Hint("The add-on address lets you choose language and quality. It's on filmai.in/apps under Nuvio: open it on this device and pick FI, or copy it here.")
        if (show) Field(server, { server = it }, "Server", type = KeyboardType.Uri, action = ImeAction.Done, done = go)
        if (error.isNotEmpty()) Hint(error, Ink.bad)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn(if (busy) "Checking…" else "Sign in", on = !busy, main = true, f = go)
            Btn(if (show) "Hide password" else "Show password and server") { show = !show }
        }
    }
}

@Composable fun SignIn(app: App, shared: String, later: () -> Unit, done: () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        H1("FI"); Hint("Sign in with your filmai.in account. This device asks filmai.in directly and keeps the login encrypted.")
        SignInForm(app, shared, done); Spacer(Modifier.height(20.dp)); Btn("Not now") { later() }
    }
}

@Composable fun Home(app: App, go: (String) -> Unit, tab: (String) -> Unit) {
    val s by app.library.shelf.collectAsState(); val note by app.syncNote.collectAsState(); val newer by Updater.latest.collectAsState(); val linked by app.linked.collectAsState()
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val going = remember(s.watch) { Logic.going(s.watch).take(20) }; val tags = remember(s.bookmarks) { Logic.allTags(s.bookmarks) }
    val shown = tag?.takeIf { t -> tags.any { it.first == t } }; val marks = if (shown == null) s.bookmarks else s.bookmarks.filter { Logic.hasTag(it.tags, shown) }
    val over = remember(s.watch) { s.watch.filter { it.done && it.season == null }.mapNotNull { s.titles[it.titleId] }.take(40) }
    LazyVerticalGrid(GridCells.Adaptive(106.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        full { H1("My films") }
        if (newer > BuildConfig.VERSION_CODE) full { Btn("New version 1.$newer: see Settings") { tab("settings") } }
        if (linked && note.isNotEmpty()) full { Hint("$note Showing what's saved here.", Ink.accent) }
        if (going.isNotEmpty()) full {
            Column {
                H2("Continue")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(going, { it.key }) { w ->
                        val t = s.titles[w.titleId] ?: return@items
                        val left = if (w.done) "finished" else if (w.dur > 0) "${Logic.clock(w.dur - w.pos)} left" else "started"
                        Poster(t, if (w.season != null) "${Logic.code(w.season!!, w.episode ?: 0)}, $left" else left, if (w.done) 1f else if (w.dur > 0) w.pos.toFloat() / w.dur else 0f, m = Modifier.width(120.dp)) { go(t.id) }
                    }
                }
            }
        }
        full { H2("Bookmarks" + if (marks.isNotEmpty()) "  ${marks.size}" else "") }
        if (tags.isNotEmpty()) full { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { item { Chip("All", shown == null) { tag = null } }; items(tags) { (t, n) -> Chip("$t  $n", t == shown) { tag = if (t == shown) null else t } } } }
        if (s.bookmarks.isEmpty()) full { Hint("No bookmarks yet. Search for a film and press Bookmark." + if (linked) "" else " To see the ones from your iPhone, open this device's Kino link here.") }
        items(marks, { "b" + it.titleId }) { b -> s.titles[b.titleId]?.let { t -> Poster(t, b.note.ifEmpty { null }) { go(t.id) } } }
        if (over.isNotEmpty()) full { Column { H2("Watched films"); LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(over, { it.id }) { t -> Poster(t, m = Modifier.width(120.dp)) { go(t.id) } } } } }
    }
}
fun LazyGridScope.full(f: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { f() }

@Composable fun Search(app: App, go: (String) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }; var kind by rememberSaveable { mutableStateOf("") }; var sort by rememberSaveable { mutableStateOf("new") }
    var list by remember { mutableStateOf<List<Title>?>(null) }; var more by remember { mutableStateOf(false) }; var pages by remember { mutableIntStateOf(1) }; var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf("") }
    val s by app.library.shelf.collectAsState(); val linked by app.linked.collectAsState()
    var tries by remember { mutableIntStateOf(0) }
    val asked by app.query.collectAsState(); LaunchedEffect(asked) { if (asked.isNotEmpty()) { q = asked; kind = ""; app.query.value = "" } }
    LaunchedEffect(q, kind, sort, tries, linked) {
        delay(if (list == null) 0 else 350); busy = true; error = ""; pages = 1
        try { val r = app.search(q.trim(), kind, sort, 0); list = r.titles; more = r.more } catch (e: HttpError) { error = e.message.orEmpty(); list = emptyList(); more = false }
        busy = false
    }
    LaunchedEffect(pages) {
        if (pages < 2) return@LaunchedEffect
        busy = true
        try { val r = app.search(q.trim(), kind, sort, (pages - 1) * 60); list = (list.orEmpty() + r.titles).distinctBy { it.id }; more = r.more } catch (e: HttpError) { error = e.message.orEmpty() }
        busy = false
    }
    LazyVerticalGrid(GridCells.Adaptive(106.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        full { H1("Search") }
        full { Field(q, { q = it }, "Lithuanian or original title", action = ImeAction.Search, done = { tries++ }) }
        full {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("" to "All", "movie" to "Films", "series" to "Series")) { (k, n) -> Chip(n, kind == k) { kind = k } }
                if (linked) items(listOf("new" to "Newest", "rating" to "Best rated", "year" to "Latest year")) { (k, n) -> Chip(n, sort == k) { sort = k } }
            }
        }
        if (error.isNotEmpty()) full { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Hint(error, Ink.bad) }; Btn("Try again") { tries++ } } }
        if (list?.isEmpty() == true && !busy && error.isEmpty()) full { Hint("Nothing found. Try fewer words or the other language.") }
        val marked = s.bookmarks.mapTo(HashSet()) { it.titleId }
        items(list.orEmpty(), { it.id }) { t -> Poster(t, tag = if (t.id in marked) "Bookmarked" else null) { go(t.id) } }
        if (busy) full { Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { CircularProgressIndicator(color = Ink.accent) } }
        else if (more) full { Btn("Show more") { pages++ } }
    }
}

@Composable fun Settings(app: App, shared: String, used: () -> Unit) {
    val login by app.login.collectAsState(); val linked by app.linked.collectAsState(); val s by app.library.shelf.collectAsState(); val note by app.syncNote.collectAsState(); val newer by Updater.latest.collectAsState(); val up by Updater.status.collectAsState()
    var edit by rememberSaveable { mutableStateOf(false) }; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    LaunchedEffect(shared) { if (shared.isNotEmpty()) edit = true }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp, 8.dp).widthIn(max = 640.dp)) {
        H1("Settings")
        H2("filmai.in")
        if (edit || login == null) SignInForm(app, shared) { edit = false; used() }
        else {
            Hint("Signed in as ${login!!.username}. " + if (login!!.addon != null || s.addon != null) "All languages and qualities can be played." else "No add-on address yet, so only the version chosen on filmai.in plays.")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Btn("Change login") { edit = true }; Btn("Sign out") { app.signOut() } }
        }
        H2("Play first")
        Hint("Used until you choose a version in a film or series.")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(s.prefs.langs.sortedBy { listOf("lt", "ltsub", "en", "ensub", "ru").indexOf(it) }) { l -> Chip(Logic.langName(l), s.prefs.langs[0] == l) { app.library.prefs(s.prefs.copy(langs = listOf(l) + s.prefs.langs.filter { it != l })); app.sync() } } }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(listOf("sd", "hd", "fhd")) { v -> Chip(Logic.qualityName(v), s.prefs.quality == v) { app.library.prefs(s.prefs.copy(quality = v)); app.sync() } } }
        H2("Bookmarks and history")
        Hint(if (!linked) "Kept on this device only. Open this device's Kino link here to share them with your iPhone." else if (note.isNotEmpty()) note else "Shared with Kino" + if (s.waiting > 0) ", ${s.waiting} changes waiting." else ".")
        H2("Version ${BuildConfig.VERSION_NAME}")
        if (up.isNotEmpty()) Hint(up)
        if (newer > BuildConfig.VERSION_CODE) Btn("Update to 1.$newer", main = true) { scope.launch(Dispatchers.IO) { Updater.install(ctx.applicationContext) } }
        else Btn("Check for updates") { scope.launch(Dispatchers.IO) { Updater.check(); Updater.status.value = if (Updater.latest.value > BuildConfig.VERSION_CODE) "" else "This is the newest version." } }
        Spacer(Modifier.height(24.dp))
    }
}
