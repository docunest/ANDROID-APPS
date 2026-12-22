package com.docunest.dock.home.fi.ui

import android.net.ConnectivityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.docunest.dock.home.fi.Fi
import com.docunest.dock.home.fi.data.DlState
import com.docunest.dock.home.fi.data.Downloads
import com.docunest.dock.home.fi.data.Item
import com.docunest.dock.home.fi.domain.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything on this device: size, watched or not, when it was downloaded. */
@Composable fun DownloadsScreen(fi: Fi, go: (String) -> Unit) {
    val all by fi.downloads.items.collectAsState(); val s by fi.library.shelf.collectAsState()
    var ask by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }
    val seen = remember(s.watch) { s.watch.associateBy { it.key } }
    val busy = all.filter { it.state != DlState.DONE }; val done = all.filter { it.state == DlState.DONE }.groupBy { it.title.id }.values.sortedByDescending { l -> l.maxOf { it.at } }.flatMap { l -> l.sortedWith(compareBy({ it.s }, { it.e })) } // newest title first, episodes in order
    val over = done.filter { seen[it.key]?.done == true }; val free = remember(all.size) { fi.downloads.dir.apply { mkdirs() }.usableSpace }
    ask?.let { (text, ids) ->
        BackHandler { ask = null }
        Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            T("Delete from the car?", size = 22.sp, bold = true); T(text)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Btn("Delete", main = true) { fi.downloads.delete(ids); ask = null }; Btn("Keep") { ask = null } }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Hint((if (done.isEmpty()) "Nothing downloaded yet. Press Download on a film, or Download season on a series." else "${done.size} ${if (done.size == 1) "video" else "videos"}, ${Logic.sizeName(done.sumOf { it.size })}.") + " ${Logic.sizeName(free)} free.") }
        if (busy.isNotEmpty()) {
            item { H2("Downloading  ${busy.size}") }
            if (busy.any { it.state == DlState.PAUSED || it.state == DlState.FAILED }) item { Btn("Continue all") { fi.downloads.resume(null); fi.startDownloads() } }
            items(busy, { "q" + it.id }) { i ->
                Card(i, listOf(Logic.versionName(i.version), if (i.size > 0) "${Logic.sizeName(i.got).ifEmpty { "0 MB" }} of ${Logic.sizeName(i.size)}" else "", dlWord(i)).filter { it.isNotEmpty() }.joinToString(" · "), i.note, if (i.size > 0) i.got.toFloat() / i.size else 0f, { go(i.title.id) }) {
                    if (i.state == DlState.PAUSED || i.state == DlState.FAILED) Btn("Continue") { fi.downloads.resume(i.id); fi.startDownloads() } else Btn("Pause") { fi.downloads.pause(i.id) }
                    Btn("Cancel") { ask = "${label(i)}: what's downloaded so far is deleted." to setOf(i.id) }
                }
            }
        }
        if (done.isNotEmpty()) {
            item { H2("In the car") }
            if (over.isNotEmpty()) item { Btn("Delete watched (${over.size}, ${Logic.sizeName(over.sumOf { it.size })})") { ask = "${over.size} watched ${if (over.size == 1) "video" else "videos"}, ${Logic.sizeName(over.sumOf { it.size })}. Bookmarks and history stay." to over.mapTo(HashSet()) { it.id } } }
            items(done, { it.id }) { i ->
                val w = seen[i.key]; val state = if (w?.done == true) "Watched" else if (w != null && w.dur > 0) "${Logic.clock(w.dur - w.pos)} left" else "Not watched"
                Card(i, listOf(Logic.sizeName(i.size), state, "downloaded ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date(i.at))}").joinToString(" · "), Logic.versionName(i.version), if (w?.done == true) 1f else if (w != null && w.dur > 0) w.pos.toFloat() / w.dur else 0f, { go(i.title.id) }) {
                    Btn("Play", main = true) {
                        // The saved season list, so the next episode follows even without internet.
                        val d = fi.savedDetail(i.title.id)
                        fi.onPlay?.invoke(Fi.Play(i.title, d, d?.episodes?.firstOrNull { it.s == i.s && it.e == i.e } ?: i.episode, i.version, w?.takeIf { !it.done && it.pos > 30 }?.pos ?: 0))
                    }
                    Btn("Delete") { ask = "${label(i)}, ${Logic.sizeName(i.size)}. Bookmarks and history stay." to setOf(i.id) }
                }
            }
        }
    }
}

private fun label(i: Item) = i.title.name + if (i.s != null) ", ${Logic.code(i.s, i.e ?: 0)}" else ""

@Composable private fun Card(i: Item, line: String, small: String, part: Float, open: () -> Unit, buttons: @Composable RowScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(Ink.card, RoundedCornerShape(10.dp)).padding(12.dp)) {
    Row(Modifier.fillMaxWidth().press(f = open), Arrangement.spacedBy(12.dp)) {
        Picture(i.title.poster, Modifier.width(56.dp).aspectRatio(2f / 3f))
        Column(Modifier.weight(1f)) {
            T(label(i), bold = true, lines = 2); if (i.name.isNotEmpty()) T(i.name, size = 14.sp, lines = 1)
            T(line, size = 14.sp, color = Ink.dim); if (small.isNotEmpty()) T(small, size = 13.sp, color = if (i.state == DlState.FAILED) Ink.bad else Ink.dim)
        }
    }
    Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(4.dp).background(Ink.line)) { Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(Ink.accent)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
}

/** All episodes of a season, all ticked; one choice of language and quality, the closest one where an episode lacks it. */
@Composable fun SeasonDialog(fi: Fi, t: Title, eps: List<Episode>, season: Int, last: Watch?, close: () -> Unit) {
    val s by fi.library.shelf.collectAsState(); val have = remember { fi.downloads.items.value.mapTo(HashSet()) { it.key } }; val ctx = LocalContext.current
    val kinds = remember { eps.flatMap { it.versions }.groupBy { Triple(it.lang, it.voice, it.quality) }.entries.sortedByDescending { it.value.size }.map { it.key } }
    var like by remember { mutableStateOf(Logic.pickVersion(eps.flatMap { it.versions }, s.prefs, last)?.let { Triple(it.lang, it.voice, it.quality) }) }
    val rows = eps.map { e -> e to if (!fi.hasAddon()) Version("", "", "", "") else Logic.pickVersion(e.versions, s.prefs, like?.first, like?.second, like?.third) }
    var off by remember { mutableStateOf(eps.filter { Logic.watchKey(t.id, it) in have }.mapTo(HashSet<Int>()) { it.e } as Set<Int>) }
    val chosen = rows.filter { it.second != null && it.first.e !in off }; val total = chosen.sumOf { it.second!!.size ?: 0 }; val free = remember { fi.downloads.dir.apply { mkdirs() }.usableSpace }
    val metered = remember { ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }
    val start = { fi.download(chosen.map { (e, v) -> Downloads.item(t, e, v!!, e.ext) }); close() }

    BackHandler { close() }
    val every = { off = eps.filter { Logic.watchKey(t.id, it) in have }.mapTo(HashSet()) { it.e } }
    // Choices on the left, episodes on the right: the car's screen is low.
    Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), Arrangement.spacedBy(16.dp)) {
        Column(Modifier.width(270.dp).fillMaxHeight()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                T("${t.name}, ${if (season == 0) "specials" else "season $season"}", size = 20.sp, bold = true, lines = 2)
                if (fi.hasAddon()) for (k in kinds) Chip(listOf(Logic.langName(k.first), Logic.qualityName(k.third), Logic.voiceName(k.second)).filter { it.isNotEmpty() }.joinToString(", "), k == like) { like = k }
                T("${chosen.size} ${if (chosen.size == 1) "file" else "files"}, ${Logic.sizeName(total)}. ${Logic.sizeName(free)} free. Each file likely counts toward filmai.in's daily limit.", size = 14.sp, color = Ink.dim)
                if (metered) T("This connection counts data (mobile or hotspot).", size = 14.sp, color = Ink.accent)
                if (total > free - 200_000_000) T("Not enough free space.", size = 14.sp, color = Ink.bad)
            }
            Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Btn("Download ${chosen.size}", on = chosen.isNotEmpty() && total < free - 200_000_000, main = true) { start() }
                Btn("Cancel") { close() }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
            item { Row { Btn("All") { every() }; Spacer(Modifier.width(8.dp)); Btn("None") { off = eps.mapTo(HashSet()) { it.e } } } }
            items(rows, { it.first.e }) { (e, v) ->
                val got = Logic.watchKey(t.id, e) in have; val on = v != null && !got
                Row(Modifier.fillMaxWidth().press(on) { off = if (e.e in off) off - e.e else off + e.e }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(on && e.e !in off, null, Modifier.padding(10.dp), on)
                    Column(Modifier.weight(1f)) {
                        T("${e.e}. ${e.name.ifEmpty { "Episode ${e.e}" }}", lines = 1, color = if (on) Ink.text else Ink.dim)
                        val other = v != null && like != null && v.fileId.isNotEmpty() && Triple(v.lang, v.voice, v.quality) != like
                        if (got || v == null || other) T(if (got) "Already in Downloads" else if (v == null) "No files yet" else Logic.versionName(v), size = 13.sp, color = Ink.accent)
                    }
                    T(Logic.sizeName(v?.size), size = 14.sp, color = Ink.dim)
                }
            }
        }
    }
}
