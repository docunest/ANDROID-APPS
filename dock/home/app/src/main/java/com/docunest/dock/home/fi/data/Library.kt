package com.docunest.dock.home.fi.data

import com.docunest.dock.home.fi.domain.Bookmark
import com.docunest.dock.home.fi.domain.Prefs
import com.docunest.dock.home.fi.domain.Title
import com.docunest.dock.home.fi.domain.Watch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Shelf(val bookmarks: List<Bookmark> = emptyList(), val watch: List<Watch> = emptyList(), val titles: Map<String, Title> = emptyMap(), val prefs: Prefs = Prefs(), val addon: String? = null, val syncedAt: Long = 0, val waiting: Int = 0)

/**
 * Bookmarks, history and preferences: a copy on disk, so everything works offline and even without the Kino link.
 * Changes wait in the outbox (newest per title, with their own time) until Kino has them; there the last write wins.
 * [send] = one request to /api/kino/<path>: status and text.
 */
class Library(private val dir: File, private val send: (path: String, body: String?) -> Pair<Int, String>) {
    private class Change(val path: String, val key: String, val body: JSONObject)

    private val out = ArrayList<Change>()
    private val flow = MutableStateFlow(Shelf())
    val shelf: StateFlow<Shelf> = flow
    private val syncing = Any()

    init {
        dir.mkdirs()
        runCatching { JSONArray(File(dir, "outbox.json").readText()).objects().forEach { out += Change(it.str("path"), it.str("key"), it.getJSONObject("body")) } }
        runCatching { flow.value = read(JSONObject(File(dir, "shelf.json").readText())).copy(waiting = out.size) }
    }

    private fun read(j: JSONObject) = Shelf(
        j.optJSONArray("bookmarks").objects().map(Json::bookmark), j.optJSONArray("watch").objects().map(Json::watch).sortedByDescending { it.updatedAt },
        j.optJSONArray("titles").objects().map(Json::title).associateBy { it.id }, Json.prefs(j.optJSONObject("prefs")), j.str("addon").ifEmpty { null }, j.optLong("syncedAt"),
    )

    private fun write(name: String, text: String) { val t = File(dir, "$name.tmp"); t.writeText(text); t.renameTo(File(dir, name)) }
    private fun save(s: Shelf) {
        write("outbox.json", JSONArray(out.map { JSONObject().put("path", it.path).put("key", it.key).put("body", it.body) }).toString())
        write("shelf.json", JSONObject().put("bookmarks", JSONArray(s.bookmarks.map(Json::json))).put("watch", JSONArray(s.watch.map(Json::json))).put("titles", JSONArray(s.titles.values.map(Json::json)))
            .put("prefs", Json.json(s.prefs)).put("addon", s.addon).put("syncedAt", s.syncedAt).toString())
        flow.value = s.copy(waiting = out.size)
    }

    @Synchronized private fun change(path: String, key: String, body: JSONObject, f: (Shelf) -> Shelf) {
        out.removeAll { it.path == path && it.key == key }; out += Change(path, key, body); save(f(flow.value))
    }

    /** [mark] null = removed. */
    fun bookmark(t: Title, mark: Bookmark?, now: Long = System.currentTimeMillis()) {
        val body = JSONObject().put("titleId", t.id).put("at", now).put("removed", mark == null)
        if (mark != null) body.put("tags", JSONArray(mark.tags)).put("note", mark.note)
        change("bookmarks", t.id, body) { s ->
            val old = s.bookmarks.firstOrNull { it.titleId == t.id }; val rest = s.bookmarks.filter { it.titleId != t.id }
            s.copy(bookmarks = if (mark == null) rest else listOf(mark.copy(createdAt = old?.createdAt ?: now)) + rest, titles = s.titles + (t.id to t))
        }
    }

    fun watched(t: Title, w: Watch, removed: Boolean = false, now: Long = System.currentTimeMillis()) {
        val row = w.copy(updatedAt = now)
        change("watch", w.key, Json.json(row).put("removed", removed)) { s ->
            val rest = s.watch.filter { it.key != w.key }
            s.copy(watch = if (removed) rest else listOf(row) + rest, titles = s.titles + (t.id to t))
        }
    }

    fun prefs(p: Prefs) = change("prefs", "", Json.json(p)) { it.copy(prefs = p) }

    /** Sends what waits. Blocking. Throws [HttpError]. */
    fun push() = synchronized(syncing) {
        while (true) {
            val c = synchronized(this) { out.firstOrNull() } ?: break
            val (status, _) = send(c.path, c.body.toString())
            if (status !in 200..299 && status != 400) throw error(status) // 400: Kino will never take it, so don't get stuck on it
            synchronized(this) { out.removeAll { it === c }; flow.value = flow.value.copy(waiting = out.size) }
        }
        Unit
    }

    /** [push], then takes over Kino's state with anything still waiting on top. */
    fun sync() = synchronized(syncing) {
        push()
        val (status, text) = send("state", null)
        if (status !in 200..299) throw error(status)
        val s = runCatching { read(JSONObject(text)) }.getOrElse { throw HttpError(502, "Kino sent something unexpected.") }
        synchronized(this) { save(pending(s).copy(syncedAt = System.currentTimeMillis())) }
    }
    private fun error(status: Int) = HttpError(status, if (status == 401) "The Kino link of this device no longer works." else "Kino answered with an error ($status).")

    private fun pending(s: Shelf): Shelf {
        var b = s.bookmarks; var w = s.watch; var p = s.prefs; var t = s.titles
        for (c in out) when (c.path) {
            "bookmarks" -> { b = b.filter { it.titleId != c.key }; if (!c.body.optBoolean("removed")) b = listOf(Json.bookmark(c.body)) + b }
            "watch" -> { w = w.filter { it.key != c.key }; if (!c.body.optBoolean("removed")) w = listOf(Json.watch(c.body)) + w }
            "prefs" -> p = Json.prefs(c.body)
        }
        // Titles only this device knows so far stay, or their posters would vanish.
        for (id in b.map { it.titleId } + w.map { it.titleId }) if (id !in t) flow.value.titles[id]?.let { t = t + (id to it) }
        return s.copy(bookmarks = b, watch = w, prefs = p, titles = t)
    }
}
