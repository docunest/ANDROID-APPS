package com.docunest.dock.home.fi.data

import com.docunest.dock.home.fi.domain.Bookmark
import com.docunest.dock.home.fi.domain.Prefs
import com.docunest.dock.home.fi.domain.Title
import com.docunest.dock.home.fi.domain.Watch
import org.json.JSONArray
import org.json.JSONObject

/** Text of a value that may be a number, null or missing. */
fun JSONObject?.str(k: String): String = this?.opt(k).let { if (it == null || it == JSONObject.NULL || it is JSONObject || it is JSONArray) "" else it.toString().trim() }
fun JSONObject?.pos(k: String): Double? = str(k).toDoubleOrNull()?.takeIf { it > 0 }
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }

/** Kino's own formats (backend and the copy on disk). */
object Json {
    fun title(o: JSONObject) = Title(o.str("id"), o.str("name"), o.str("originalName").ifEmpty { null }, o.pos("year")?.toInt(), o.pos("rating"), o.str("genres"), o.str("plot"), o.str("poster"), o.pos("added")?.toLong())
    fun json(t: Title): JSONObject = JSONObject().put("id", t.id).put("name", t.name).put("originalName", t.originalName).put("year", t.year).put("rating", t.rating).put("genres", t.genres).put("plot", t.plot).put("poster", t.poster).put("added", t.added)

    fun bookmark(o: JSONObject) = Bookmark(o.str("titleId"), o.optJSONArray("tags").strings(), o.str("note"), o.str("addedBy").ifEmpty { "me" }, o.optLong("createdAt", o.optLong("at")))
    fun json(b: Bookmark): JSONObject = JSONObject().put("titleId", b.titleId).put("tags", JSONArray(b.tags)).put("note", b.note).put("addedBy", b.addedBy).put("createdAt", b.createdAt)

    fun watch(o: JSONObject) = Watch(o.str("key"), o.optInt("pos"), o.optInt("dur"), o.optBoolean("done"), o.str("lang").ifEmpty { null }, o.str("voice").ifEmpty { null }, o.str("quality").ifEmpty { null }, o.optLong("updatedAt"))
    fun json(w: Watch): JSONObject = JSONObject().put("key", w.key).put("pos", w.pos).put("dur", w.dur).put("done", w.done).put("lang", w.lang).put("voice", w.voice).put("quality", w.quality).put("updatedAt", w.updatedAt)

    fun prefs(o: JSONObject?) = Prefs().let { d -> Prefs(o?.optJSONArray("langs").strings().ifEmpty { d.langs }, o.str("quality").ifEmpty { d.quality }) }
    fun json(p: Prefs): JSONObject = JSONObject().put("langs", JSONArray(p.langs)).put("quality", p.quality)
}
