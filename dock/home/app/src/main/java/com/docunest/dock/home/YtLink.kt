package com.docunest.dock.home

/** What to play from a YouTube address: every form of a video's link, or a playlist's own page. Pure: tested. */
data class YtLink(val id: String?, val list: String?, val startS: Int) {
    val watch: String get() = "https://m.youtube.com/" + (if (id != null) "watch?v=$id" else "playlist?list=$list") + (if (id != null && list != null) "&list=$list" else "")

    companion object {
        private val ID = Regex("[\\w-]{11}"); private val LIST = Regex("[\\w-]{10,80}")

        /** null = not YouTube, or a page to look around in (home, search, a channel). */
        fun parse(url: String?): YtLink? {
            val m = Regex("^https?://([^/?#:]+)(?::\\d+)?(/[^?#]*)?(?:\\?([^#]*))?").find(url?.trim().orEmpty()) ?: return null
            val host = m.groupValues[1].lowercase(); val path = m.groupValues[2].trim('/').split('/')
            val q = m.groupValues[3].split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val id = when {
                host == "youtu.be" -> path[0]
                host != "youtube.com" && !host.endsWith(".youtube.com") && host != "www.youtube-nocookie.com" -> return null
                path[0] == "watch" -> q["v"]
                path[0] in setOf("shorts", "live", "embed", "v") -> path.getOrNull(1)
                path[0] == "playlist" -> null
                else -> return null
            }?.takeIf { ID.matches(it) }
            val list = q["list"]?.takeIf { LIST.matches(it) }
            return if (id == null && list == null) null else YtLink(id, list, seconds(q["t"] ?: q["start"]))
        }

        /** "90", "90s", "1h2m3s". */
        fun seconds(t: String?): Int {
            if (t.isNullOrEmpty()) return 0
            t.toIntOrNull()?.let { return it.coerceAtLeast(0) }
            val m = Regex("(?:(\\d{1,2})h)?(?:(\\d{1,3})m)?(?:(\\d{1,5})s)?").matchEntire(t) ?: return 0
            return m.groupValues.drop(1).map { it.toIntOrNull() ?: 0 }.let { it[0] * 3600 + it[1] * 60 + it[2] }
        }
    }
}
