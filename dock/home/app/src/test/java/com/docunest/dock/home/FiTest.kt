package com.docunest.dock.home

import com.docunest.dock.home.fi.data.DlState
import com.docunest.dock.home.fi.data.Downloads
import com.docunest.dock.home.fi.data.Filmai
import com.docunest.dock.home.fi.data.HttpError
import com.docunest.dock.home.fi.data.Library
import com.docunest.dock.home.fi.data.Login
import com.docunest.dock.home.fi.domain.Bookmark
import com.docunest.dock.home.fi.domain.Episode
import com.docunest.dock.home.fi.domain.Logic
import com.docunest.dock.home.fi.domain.Prefs
import com.docunest.dock.home.fi.domain.Title
import com.docunest.dock.home.fi.domain.Version
import com.docunest.dock.home.fi.domain.Watch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FiTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun v(id: String, lang: String, voice: String, q: String) = Version(id, lang, voice, q, 1, 1)
    private val five = listOf(v("1", "en", "org", "sd"), v("2", "ltsub", "org", "sd"), v("3", "lt", "meg", "sd"), v("4", "ltsub", "org", "hd"), v("5", "lt", "meg", "hd"))
    private fun w(s: Int, e: Int, done: Boolean, at: Long) = Watch("s1-$s-$e", 9, 99, done, updatedAt = at)

    // ---- Kino's rules, same cases as its own tests ----
    @Test fun version() {
        assertEquals("5", Logic.pickVersion(five, Prefs(), null as Watch?)?.fileId)
        assertEquals("4", Logic.pickVersion(five, Prefs(listOf("ltsub"), "fhd"), null as Watch?)?.fileId)
        assertEquals("1", Logic.pickVersion(five, Prefs(), "en", "org", "hd")?.fileId)
        assertEquals("9", Logic.pickVersion(listOf(v("8", "lt", "meg", "hd"), v("9", "lt", "pro", "hd")), Prefs(), "lt", "pro", "hd")?.fileId)
        assertEquals("7", Logic.pickVersion(listOf(v("6", "ru", "pro", "fhd"), v("7", "ru", "pro", "sd")), Prefs(), null as Watch?)?.fileId)
        assertNull(Logic.pickVersion(emptyList(), Prefs(), null as Watch?))
    }

    @Test fun episodes() {
        val list = Logic.sortEpisodes(listOf(0 to 1, 2 to 1, 1 to 2, 1 to 1).map { Episode(it.first, it.second, "", emptyList()) })
        assertEquals(listOf("1.1", "1.2", "2.1", "0.1"), list.map { "${it.s}.${it.e}" })
        assertEquals(2, Logic.nextEpisode(list, 1, 2)?.s); assertNull(Logic.nextEpisode(list, 0, 1))
        assertEquals(1, Logic.upNext(list, emptyList())?.e)
        assertEquals(2, Logic.upNext(list, listOf(w(1, 1, true, 1), w(1, 2, true, 2)))?.s)
        assertEquals(1, Logic.upNext(list, listOf(w(1, 1, false, 5), w(2, 1, true, 2)))?.s)
    }

    @Test fun smallRules() {
        assertTrue(Logic.isDone(5700, 6000)); assertFalse(Logic.isDone(3000, 6000)); assertFalse(Logic.isDone(0, 0))
        assertEquals(listOf("Family", "sci fi"), Logic.cleanTags(listOf("#Family", "family ", "", "sci  fi")))
        assertTrue(Logic.hasTag(listOf("Family"), "#family"))
        assertEquals("gincai per puga", Logic.searchKey("Ginčai per  PŪGĄ!"))
        assertEquals(2, w(2, 13, false, 0).season); assertEquals("s1", w(2, 13, false, 0).titleId); assertNull(Watch("m5", 0, 0, false).season)
        assertEquals(listOf("s1-1-2", "m3"), Logic.going(listOf(w(1, 1, false, 1), w(1, 2, true, 9), Watch("m2", 1, 1, true, updatedAt = 5), Watch("m3", 1, 9, false, updatedAt = 4))).map { it.key })
    }

    // ---- filmai.in ----
    private val ok = """{"user_info":{"auth":1,"status":"Active"}}"""
    private fun login(addon: String? = "https://filmai.in/stremio/K") = Login("https://filmai.in", "a b", "p&1", addon)
    private fun why(status: Int, text: String, addon: String? = null) = assertThrows(HttpError::class.java) { Filmai(login(addon)) { _, _ -> status to text }.check() }.message!!

    @Test fun signInAsksOnlyFilmai() {
        val asked = ArrayList<String>()
        Filmai(login()) { u, _ -> asked += u; 200 to if (u.endsWith("manifest.json")) """{"resources":["stream"]}""" else ok }.check()
        assertEquals(listOf("https://filmai.in/player_api.php?username=a+b&password=p%261", "https://filmai.in/stremio/K/manifest.json"), asked)
    }

    @Test fun signInErrors() {
        assertTrue(why(200, """{"user_info":{"auth":0,"status":"Disabled","message":"x"}}""").contains("does not accept"))
        assertTrue(why(200, """{"user_info":{"auth":1,"status":"Expired"}}""").contains("Expired"))
        assertTrue(why(403, "").contains("refused")); assertTrue(why(200, "<html>").contains("unexpected"))
        assertTrue(assertThrows(HttpError::class.java) { Filmai(login()) { u, _ -> if (u.endsWith("json")) 404 to "" else 200 to ok }.check() }.message!!.contains("add-on"))
        for (m in listOf(why(403, ""), why(500, ""), why(200, "x"))) assertFalse(m.contains("p&1") || m.contains("p%261")) // never the password on the screen
    }

    @Test fun whatWasTyped() {
        val l = Filmai.parse("filmai.in/", " a ", "b", "stremio://x.test/stremio/K/manifest.json")
        assertEquals("https://filmai.in", l.server); assertEquals("a", l.username); assertEquals("https://x.test/stremio/K", l.addon)
        assertNull(Filmai.parse("", "a", "b", "").addon)
        for (bad in listOf(listOf("http://filmai.in", "a", "b", ""), listOf("", "", "b", ""), listOf("", "a", "b", "https://x.test/"))) assertThrows(HttpError::class.java) { Filmai.parse(bad[0], bad[1], bad[2], bad[3]) }
    }

    @Test fun pagesOfFilmai() {
        assertEquals("ledynmetis 2", Filmai.wanted("https://filmai.in/filmai/123-ledynmetis-2-2006-online.html?x=1"))
        for (u in listOf("https://filmai.in", "https://filmai.in/", "https://filmai.in/?pagalba")) assertEquals("", Filmai.wanted(u))
    }

    @Test fun answersOfFilmai() {
        val t = Filmai.toTitle(false, JSONObject("""{"stream_id":67993,"name":"Ginčai per pūgą (2026)","rating":"5.7","added":"1795615152"}"""))!!
        assertEquals("m67993", t.id); assertEquals("Ginčai per pūgą", t.name); assertEquals(2026, t.year); assertNull(Filmai.toTitle(false, JSONObject("""{"name":"x"}""")))
        val d = Filmai.toDetail(JSONObject("""{"info":{},"episodes":{"1":[{"id":"77","season":1,"episode_num":"2","title":"B","container_extension":"mkv","info":{"versions":[{"file_id":9,"lang":"lt","quality":"HD","size_bytes":"5"}]}},{"season":1,"episode_num":1,"info":[]}]}}"""))
        assertEquals(listOf(1, 2), d.episodes.map { it.e }); assertEquals(Version("9", "lt", "", "hd", 5, null), d.episodes[1].versions[0])
        assertEquals("https://filmai.in/series/a%20b/p%261/77.mkv", Filmai(login()).plain(Title("s1", "x"), d, d.episodes[1]))
        assertEquals(0, Filmai.toDetail(JSONObject("""{"episodes":[]}""")).episodes.size)
        val l = Filmai.toLinks(JSONObject("""{"streams":[{"url":"https://f/x?file_id=9&k=1","title":"HD\nNemokama\n⭐ 5"},{"url":"https://f/none"}]}"""))
        assertEquals("free", l["9"]?.note); assertEquals(1, l.size)
    }

    // ---- The library ----
    private val film = Title("m1", "Film")

    @Test fun offlineChangesArriveLaterWithTheirOwnTime() {
        var online = false; val sent = ArrayList<Pair<String, JSONObject>>()
        val send = { p: String, b: String? -> if (!online) throw HttpError(0, "off"); if (b != null) sent += p to JSONObject(b); 200 to """{"bookmarks":[{"titleId":"m2","tags":["x"],"note":"","createdAt":3}],"watch":[],"titles":[]}""" }
        val a = Library(tmp.root, send)
        a.bookmark(film, Bookmark("m1", listOf("kids")), now = 100); a.watched(film, Watch("m1", 50, 100, false, "lt"), now = 110); a.watched(film, Watch("m1", 60, 100, false, "lt"), now = 120)
        assertThrows(HttpError::class.java) { a.sync() }
        val b = Library(tmp.root, send) // the app was closed in between
        assertEquals(2, b.shelf.value.waiting); assertEquals(60, b.shelf.value.watch[0].pos); assertEquals("Film", b.shelf.value.titles["m1"]?.name)
        online = true; b.sync()
        assertEquals(listOf("bookmarks", "watch"), sent.map { it.first }); assertEquals(100, sent[0].second.getLong("at")); assertEquals(120, sent[1].second.getLong("updatedAt")); assertEquals(60, sent[1].second.getInt("pos"))
        assertEquals(0, b.shelf.value.waiting); assertEquals(listOf("m2"), b.shelf.value.bookmarks.map { it.titleId }) // Kino decides
    }

    @Test fun whatKinoRefusesDoesNotBlockTheRest() {
        val lib = Library(tmp.root) { p, _ -> if (p == "watch") 400 to "" else 200 to "{}" }
        lib.watched(film, Watch("m1", 1, 2, false)); lib.bookmark(film, Bookmark("m1")); lib.bookmark(film, null)
        assertEquals(2, lib.shelf.value.waiting); lib.sync(); assertEquals(0, lib.shelf.value.waiting)
        val locked = Library(tmp.newFolder()) { _, _ -> 401 to "" }; locked.bookmark(film, Bookmark("m1"))
        assertEquals(401, assertThrows(HttpError::class.java) { locked.sync() }.status); assertEquals(1, locked.shelf.value.bookmarks.size)
    }

    // ---- Downloads ----
    /** A video host: [data] at /f, which breaks off after [cut] bytes the first time; /no refuses. */
    private class Host(val data: ByteArray, var cut: Int = 0) : AutoCloseable {
        val asked = ArrayList<String>(); private val s = java.net.ServerSocket(0); val at = "http://127.0.0.1:${s.localPort}"
        init { Thread { runCatching { while (true) s.accept().use { c ->
            val lines = generateSequence { c.inputStream.line() }.takeWhile { it.isNotEmpty() }.toList(); val path = lines[0].split(' ')[1]
            val from = lines.firstOrNull { it.startsWith("Range:") }?.substringAfter('=')?.removeSuffix("-")?.toInt() ?: 0; asked += "$path $from"
            val o = c.getOutputStream()
            when (path) {
                "/go" -> o.write("HTTP/1.1 302 Found\r\nLocation: /f\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                "/no" -> o.write("HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                else -> { o.write("HTTP/1.1 ${if (from > 0) "206 P" else "200 OK"}\r\nContent-Type: video/mp4\r\nContent-Length: ${data.size - from}\r\nConnection: close\r\n\r\n".toByteArray()); val end = if (cut > 0) cut else data.size; cut = 0; o.write(data, from, end - from) }
            }
            o.flush()
        } } }.apply { isDaemon = true }.start() }
        private fun java.io.InputStream.line(): String { val b = StringBuilder(); while (true) { val c = read(); if (c < 0 || c == 10) return b.toString().trim(); b.append(c.toChar()) } }
        override fun close() = s.close()
    }
    private fun item(e: Int) = Downloads.item(Title("s1", "Show"), Episode(1, e, "Ep $e", emptyList(), "7$e"), v("$e", "lt", "org", "sd"), "mp4")

    @Test fun downloadContinuesWhereItBroke() {
        val data = ByteArray(300_000) { (it * 7).toByte() }
        Host(data, cut = 100_000).use { h ->
            val index = java.io.File(tmp.root, "d.json"); val dir = java.io.File(tmp.root, "v"); val d = Downloads(index, dir) { h.at + "/go" }
            d.add(listOf(item(1), item(1))); assertEquals(1, d.items.value.size) // the same file once
            assertTrue(d.step(1)); assertFalse(d.step(1))
            assertEquals(listOf("/go 0", "/f 0", "/go 100000", "/f 100000"), h.asked)
            val i = Downloads(index, dir) { "" }.ready("s1-1-1")!! // after a restart
            assertEquals(DlState.DONE, i.state); assertEquals(300_000L, i.size); assertTrue(i.at > 0); assertTrue(d.file(i).readBytes().contentEquals(data))
            d.delete(setOf(i.id)); assertNull(d.ready("s1-1-1")); assertEquals(0, dir.list()!!.size)
        }
    }

    @Test fun aRefusalStopsTheQueue() {
        Host(ByteArray(10)).use { h ->
            val d = Downloads(java.io.File(tmp.root, "d.json"), java.io.File(tmp.root, "v")) { h.at + "/no" }
            d.add(listOf(item(1), item(2), item(3))); while (d.step(1)) Unit
            assertEquals(1, h.asked.size); assertEquals(listOf(DlState.FAILED, DlState.PAUSED, DlState.PAUSED), d.items.value.map { it.state })
            d.resume(null); assertTrue(d.waiting()); d.pause(d.items.value[0].id); assertEquals(DlState.PAUSED, d.items.value[0].state)
        }
    }
}
