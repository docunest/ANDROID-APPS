package com.docunest.dock.home.fi

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import com.docunest.dock.home.BuildConfig
import com.docunest.dock.home.fi.data.Downloads
import com.docunest.dock.home.fi.data.Filmai
import com.docunest.dock.home.fi.data.Http
import com.docunest.dock.home.fi.data.HttpError
import com.docunest.dock.home.fi.data.Item
import com.docunest.dock.home.fi.data.Json
import com.docunest.dock.home.fi.data.Library
import com.docunest.dock.home.fi.data.Link
import com.docunest.dock.home.fi.data.Login
import com.docunest.dock.home.fi.data.Vault
import com.docunest.dock.home.fi.data.objects
import com.docunest.dock.home.fi.domain.Detail
import com.docunest.dock.home.fi.domain.Episode
import com.docunest.dock.home.fi.domain.Title
import com.docunest.dock.home.fi.domain.Version
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Everything the screens share. filmai.in is asked from here directly; our server (Kino) only keeps bookmarks, history and the film index. */
class Fi private constructor(app: Context) : ContextWrapper(app) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir = File(filesDir, "fi").apply { mkdirs() }
    private val vault by lazy { Vault(this) }
    val login by lazy { MutableStateFlow(vault.login) }
    val linked by lazy { MutableStateFlow(vault.token != null) }
    /** Why bookmarks and history aren't in step with Kino; "" = they are. */
    val syncNote = MutableStateFlow("")


    val library by lazy { Library(File(dir, "library")) { path, body -> Http.call("${BuildConfig.KINO_URL}/api/kino/$path", body, vault.token) } }
    val downloads by lazy { Downloads(File(dir, "downloads.json"), File(getExternalFilesDir(null) ?: filesDir, "films")) { url(it) } }

    /** Titles met in this session, so a page can open before its details arrive. */
    val seen = ConcurrentHashMap<String, Title>()
    fun title(id: String): Title? = seen[id] ?: library.shelf.value.titles[id] ?: downloads.items.value.firstOrNull { it.title.id == id }?.title

    /** What a link asked Search for. */
    val query = MutableStateFlow("")

    /** Opens the player ([com.docunest.dock.home.fi.ui.FiView] is on screen). */
    var onPlay: ((Play) -> Unit)? = null
    class Play(val title: Title, val detail: Detail?, val episode: Episode?, val version: Version, val pos: Int)

    fun filmai(): Filmai = login.value?.let { l -> Filmai(if (l.addon != null) l else l.copy(addon = library.shelf.value.addon)) } ?: throw HttpError(401, "Sign in to filmai.in first.")
    fun hasAddon() = login.value?.addon != null || library.shelf.value.addon != null

    /** Asks filmai.in itself, then remembers. */
    suspend fun signIn(l: Login) = withContext(Dispatchers.IO) { Filmai(l).check(); vault.login = l; login.value = l }
    fun signOut() { vault.login = null; login.value = null }

    fun link(token: String) { vault.token = token; linked.value = true; sync() }

    fun sync() {
        if (!linked.value) return
        scope.launch(Dispatchers.IO) { syncNote.value = try { library.sync(); "" } catch (e: HttpError) { e.message.orEmpty() } catch (e: Exception) { "Kino: ${e.javaClass.simpleName}" } }
    }

    /** While playing: only sends, so the other devices know. Failures wait for the next time. */
    fun push() { if (linked.value) scope.launch(Dispatchers.IO) { runCatching { library.push() } } }

    /** Films and series with all versions; without internet, the copy from last time. */
    suspend fun detail(t: Title): Detail = withContext(Dispatchers.IO) {
        val copy = File(File(dir, "detail").apply { mkdirs() }, "${t.id}.json")
        try {
            filmai().detailText(t).also { copy.writeText(it) }.let { Filmai.toDetail(JSONObject(it)) }
        } catch (e: HttpError) { if (copy.exists()) Filmai.toDetail(JSONObject(copy.readText())) else throw e }
    }
    suspend fun links(t: Title, ep: Episode?): Map<String, Link> = withContext(Dispatchers.IO) { filmai().links(t.id, ep) }

    /** Blocking. */
    private fun url(i: Item): String = filmai().let { f ->
        if (i.version.fileId.isEmpty()) f.plain(i.title, Detail(null, null, null, null, null, null, emptyList(), emptyList(), i.ext), i.episode)
        else f.links(i.title.id, i.episode)[i.version.fileId]?.url ?: throw HttpError(404, "filmai.in no longer has this version.")
    }

    class Found(val titles: List<Title>, val more: Boolean)
    /** Kino's index (Lithuanian titles, sorting) together with filmai.in's own search (original titles); one of them is enough. */
    suspend fun search(q: String, kind: String, sort: String, offset: Int): Found = withContext(Dispatchers.IO) {
        var error: HttpError? = null; val out = LinkedHashMap<String, Title>(); var more = false
        if (linked.value) try {
            val (s, text) = Http.call("${BuildConfig.KINO_URL}/api/kino/titles?q=${URLEncoder.encode(q, "UTF-8")}&kind=$kind&sort=$sort&offset=$offset&limit=60", bearer = vault.token)
            if (s != 200) throw HttpError(s, "Kino answered with an error ($s).")
            val j = JSONObject(text); val l = j.optJSONArray("titles").objects().map(Json::title); l.forEach { out[it.id] = it }; more = offset + l.size < j.optInt("total")
        } catch (e: HttpError) { error = e }
        if (offset == 0 || !linked.value || error != null) try {
            if (q.length >= 3) { if (offset == 0) filmai().search(q).filter { kind.isEmpty() || it.series == (kind == "series") }.forEach { out.putIfAbsent(it.id, it) } }
            else if (q.isEmpty() && out.isEmpty()) {
                val l = (if (kind != "series") filmai().newest(false, offset, 60) else emptyList()) + (if (kind != "movie") filmai().newest(true, offset, 60) else emptyList())
                l.sortedByDescending { it.added ?: 0 }.forEach { out[it.id] = it }; more = l.isNotEmpty()
            }
        } catch (e: HttpError) { if (out.isEmpty()) throw e }
        if (out.isEmpty() && error != null) throw error
        out.values.forEach { seen[it.id] = it }
        Found(out.values.toList(), more)
    }

    /** The saved details, for playing a download without internet. */
    fun savedDetail(id: String): Detail? = runCatching { Filmai.toDetail(JSONObject(File(dir, "detail/$id.json").readText())) }.getOrNull()

    fun download(l: List<Item>) { downloads.add(l); startDownloads() }
    fun startDownloads() { if (downloads.waiting()) startForegroundService(Intent(this, DownloadService::class.java)) }

    init {
        // The internet is back: send what waited.
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { sync() }
        })
    }

    companion object {
        @SuppressLint("StaticFieldLeak") private var one: Fi? = null // the application's context
        @Synchronized fun of(c: Context): Fi = one ?: Fi(c.applicationContext).also { one = it }
    }
}
