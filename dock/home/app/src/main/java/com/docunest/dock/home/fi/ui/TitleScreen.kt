package com.docunest.dock.home.fi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.docunest.dock.home.fi.Fi
import com.docunest.dock.home.fi.data.DlState
import com.docunest.dock.home.fi.data.Downloads
import com.docunest.dock.home.fi.data.HttpError
import com.docunest.dock.home.fi.data.Item
import com.docunest.dock.home.fi.data.Link
import com.docunest.dock.home.fi.domain.*

fun dlWord(i: Item) = when (i.state) {
    DlState.QUEUED -> "Waiting"
    DlState.RUNNING -> i.note.ifEmpty { if (i.size > 0) "${i.got * 100 / i.size} %" else "Downloading" }
    DlState.PAUSED -> "Paused"; DlState.FAILED -> "Stopped"; DlState.DONE -> "Downloaded"
}

@Composable fun TitleScreen(fi: Fi, id: String, back: () -> Unit) {
    val t = remember(id) { fi.title(id) } ?: return Hint("This title isn't known here. Search for it again.")
    val s by fi.library.shelf.collectAsState(); val dl by fi.downloads.items.collectAsState(); val login by fi.login.collectAsState()
    var d by remember(id) { mutableStateOf<Detail?>(null) }; var error by remember { mutableStateOf("") }; var tries by remember { mutableIntStateOf(0) }
    var links by remember { mutableStateOf<Map<String, Link>?>(null) }; var linkError by remember { mutableStateOf("") }
    var picked by rememberSaveable(id) { mutableStateOf<String?>(null) }; var season by remember { mutableStateOf<Int?>(null) }; var batch by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(id, tries, login) { try { error = ""; d = fi.detail(t) } catch (e: HttpError) { error = e.message.orEmpty() } }
    val mine = s.watch.filter { it.titleId == id }.sortedByDescending { it.updatedAt }; val last = mine.firstOrNull(); val mark = s.bookmarks.firstOrNull { it.titleId == id }
    val ep = d?.takeIf { t.series }?.episodes?.let { l -> l.firstOrNull { "${it.s}-${it.e}" == picked } ?: Logic.upNext(l, mine) ?: l.firstOrNull() }
    LaunchedEffect(d != null, ep?.s, ep?.e, tries, fi.hasAddon()) {
        links = null; linkError = ""
        if (d == null || (t.series && ep == null) || !fi.hasAddon()) return@LaunchedEffect
        try { links = fi.links(t, ep) } catch (e: HttpError) { linkError = e.message.orEmpty() }
    }

    val key = Logic.watchKey(id, ep); val saved = mine.firstOrNull { it.key == key }; val resume = saved?.takeIf { !it.done && it.pos > 30 }?.pos ?: 0
    val offered = (if (t.series) ep?.versions else d?.versions).orEmpty(); val own = dl.filter { it.key == key }
    val local = own.firstOrNull { it.state == DlState.DONE }
    val list = if (d != null && !fi.hasAddon()) listOf(Version("", "", "", "")) else offered
    val best = local?.version ?: Logic.pickVersion(links?.let { l -> list.filter { it.fileId in l } }?.ifEmpty { list } ?: list, s.prefs, last)
    val can = { v: Version -> own.any { it.version.fileId == v.fileId && it.state == DlState.DONE } || v.fileId.isEmpty() || links?.containsKey(v.fileId) == true }
    val start = { v: Version, pos: Int -> fi.onPlay?.invoke(Fi.Play(t, d, ep ?: local?.episode, v, pos)) }
    val fetch = { v: Version -> fi.download(listOf(Downloads.item(t, ep, v, d?.ext ?: "mp4"))) }

    // Over the list, inside the panel: a real dialog would cover the map.
    batch?.let { b -> SeasonDialog(fi, t, d!!.episodes.filter { it.s == b }, b, last) { batch = null }; return }

    val about: @Composable (Boolean) -> Unit = { side ->
        val words: @Composable () -> Unit = {
            T(t.name, size = if (side) 22.sp else 24.sp, bold = true, lines = 3)
            (d?.originalName ?: t.originalName)?.takeIf { it != t.name }?.let { T(it, size = 15.sp, color = Ink.dim, lines = 2) }
            T(listOfNotNull(t.year?.toString(), d?.minutes?.let { "$it min" }, t.rating?.let { "IMDb %.1f".format(java.util.Locale.US, it) }, d?.country).joinToString(" · "), size = 15.sp, color = Ink.dim)
            T(t.genres, size = 15.sp, color = Ink.dim, lines = 2)
        }
        val keep: @Composable () -> Unit = { Btn(if (mark != null) "Bookmarked" else "Bookmark", sel = mark != null) { fi.library.bookmark(t, if (mark != null) null else Bookmark(id)); fi.sync() } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (side) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn("Back") { back() }; keep() }; Picture(t.poster, Modifier.width(110.dp).aspectRatio(2f / 3f)); words() }
            else { Btn("Back") { back() }; Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { Picture(t.poster, Modifier.width(110.dp).aspectRatio(2f / 3f)); Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { words(); keep() } } }
            if (mark != null) Tags(mark, Logic.allTags(s.bookmarks).map { it.first }) { fi.library.bookmark(t, mark.copy(tags = it)); fi.sync() }
            if (mark?.note?.isNotEmpty() == true) Hint(mark.note)
        }
    }

    // The car's screen is wide and low: the film on the left, so Play is in view at once.
    BoxWithConstraints(Modifier.fillMaxSize()) { val side = maxWidth >= 560.dp; Row {
    if (side) Column(Modifier.width(230.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 12.dp)) { about(true) }
    LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(8.dp, 0.dp, 8.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!side) item { about(false) }
        if (error.isNotEmpty() || linkError.isNotEmpty()) item { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Hint(error.ifEmpty { linkError }, Ink.bad) }; Btn("Try again") { tries++ } } }
        else if (d == null) item { Hint("Loading…") }

        if (ep != null) item { T("${Logic.code(ep.s, ep.e)}  ${ep.name}", size = 20.sp, bold = true) }
        if (best != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ready = can(best)
                Btn(if (!ready && linkError.isEmpty()) "Getting links…" else if (resume > 0) "Continue from ${Logic.clock(resume)}" else "Play", Modifier.fillMaxWidth().widthIn(max = 480.dp), ready, main = true) { start(best, resume) }
                T(listOf(Logic.versionName(best), Logic.sizeName(best.size), if (local != null) "downloaded" else "").filter { it.isNotEmpty() }.joinToString(", "), size = 14.sp, color = Ink.dim)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (resume > 0) item { Btn("From the start", on = ready) { start(best, 0) } }
                    val busy = own.firstOrNull { it.state != DlState.DONE }
                    if (local == null) item { if (busy != null) Btn(dlWord(busy), on = busy.state == DlState.PAUSED || busy.state == DlState.FAILED) { fi.downloads.resume(busy.id); fi.startDownloads() } else Btn("Download", on = ready) { fetch(best) } }
                    item {
                        val done = saved?.done == true
                        Btn(if (done) "Mark as not watched" else "Mark as watched") { fi.library.watched(t, Watch(key, 0, saved?.dur ?: 0, !done, saved?.lang ?: last?.lang, saved?.voice ?: last?.voice, saved?.quality ?: last?.quality), removed = done); fi.sync() }
                    }
                }
            }
        } else if (d != null) item { Hint(if (t.series && ep == null) "filmai.in lists no episodes for this series yet." else "filmai.in lists no files for this one yet.") }

        if (fi.hasAddon() && offered.isNotEmpty()) {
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
    } }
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
