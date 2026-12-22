package com.docunest.dock.home.fi.domain

/** One file of a film or episode. [lang]: lt, ltsub, en, ensub, ru. [voice]: org, pro, meg. [quality]: sd, hd, fhd. */
data class Version(val fileId: String, val lang: String, val voice: String, val quality: String, val size: Long? = null, val added: Long? = null)

/** [streamId], [ext]: the plain Xtream file, which plays the version chosen on the website account. */
data class Episode(val s: Int, val e: Int, val name: String, val versions: List<Version>, val streamId: String = "", val ext: String = "mp4")

data class Title(
    val id: String, val name: String, val originalName: String? = null, val year: Int? = null, val rating: Double? = null,
    val genres: String = "", val plot: String = "", val poster: String = "", val added: Long? = null,
) {
    val series get() = id.startsWith("s")
    val ext get() = id.drop(1)
}

data class Detail(
    val originalName: String?, val plot: String?, val cast: String?, val director: String?, val country: String?, val minutes: Int?,
    val versions: List<Version>, val episodes: List<Episode>, val ext: String = "mp4",
)

data class Bookmark(val titleId: String, val tags: List<String> = emptyList(), val note: String = "", val addedBy: String = "me", val createdAt: Long = 0)

data class Watch(
    val key: String, val pos: Int, val dur: Int, val done: Boolean, val lang: String? = null, val voice: String? = null, val quality: String? = null, val updatedAt: Long = 0,
) {
    private val parts = key.split('-')
    val titleId get() = parts[0]
    val season get() = parts.getOrNull(1)?.toIntOrNull()
    val episode get() = parts.getOrNull(2)?.toIntOrNull()
}

/** What to play when nothing was chosen yet: languages in order, and the quality. */
data class Prefs(val langs: List<String> = listOf("lt", "ltsub", "en", "ensub", "ru"), val quality: String = "hd")
