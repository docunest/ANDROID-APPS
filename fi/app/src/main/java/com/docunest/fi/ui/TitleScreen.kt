package com.docunest.fi.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.docunest.fi.App
import com.docunest.fi.data.DlState
import com.docunest.fi.data.Downloads
import com.docunest.fi.data.HttpError
import com.docunest.fi.data.Item
import com.docunest.fi.data.Link
import com.docunest.fi.domain.*

fun App.start(ctx: android.content.Context, p: App.Play) { play = p; ctx.startActivity(Intent(ctx, PlayerActivity::class.java)) }

fun dlWord(i: Item) = when (i.state) {
    DlState.QUEUED -> "Waiting"
    DlState.RUNNING -> i.note.ifEmpty { if (i.size > 0) "${i.got * 100 / i.size} %" else "Downloading" }
    DlState.PAUSED -> "Paused"; DlState.FAILED -> "Stopped"; DlState.DONE -> "Downloaded"
}

@Composable fun TitleScreen(app: App, id: String, back: () -> Unit) {
    val t = remember(id) { app.title(id) } ?: return Hint("This title isn't known here. Search for it again.")
    val ctx = LocalContext.current; val s by app.library.shelf.collectAsState(); val dl by app.downloads.items.collectAsState(); val login by app.login.collectAsState()
    var d by remember(id) { mutableStateOf<Detail?>(null) }; var error by remember { mutableStateOf("") }; var tries by remember { mutableIntStateOf(0) }
    var links by remember { mutableStateOf<Map<String, Link>?>(null) }; var linkError by remember { mutableStateOf("") }
    var picked by rememberSaveable(id) { mutableStateOf<String?>(null) }; var season by remember { mutableStateOf<Int?>(null) }; var batch by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(id, tries, login) { try { error = ""; d = app.detail(t) } catch (e: HttpError) { error = e.message.orEmpty() } }
    val mine = s.watch.filter { it.titleId == id }.sortedByDescending { it.updatedAt }; val last = mine.firstOrNull(); val mark = s.bookmarks.firstOrNull { it.titleId == id }
    val ep = d?.takeIf { t.series }?.episodes?.let { l -> l.firstOrNull { "${it.s}-${it.e}" == picked } ?: Logic.upNext(l, mine) ?: l.firstOrNull() }
    LaunchedEffect(d != null, ep?.s, ep?.e, tries, app.hasAddon()) {
        links = null; linkError = ""
        if (d == null || (t.series && ep == null) || !app.hasAddon()) return@LaunchedEffect
        try { links = app.links(t, ep) } catch (e: HttpError) { linkError = e.message.orEmpty() }
    }

    val key = Logic.watchKey(id, ep); val saved = mine.firstOrNull { it.key == key }; val resume = saved?.takeIf { !it.done && it.pos > 30 }?.pos ?: 0
    val offered = (if (t.series) ep?.versions else d?.versions).orEmpty(); val own = dl.filter { it.key == key }
    val local = own.firstOrNull { it.state == DlState.DONE }
    val list = if (d != null && !app.hasAddon()) listOf(Version("", "", "", "")) else offered
    val best = local?.version ?: Logic.pickVersion(links?.let { l -> list.filter { it.fileId in l } }?.ifEmpty { list } ?: list, s.prefs, last)
    val can = { v: Version -> own.any { it.version.fileId == v.fileId && it.state == DlState.DONE } || v.fileId.isEmpty() || links?.containsKey(v.fileId) == true }
    val start = { v: Version, pos: Int -> app.start(ctx, App.Play(t, d, ep ?: local?.episode, v, pos)) }
    val fetch = { v: Version -> app.download(listOf(Downloads.item(t, ep, v, d?.ext ?: "mp4"))) }

    batch?.let { b -> SeasonDialog(app, t, d!!.episodes.filter { it.s == b }, b, last) { batch = null } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Btn("Back") { back() } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Picture(t.poster, Modifier.width(130.dp).aspectRatio(2f / 3f))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    T(t.name, size = 24.sp, bold = true)
                    (d?.originalName ?: t.originalName)?.takeIf { it != t.name }?.let { T(it, color = Ink.dim) }
                    T(listOfNotNull(t.year?.toString(), d?.minutes?.let { "$it min" }, t.rating?.let { "IMDb %.1f".format(java.util.Locale.US, it) }, d?.country).joinToString(" · "), size = 15.sp, color = Ink.dim)
                    T(t.genres, size = 15.sp, color = Ink.dim)
                    Btn(if (mark != null) "Bookmarked" else "Bookmark", sel = mark != null) { app.library.bookmark(t, if (mark != null) null else Bookmark(id)); app.sync() }
                }
            }
        }
        if (mark != null) item { Tags(mark, Logic.allTags(s.bookmarks).map { it.first }) { app.library.bookmark(t, mark.copy(tags = it)); app.sync() } }
        if (mark?.note?.isNotEmpty() == true) item { Hint(mark.note) }
        if (error.isNotEmpty() || linkError.isNotEmpty()) item { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Hint(error.ifEmpty { linkError }, Ink.bad) }; Btn("Try again") { tries++ } } }
        else if (d == null) item { Hint("Loading…") }

        if (ep != null) item { H2("${Logic.code(ep.s, ep.e)}  ${ep.name}") }
        if (best != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ready = can(best)
                Btn(if (!ready && linkError.isEmpty()) "Getting links…" else if (resume > 0) "Continue from ${Logic.clock(resume)}" else "Play", Modifier.fillMaxWidth().widthIn(max = 480.dp), ready, main = true) { start(best, resume) }
                T(listOf(Logic.versionName(best), Logic.sizeName(best.size), if (local != null) "downloaded" else "").filter { it.isNotEmpty() }.joinToString(", "), size = 14.sp, color = Ink.dim)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (resume > 0) item { Btn("From the start", on = ready) { start(best, 0) } }
                    val busy = own.firstOrNull { it.state != DlState.DONE }
                    if (local == null) item { if (busy != null) Btn(dlWord(busy), on = busy.state == DlState.PAUSED || busy.state == DlState.FAILED) { app.downloads.resume(busy.id); app.startDownloads() } else Btn("Download", on = ready) { fetch(best) } }
                    item {
                        val done = saved?.done == true
                        Btn(if (done) "Mark as not watched" else "Mark as watched") { app.library.watched(t, Watch(key, 0, saved?.dur ?: 0, !done, saved?.lang ?: last?.lang, saved?.voice ?: last?.voice, saved?.quality ?: last?.quality), removed = done); app.sync() }
                    }
                }
            }
        } else if (d != null) item { Hint(if (t.series && ep == null) "filmai.in lists no episodes for this series yet." else "filmai.in lists no files for this one yet.") }

        if (app.hasAddon() && offered.isNotEmpty()) {
            item { H2("All versions  ${offered.size}") }
            items(offered, { it.fileId }) { v ->
                val mineV = own.firstOrNull { it.version.fileId == v.fileId }
                Row(Modifier.fillMaxWidth().widthIn(max = 720.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).background(Ink.card, RoundedCornerShape(10.dp)).press(can(v)) { start(v, resume) }.padding(14.dp, 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            T(Logic.langName(v.lang), bold = true)
                            T(listOf(Logic.voiceName(v.voice), links?.get(v.fileId)?.note.orEmpty(), if (links != null && !can(v)) "not available to play" else "").filter { it.isNotEmpty() }.joinToString(" · "), size = 13.sp, color = Ink.dim)
                        }
                        Column(horizontalAlignment = Alignment.End) { T(Logic.qualityName(v.quality), bold = true, size = 15.sp); T(Logic.sizeName(v.size), size = 13.sp, color = Ink.dim) }
                    }
                    Btn(mineV?.let { dlWord(it) } ?: "Download", on = mineV == null && can(v)) { fetch(v) }
                }
            }
        }

        if (t.series && d?.episodes?.isNotEmpty() == true) {
            val all = d!!.episodes; val now = season ?: ep?.s ?: all[0].s
            item { H2("Episodes") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Btn(if (now == 0) "Download specials" else "Download season $now") { batch = now } }
                val seasons = all.map { it.s }.distinct(); if (seasons.size > 1) items(seasons) { n -> Chip(if (n == 0) "Specials" else "Season $n", n == now) { season = n } }
            } }
            items(all.filter { it.s == now }, { "e${it.s}-${it.e}" }) { x ->
                val k = Logic.watchKey(id, x); val w = mine.firstOrNull { it.key == k }; val f = dl.firstOrNull { it.key == k }
                Row(Modifier.fillMaxWidth().background(if (x == ep) Ink.card else Ink.bg, RoundedCornerShape(10.dp)).press { picked = "${x.s}-${x.e}" }.padding(14.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    T("${x.e}", Modifier.widthIn(min = 28.dp), color = Ink.accent, bold = true); T(x.name.ifEmpty { "Episode ${x.e}" }, Modifier.weight(1f), lines = 2)
                    T(listOfNotNull(f?.let(::dlWord), if (w?.done == true) "Watched" else if (w != null && w.dur > 0) "${Logic.clock(w.dur - w.pos)} left" else null).joinToString(" · "), size = 13.sp, color = Ink.dim)
                }
            }
        }
        (d?.plot ?: t.plot).takeIf { it.isNotEmpty() }?.let { item { T(it, Modifier.padding(top = 12.dp).widthIn(max = 720.dp)) } }
        d?.director?.let { item { Hint("Director: $it") } }; d?.cast?.let { item { Hint("Cast: $it") } }
    }
}

@Composable private fun Tags(mark: Bookmark, known: List<String>, save: (List<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }; var text by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(mark.tags) { x -> Chip("$x  ×", true) { save(mark.tags - x) } }
            items(known.filter { !Logic.hasTag(mark.tags, it) }.take(12)) { x -> Chip("+ $x", false) { save(mark.tags + x) } }
            item { Chip("New tag", false) { open = !open } }
        }
        if (open) Field(text, { text = it }, "New tag", action = ImeAction.Done, done = { if (text.isNotBlank()) save(Logic.cleanTags(mark.tags + text.split(','))); text = ""; open = false })
    }
}
