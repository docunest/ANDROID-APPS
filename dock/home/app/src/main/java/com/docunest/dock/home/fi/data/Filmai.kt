package com.docunest.dock.home.fi.data

import com.docunest.dock.home.fi.domain.Detail
import com.docunest.dock.home.fi.domain.Episode
import com.docunest.dock.home.fi.domain.Logic
import com.docunest.dock.home.fi.domain.Title
import com.docunest.dock.home.fi.domain.Version
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder

/** [addon]: https://filmai.in/stremio/<key>, without /manifest.json; null = only the account's own version can play. */
data class Login(val server: String, val username: String, val password: String, val addon: String?)

/** A direct link and the add-on's own words about it (free, opened before). */
data class Link(val url: String, val note: String)

/**
 * filmai.in, straight from this device: sign-in, search, versions and links. Never through our server, whose address
 * filmai.in blocks. Lists are free; only opening a video file counts toward the daily limit.
 */
class Filmai(private val login: Login, private val http: (String, Int) -> Pair<Int, String> = { u, ms -> Http.call(u, ms = ms) }) {

    private fun get(url: String, ms: Int = 25_000): String {
        val (status, text) = try { http(url, ms) } catch (e: HttpError) { throw HttpError(0, "filmai.in did not answer. Check the internet connection.") }
        when {
            status in 200..299 -> return text
            status == 401 || status == 403 -> throw HttpError(status, "filmai.in refused the request ($status).")
            status == 429 -> throw HttpError(status, "filmai.in says too many requests. Wait 10 minutes.")
            else -> throw HttpError(status, "filmai.in answered with an error ($status).")
        }
    }
    private fun obj(s: String) = runCatching { JSONObject(s) }.getOrElse { throw HttpError(502, "filmai.in sent something unexpected.") }
    private fun arr(s: String) = runCatching { JSONArray(s) }.getOrElse { throw HttpError(502, "filmai.in sent no list.") }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun api(vararg p: Pair<String, String>, ms: Int = 25_000) =
        get("${login.server}/player_api.php?" + (listOf("username" to login.username, "password" to login.password) + p).joinToString("&") { "${it.first}=${enc(it.second)}" }, ms)

    /** Both parts of the login, so a typo shows up at once. */
    fun check() {
        val user = obj(api()).optJSONObject("user_info")
        if (user.str("auth") != "1") throw HttpError(401, "filmai.in does not accept this username and password.")
        val state = user.str("status")
        if (state.isNotEmpty() && !state.equals("Active", true)) throw HttpError(401, "filmai.in says this account is: $state.")
        if (login.addon != null && runCatching { obj(get("${login.addon}/manifest.json", 15_000)) }.getOrNull()?.has("resources") != true)
            throw HttpError(400, "The username and password are right, but the add-on address is not. Leave it empty or correct it.")
    }

    /** filmai.in's own search; it knows original titles too. */
    fun search(q: String): List<Title> = arr(api("action" to "search", "query" to q, ms = 12_000)).objects().take(60).mapNotNull { toTitle(it.str("series_id").isNotEmpty(), it) }

    fun newest(series: Boolean, offset: Int, limit: Int): List<Title> =
        arr(api("action" to if (series) "get_series" else "get_vod_streams", "limit" to "$limit", "offset" to "$offset")).objects().take(limit).mapNotNull { toTitle(series, it) }

    /** The answer as text, to keep for offline; [toDetail] reads it. */
    fun detailText(t: Title): String = (if (t.series) api("action" to "get_series_info", "series_id" to t.ext) else api("action" to "get_vod_info", "vod_id" to t.ext)).also { obj(it) }

    /** Links by file id. */
    fun links(titleId: String, ep: Episode?): Map<String, Link> {
        val id = "id-${titleId.drop(1)}"
        return toLinks(obj(get("${login.addon ?: return emptyMap()}/stream/" + (if (ep == null) "movie/$id" else "series/$id-${ep.s}-${ep.e}") + ".json", 15_000)))
    }

    /** Without the add-on: the plain file, in whatever version is chosen on the website. */
    fun plain(t: Title, d: Detail, ep: Episode?): String {
        val who = "${enc(login.username).replace("+", "%20")}/${enc(login.password).replace("+", "%20")}"
        return if (ep == null) "${login.server}/movie/$who/${t.ext}.${d.ext}" else "${login.server}/series/$who/${ep.streamId}.${ep.ext}"
    }

    companion object {
        /** What was typed or shared → a login, or an error for the screen. */
        fun parse(server: String, username: String, password: String, addon: String): Login {
            val s = server.trim().ifEmpty { "filmai.in" }.let { if (it.contains("://")) it else "https://$it" }
            val u = runCatching { URL(s) }.getOrNull()?.takeIf { it.host.isNotEmpty() } ?: throw HttpError(400, "Check the server address.")
            if (u.protocol != "https" && u.host != "10.0.2.2" && u.host != "127.0.0.1") throw HttpError(400, "The server address must start with https, or the password could be read on the way.")
            if (username.isBlank() || password.isBlank()) throw HttpError(400, "Enter the username and password.")
            return Login("${u.protocol}://${u.host}${if (u.port > 0) ":${u.port}" else ""}", username.trim(), password.trim(), addon(addon))
        }

        fun addon(text: String): String? {
            val a = text.trim().replaceFirst(Regex("^stremio:", RegexOption.IGNORE_CASE), "https:"); if (a.isEmpty()) return null
            val u = runCatching { URL(a) }.getOrNull()
            if (u == null || (u.protocol != "https" && u.host != "10.0.2.2" && u.host != "127.0.0.1") || !u.path.endsWith("/manifest.json")) throw HttpError(400, "The add-on address must start with https and end with /manifest.json.")
            return a.substringBefore('?').removeSuffix("/manifest.json")
        }

        /** What to search for, from a filmai.in page's address ("/filmai/123-ledynmetis-2-online.html" → "ledynmetis 2"); "" = nothing in it. */
        fun wanted(url: String): String = url.substringBefore('?').substringBefore('#').removePrefix("https://").substringAfter('/', "").trimEnd('/').substringAfterLast('/').removeSuffix(".html").replace(Regex("^\\d+-"), "")
            .split('-', '_', '+').filter { w -> w.isNotEmpty() && w.lowercase() !in setOf("online", "internetu", "lietuviskai", "nemokamai", "lt", "hd") && !Regex("(19|20)\\d\\d").matches(w) }.joinToString(" ")

        fun toTitle(series: Boolean, x: JSONObject): Title? {
            val ext = x.str(if (series) "series_id" else "stream_id"); if (!Regex("\\d{1,10}").matches(ext)) return null
            val raw = x.str("name"); val year = x.str("year").take(4).toIntOrNull()?.takeIf { it > 0 } ?: Regex("\\((\\d{4})\\)\\s*$").find(raw)?.groupValues?.get(1)?.toInt()
            return Title((if (series) "s" else "m") + ext, raw.replace(Regex("\\s*\\(\\d{4}\\)\\s*$"), "").ifEmpty { raw }.ifEmpty { "?" }, null, year, x.pos("rating"), x.str("genre"), x.str("plot"), x.str(if (series) "cover" else "stream_icon"), x.pos(if (series) "last_modified" else "added")?.toLong())
        }

        fun toVersions(a: JSONArray?): List<Version> = a.objects().mapNotNull { x ->
            x.str("file_id").takeIf { Regex("\\d+").matches(it) }?.let { Version(it, x.str("lang"), x.str("voice"), x.str("quality").lowercase(), x.pos("size_bytes")?.toLong(), x.pos("added")?.toLong()) }
        }

        fun toDetail(j: JSONObject): Detail {
            val i = j.optJSONObject("info"); val m = j.optJSONObject("movie_data")
            // Seasons come as {"1":[…]}, as [[…]] or as one flat list.
            val flat = ArrayList<JSONObject>()
            fun take(v: Any?) { when (v) { is JSONArray -> for (n in 0 until v.length()) take(v.opt(n)); is JSONObject -> if (v.has("episode_num")) flat += v else v.keys().forEach { take(v.opt(it)) } } }
            take(j.opt("episodes"))
            return Detail(
                i.str("o_name").ifEmpty { null }, i.str("plot").ifEmpty { null }, i.str("cast").ifEmpty { null }, i.str("director").ifEmpty { null }, i.str("country").ifEmpty { null },
                i.pos("duration_secs")?.let { Math.round(it / 60).toInt() } ?: i.pos("episode_run_time")?.toInt(),
                toVersions(m?.optJSONArray("versions") ?: i?.optJSONArray("versions")),
                Logic.sortEpisodes(flat.mapNotNull { x ->
                    val s = x.str("season").toIntOrNull(); val e = x.str("episode_num").toIntOrNull()
                    if (s == null || e == null) null else Episode(s, e, x.str("title"), toVersions(x.optJSONObject("info")?.optJSONArray("versions")), x.str("id"), x.str("container_extension").ifEmpty { "mp4" })
                }),
                m.str("container_extension").ifEmpty { "mp4" },
            )
        }

        fun toLinks(j: JSONObject): Map<String, Link> {
            val out = LinkedHashMap<String, Link>()
            for (x in j.optJSONArray("streams").objects()) {
                val url = x.str("url"); val file = Regex("[?&]file_id=(\\d+)").find(url)?.groupValues?.get(1) ?: continue
                if (!Regex("^https?://.*").matches(url)) continue
                val note = x.str("title").split('\n').drop(1).filter { "⭐" !in it }.map { it.replace(Regex("[^\\p{L}\\p{N}\\s.,/-]"), "").trim() }
                    .map { mapOf("nemokama" to "free", "matyta" to "opened before")[it.lowercase()] ?: it }.filter { it.isNotEmpty() }.joinToString(", ")
                out[file] = Link(url, note)
            }
            return out
        }
    }
}
