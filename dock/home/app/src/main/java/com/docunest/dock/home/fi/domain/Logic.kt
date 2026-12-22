package com.docunest.dock.home.fi.domain

import java.text.Normalizer
import java.util.Locale

/** The rules of Kino's web app (MapPal domains/kino/domain/logic.ts), same names, same tests. Pure. */
object Logic {
    fun watchKey(titleId: String, ep: Episode?) = if (ep == null) titleId else "$titleId-${ep.s}-${ep.e}"

    fun searchKey(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun cleanTags(raw: List<String>): List<String> {
        val out = LinkedHashMap<String, String>()
        for (x in raw) {
            val t = x.trim().trimStart('#').replace(Regex("[\\s,]+"), " ").trim().take(40)
            if (t.isNotEmpty()) out.putIfAbsent(t.lowercase(), t)
        }
        return out.values.take(20)
    }
    fun hasTag(tags: List<String>, tag: String) = tags.any { it.equals(tag.trim().trimStart('#'), ignoreCase = true) }

    /** Tags with how many bookmarks have them, the most used first. */
    fun allTags(marks: Collection<Bookmark>): List<Pair<String, Int>> = marks.flatMap { it.tags }.groupBy { it.lowercase() }.map { it.value[0] to it.value.size }.sortedWith(compareBy({ -it.second }, { it.first.lowercase() }))

    private fun rank(q: String?) = listOf("sd", "hd", "fhd", "4k").indexOf(q.orEmpty().lowercase())

    /** The film is over: credits don't count. */
    fun isDone(pos: Int, dur: Int) = dur > 0 && pos.toDouble() / dur >= 0.93

    /**
     * The version closest to what was used last time (same language, then voice, then quality), else to the preferences.
     * Quality: the wanted one, else the best below it, else the lowest above.
     */
    fun pickVersion(list: List<Version>, prefs: Prefs, lang: String? = null, voice: String? = null, quality: String? = null): Version? {
        val want = quality ?: prefs.quality
        val langs = listOfNotNull(lang?.ifEmpty { null }) + prefs.langs
        return list.minWithOrNull(compareBy<Version>(
            { v -> langs.indexOf(v.lang).let { if (it < 0) langs.size else it } },
            { v -> if (!voice.isNullOrEmpty() && v.lang == lang && v.voice != voice) 1 else 0 },
            { v -> (rank(v.quality) - rank(want)).let { d -> if (d <= 0) -d else 10 + d } },
            { v -> -(v.added ?: 0) },
        ))
    }
    fun pickVersion(list: List<Version>, prefs: Prefs, last: Watch?) = pickVersion(list, prefs, last?.lang, last?.voice, last?.quality)

    fun sortEpisodes(list: List<Episode>) = list.sortedWith(compareBy({ if (it.s == 0) 1_000_000 else it.s }, { it.e })) // specials last
    fun nextEpisode(list: List<Episode>, s: Int, e: Int): Episode? = list.indexOfFirst { it.s == s && it.e == e }.let { if (it >= 0) list.getOrNull(it + 1) else null }

    /** The episode to offer first: the one in progress, else the one after the last finished, else the first. */
    fun upNext(list: List<Episode>, watched: Collection<Watch>): Episode? {
        val last = watched.filter { it.season != null }.maxByOrNull { it.updatedAt } ?: return list.firstOrNull()
        val at = list.firstOrNull { it.s == last.season && it.e == last.episode } ?: return list.firstOrNull()
        return if (last.done) nextEpisode(list, at.s, at.e) else at
    }

    /** "Continue": the newest row of each title; a finished film is over, a finished episode leads to the next one. */
    fun going(watch: Collection<Watch>) = watch.sortedByDescending { it.updatedAt }.distinctBy { it.titleId }.filter { it.season != null || !it.done }

    // ---- Words ----
    private val LANG = mapOf("lt" to "Lithuanian", "ltsub" to "Lithuanian subtitles", "en" to "English", "ensub" to "English subtitles", "ru" to "Russian", "rusub" to "Russian subtitles")
    fun langName(l: String) = LANG[l] ?: l.ifEmpty { "Unknown language" }
    fun voiceName(v: String) = mapOf("org" to "original sound", "pro" to "professional voice-over", "meg" to "amateur voice-over")[v] ?: v
    fun qualityName(q: String) = mapOf("sd" to "SD", "hd" to "HD 720p", "fhd" to "Full HD 1080p")[q] ?: q.uppercase()
    fun sizeName(b: Long?) = if (b == null) "" else if (b >= 1_000_000_000) "%.2f GB".format(Locale.US, b / 1e9) else "${b / 1_000_000} MB"
    fun versionName(v: Version) = if (v.fileId.isEmpty()) "The version chosen on filmai.in" else "${langName(v.lang)}, ${qualityName(v.quality)}"
    fun clock(s: Int) = if (s >= 3600) "${s / 3600} h ${s % 3600 / 60} min" else "${maxOf(1, s / 60)} min"
    fun code(s: Int, e: Int) = if (s != 0) "S$s E$e" else "Special $e"
}
