package com.docunest.dock.home.fi.data

import com.docunest.dock.home.fi.domain.Episode
import com.docunest.dock.home.fi.domain.Logic
import com.docunest.dock.home.fi.domain.Title
import com.docunest.dock.home.fi.domain.Version
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class DlState { QUEUED, RUNNING, PAUSED, FAILED, DONE }

/** One video for offline use. [key]: the same as in the watch history. [at]: when it was finished. */
data class Item(
    val title: Title, val key: String, val s: Int?, val e: Int?, val name: String, val version: Version, val streamId: String, val ext: String,
    val state: DlState = DlState.QUEUED, val got: Long = 0, val size: Long = 0, val at: Long = 0, val note: String = "",
) {
    val id get() = "$key-${version.fileId}"
    val episode get() = if (s != null && e != null) Episode(s, e, name, listOf(version), streamId, ext) else null
}

/**
 * Videos kept on this device: a queue and a list, one file at a time (filmai.in allows three connections in all).
 * A break continues from the same byte; the link is asked for anew each time, because links expire. A refusal stops
 * the whole queue: it is nearly always the daily limit, and every further file would only be refused too.
 * [link]: the address of an item's file.
 */
class Downloads(private val index: File, val dir: File, private val link: (Item) -> String) {
    private val flow = MutableStateFlow(load())
    val items: StateFlow<List<Item>> = flow
    @Volatile private var active: HttpURLConnection? = null

    private fun load() = runCatching {
        JSONArray(index.readText()).objects().map { o ->
            val v = o.getJSONObject("version")
            Item(Json.title(o.getJSONObject("title")), o.str("key"), o.str("s").toIntOrNull(), o.str("e").toIntOrNull(), o.str("name"), Version(v.str("fileId"), v.str("lang"), v.str("voice"), v.str("quality"), v.pos("size")?.toLong()), o.str("streamId"), o.str("ext"),
                DlState.valueOf(o.str("state")).let { if (it == DlState.RUNNING) DlState.QUEUED else it }, o.optLong("got"), o.optLong("size"), o.optLong("at"), o.str("note"))
        }.filter { it.state != DlState.DONE || file(it).exists() }
    }.getOrDefault(emptyList())

    @Synchronized private fun set(l: List<Item>, save: Boolean = true) {
        flow.value = l; if (!save) return
        val a = JSONArray(l.map { i ->
            JSONObject().put("title", Json.json(i.title)).put("key", i.key).put("s", i.s).put("e", i.e).put("name", i.name).put("streamId", i.streamId).put("ext", i.ext).put("state", i.state.name).put("got", i.got).put("size", i.size).put("at", i.at).put("note", i.note)
                .put("version", JSONObject().put("fileId", i.version.fileId).put("lang", i.version.lang).put("voice", i.version.voice).put("quality", i.version.quality).put("size", i.version.size))
        })
        index.parentFile?.mkdirs(); val t = File(index.path + ".tmp"); t.writeText(a.toString()); t.renameTo(index)
    }
    @Synchronized private fun edit(id: String, save: Boolean = true, f: (Item) -> Item) = set(flow.value.map { if (it.id == id) f(it) else it }, save)
    private fun now(id: String) = flow.value.firstOrNull { it.id == id }

    fun file(i: Item) = File(dir, "${i.id}.${i.ext}")
    private fun part(i: Item) = File(dir, "${i.id}.part")

    /** A finished download of this film or episode; [like] first, if there are several versions. */
    fun ready(key: String, like: Version? = null) = flow.value.filter { it.key == key && it.state == DlState.DONE && file(it).exists() }.let { l -> l.firstOrNull { it.version.fileId == like?.fileId } ?: l.firstOrNull() }

    @Synchronized fun add(l: List<Item>) = set((flow.value + l).distinctBy { it.id })
    @Synchronized fun pause(id: String) { edit(id) { if (it.state == DlState.DONE) it else it.copy(state = DlState.PAUSED, note = "") }; cut() }
    @Synchronized fun resume(id: String?) = set(flow.value.map { if ((id == null || it.id == id) && (it.state == DlState.PAUSED || it.state == DlState.FAILED)) it.copy(state = DlState.QUEUED, note = "") else it })
    @Synchronized fun delete(ids: Set<String>) {
        val gone = flow.value.filter { it.id in ids }; set(flow.value.filter { it.id !in ids }); cut()
        gone.forEach { file(it).delete(); part(it).delete() }
    }
    /** Ends the running transfer if its item isn't wanted any more. */
    private fun cut() { if (flow.value.none { it.state == DlState.RUNNING }) active?.let { c -> Thread { runCatching { c.disconnect() } }.start() } }

    fun waiting() = flow.value.any { it.state == DlState.QUEUED || it.state == DlState.RUNNING }

    /** Downloads the next one. False = nothing left to do. Blocking. [rest]: how long to wait after a lost connection. */
    fun step(rest: Long = 20_000): Boolean {
        val i = synchronized(this) { flow.value.firstOrNull { it.state == DlState.QUEUED }?.also { q -> edit(q.id) { it.copy(state = DlState.RUNNING, note = "") } } } ?: return false
        var lost = 0; var had = -1L
        while (now(i.id)?.state == DlState.RUNNING) {
            try {
                fetch(i)
                val f = file(i); if (now(i.id)?.state != DlState.RUNNING) { part(i).takeIf { now(i.id) == null }?.delete(); return true }
                part(i).renameTo(f)
                edit(i.id) { it.copy(state = DlState.DONE, got = f.length(), size = f.length(), at = System.currentTimeMillis(), note = "") }
            } catch (e: HttpError) {
                if (e.status == 0) { if (!again(i, had, ++lost, rest)) return true; if (part(i).length() > had) { lost = 0; had = part(i).length() } }
                else synchronized(this) {
                    set(flow.value.map { if (it.id == i.id && it.state == DlState.RUNNING) it.copy(state = DlState.FAILED, note = e.message.orEmpty()) else if (e.status in REFUSED && it.state == DlState.QUEUED) it.copy(state = DlState.PAUSED, note = "Stopped, because filmai.in refused another file.") else it })
                }
            } catch (e: IOException) { // the connection broke, or it was paused
                if (now(i.id)?.state == DlState.RUNNING) { if (part(i).length() > had) { lost = 0; had = part(i).length() }; if (!again(i, had, ++lost, rest)) return true }
            }
        }
        if (now(i.id) == null) part(i).delete()
        return true
    }

    private fun again(i: Item, had: Long, lost: Int, rest: Long): Boolean {
        if (lost > 30) { edit(i.id) { it.copy(state = DlState.FAILED, note = "No internet for too long. It continues where it stopped.") }; return false }
        edit(i.id, save = false) { it.copy(note = "Waiting for the internet…") }
        Thread.sleep(rest); return true
    }

    private fun fetch(i: Item) {
        dir.mkdirs(); val p = part(i); var from = p.length()
        val c = open(link(i), from); active = c
        try {
            val s = c.responseCode
            if (s == 416 && from > 0) { p.delete(); throw IOException("range") }
            if (s in REFUSED) throw HttpError(s, "filmai.in refused this file ($s). The daily limit may be used up: continue tomorrow.")
            if (s != 200 && s != 206) throw HttpError(if (s >= 500) 0 else s, "filmai.in answered with an error ($s).")
            if (c.contentType.orEmpty().let { it.startsWith("text/") || it.contains("json") }) throw HttpError(502, "filmai.in sent a message instead of the video.")
            if (s == 200) from = 0 // the server started over
            val left = c.contentLengthLong; val total = if (left > 0) from + left else 0
            if (left > 0 && dir.usableSpace < left + 200_000_000) throw HttpError(507, "Not enough free space: this needs ${Logic.sizeName(left)}.")
            edit(i.id) { it.copy(size = total, got = from, note = "") }
            var got = from; var told = 0L
            c.inputStream.use { inp -> FileOutputStream(p, from > 0).use { out ->
                val b = ByteArray(128 * 1024)
                while (true) {
                    if (now(i.id)?.state != DlState.RUNNING) return
                    val n = inp.read(b); if (n < 0) break
                    out.write(b, 0, n); got += n
                    if (System.nanoTime() - told > 700_000_000) { told = System.nanoTime(); edit(i.id, save = false) { it.copy(got = got) } }
                }
            } }
            if (total > 0 && got < total) throw IOException("cut off")
        } finally { active = null; c.disconnect() }
    }

    /** Follows redirects itself: Java stops at one from https to http. No made-up player name in the request. */
    private fun open(url: String, from: Long): HttpURLConnection {
        var u = URL(url)
        repeat(6) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 40_000; c.instanceFollowRedirects = false
            c.setRequestProperty("Accept-Encoding", "identity"); if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            if (c.responseCode !in 301..308) return c
            u = URL(u, c.getHeaderField("Location") ?: throw IOException("no address")); c.disconnect()
        }
        throw IOException("too many redirects")
    }

    companion object {
        private val REFUSED = setOf(401, 402, 403, 429)
        fun item(t: Title, ep: Episode?, v: Version, ext: String) = Item(t, Logic.watchKey(t.id, ep), ep?.s, ep?.e, ep?.name.orEmpty(), v, ep?.streamId.orEmpty(), if (ep != null) ep.ext else ext, size = v.size ?: 0)
    }
}
