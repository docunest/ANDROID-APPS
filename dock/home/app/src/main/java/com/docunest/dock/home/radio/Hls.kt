package com.docunest.dock.home.radio

import java.io.IOException
import java.io.InputStream
import java.net.URI

/** A station that will never play here, however often it's tried: the message is for the owner. */
class Unplayable(message: String) : IOException(message)

/**
 * HLS stations: the address is a list of short audio files, renewed all the time, not one endless stream (LRT Opus never
 * played: the list itself was fed to the player, again and again; owner, 2026-12-23). Only plain audio pieces (AAC / MP3
 * files, as LRT has them), which simply join up. Video or MPEG-TS pieces → [Unplayable]. Pure: tested without a device.
 */
object Hls {
    class Piece(val seq: Long, val url: String)
    sealed class Playlist {
        /** The list of qualities: the address of the one to play. */
        class Choose(val url: String, val kbps: Int) : Playlist()
        class Pieces(val list: List<Piece>, val targetS: Int, val ended: Boolean) : Playlist()
    }

    fun isPlaylist(url: String, contentType: String?): Boolean =
        contentType.orEmpty().contains("mpegurl", ignoreCase = true) || url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

    /** LRT lists its radio as video (1.4–5.4 Mbit/s); its own player has the sound alone next to it. Same for Klasika and Radijas. */
    fun audioOnly(url: String): String =
        Regex("""^https://stream-live\.lrt\.lt/(opus|klasika|radijas)/master\.m3u8$""").replace(url) { val s = it.groupValues[1]; "https://stream-live.lrt.lt/radio_$s/lrt_$s.m3u8" }

    fun parse(text: String, base: String): Playlist {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() } // LRT's lines end in \r\n
        fun full(u: String) = URI(base).resolve(u).toString()
        val choices = ArrayList<Triple<String, Int, Boolean>>()
        val pieces = ArrayList<Piece>(); var seq = 0L; var target = 10
        for ((i, l) in lines.withIndex()) when {
            l.startsWith("#EXT-X-STREAM-INF:") -> lines.drop(i + 1).firstOrNull { !it.startsWith("#") }?.let { u ->
                val bw = Regex("""(?<![-A-Z])BANDWIDTH=(\d+)""").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                choices += Triple(full(u), bw / 1000, "RESOLUTION=" in l || "avc1" in l || "hvc1" in l)
            }
            l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
            l.startsWith("#EXT-X-TARGETDURATION:") -> target = l.substringAfter(':').trim().toDoubleOrNull()?.toInt()?.coerceIn(1, 60) ?: 10
            l.startsWith("#EXT-X-KEY:") && "METHOD=NONE" !in l -> throw Unplayable("This station is locked")
            l.startsWith("#EXT-X-MAP:") -> throw Unplayable("This station's format doesn't play here")
            !l.startsWith("#") && choices.isEmpty() -> { pieces += Piece(seq++, full(l)) }
        }
        if (choices.isNotEmpty()) {
            val audio = choices.filter { !it.third }.ifEmpty { throw Unplayable("This station only sends video") }
            // The best up to the owner's cap, else the smallest.
            val pick = audio.filter { it.second <= Quality.CAP }.maxByOrNull { it.second } ?: audio.minBy { it.second }
            return Playlist.Choose(pick.first, pick.second)
        }
        pieces.firstOrNull()?.url?.substringBefore('?')?.substringAfterLast('.')?.lowercase()?.let { if (it in setOf("ts", "mp4", "m4s", "m4a")) throw Unplayable("This station's format doesn't play here") }
        return Playlist.Pieces(pieces, target, "#EXT-X-ENDLIST" in lines)
    }

    /** What to fetch next: a start 3 pieces behind the newest (as players do), then on from [last]; a gap or a station that started over is skipped. */
    fun next(list: List<Piece>, last: Long): List<Piece> {
        val newest = list.lastOrNull()?.seq ?: return emptyList()
        return if (last < 0 || newest < last - 10) list.takeLast(3) else list.filter { it.seq > last }
    }

    /** Skips the ID3 tags each piece starts with. Returns the first bytes after them. [title]: "Artist - Title", if they have one. */
    fun skipTags(input: InputStream, title: (String) -> Unit = {}): ByteArray {
        while (true) {
            val head = readUpTo(input, 10)
            if (head.size < 10 || String(head, 0, 3, Charsets.ISO_8859_1) != "ID3") return head
            val size = (6..9).fold(0) { a, i -> (a shl 7) or (head[i].toInt() and 0x7f) }
            if (size > 1_000_000) throw IOException("broken tag")
            val tag = readUpTo(input, size)
            text(tag, "TIT2")?.takeIf { " - " in it }?.let(title) // LRT often sends just its own name
        }
    }

    private fun text(tag: ByteArray, frame: String): String? {
        val at = String(tag, Charsets.ISO_8859_1).indexOf(frame); if (at < 0 || at + 11 > tag.size) return null
        val n = (4..7).fold(0) { a, i -> (a shl 7) or (tag[at + i].toInt() and 0x7f) }
        if (n < 2 || at + 10 + n > tag.size) return null
        val cs = when (tag[at + 10].toInt()) { 0 -> Charsets.ISO_8859_1; 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; else -> Charsets.UTF_8 }
        return String(tag, at + 11, n - 1, cs).trim('\u0000', ' ').ifBlank { null }
    }

    private fun readUpTo(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n); var got = 0
        while (got < n) { val r = input.read(b, got, n - got); if (r < 0) break; got += r }
        return if (got == n) b else b.copyOf(got)
    }
}

/** What the radio is doing, in one word for the page and one line for a person. Pure: tested. */
object RadioStatus {
    enum class S { OFF, CONNECTING, BUFFERING, PLAYING, SAVED, NO_INTERNET, RETRYING, UNPLAYABLE }

    fun of(playing: Boolean, offline: Boolean, sounding: Boolean, unplayable: String?, internet: Boolean, streamOnline: Boolean, fails: Int): S = when {
        unplayable != null -> S.UNPLAYABLE
        !playing -> S.OFF
        sounding -> if (offline) S.SAVED else S.PLAYING // also while the stream is gone: what's buffered still plays
        offline -> S.BUFFERING
        !internet -> S.NO_INTERNET
        streamOnline -> S.BUFFERING
        fails > 0 -> S.RETRYING
        else -> S.CONNECTING
    }

    /** For the person who tapped a station and hears nothing (owner, 2026-12-29): what's going on, and whose fault it is. [waitS]: silent for so long. */
    fun text(s: S, unplayable: String?, fails: Int, why: String = "", waitS: Long = 0): String = when (s) {
        S.CONNECTING -> "Connecting…" + if (waitS >= 3) " $waitS s" else ""
        S.BUFFERING -> if (waitS < 8) "Loading sound…" else "The station answers but sends no sound yet ($waitS s)"
        S.NO_INTERNET -> "No internet. Starts by itself when the signal is back"
        S.RETRYING -> "${reason(why)}. Trying again ($fails)"
        S.UNPLAYABLE -> "Can't play: " + unplayable.orEmpty().replaceFirstChar { it.lowercase() }
        else -> ""
    }

    private val HTTP = Regex("HTTP (\\d{3})")

    /** The stream reader's error in plain words. */
    fun reason(why: String): String {
        val code = HTTP.find(why)?.groupValues?.get(1)?.toInt()
        return when {
            code != null && code in 400..499 -> "The station's link is dead (HTTP $code)"
            code != null -> "The station has a problem (HTTP $code)"
            "UnknownHost" in why -> "Can't find the station's address"
            "Timeout" in why -> "The station doesn't answer"
            "ConnectException" in why || "refused" in why -> "Can't reach the station"
            "SSL" in why || "Cert" in why -> "The station's secure connection fails"
            "ended" in why -> "The station hung up"
            else -> "The station doesn't answer"
        }
    }

    /** Asking again can't help: the address is gone. Not "too many requests" or "too slow", which pass. */
    fun dead(why: String, fails: Int) = fails >= 3 && HTTP.find(why)?.groupValues?.get(1)?.toInt()?.let { it in 400..499 && it != 408 && it != 425 && it != 429 } == true
}
