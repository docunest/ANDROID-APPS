package com.docunest.dock.home.radio

/**
 * Best stream per station (owner, 2026-12-20: "good quality — pick the best stream for each
 * station"). Pure: tested without a device.
 *
 *  - The directory often lists one station several times (128 MP3, 64 AAC, 320 MP3…): every copy
 *    plays the best of them ([upgradeStreams]), keeping its own id so favourites stay as they are.
 *  - Many stream URLs carry their bit rate (`zipfm128.mp3`, `/128/`): [betterVariants] gives the
 *    other rates to try (Radio checks them once and remembers what answered).
 *
 * "Best" = sound quality, not raw kbit/s: AAC and Opus sound as good as MP3 at a higher rate. Streams
 * over [CAP] kbit/s are only played when a station has nothing smaller (owner: "cap at 192", mobile
 * data). FLAC is never picked over a lossy stream.
 */
object Quality {
    /** Effective MP3-equivalent kbit/s at which a car can't hear more. */
    const val ENOUGH = 320
    /** Owner's cap (2026-12-20): no stream over this many kbit/s when the station has a smaller one. */
    const val CAP = 192
    /** Below this (MP3-equivalent) Radio looks for a higher variant of the URL. */
    const val PROBE_BELOW = 192

    fun effective(codec: String, kbps: Int): Int {
        val c = codec.lowercase()
        if ("flac" in c) return 1 // lossless: only if nothing else exists
        val br = if (kbps > 0) kbps else if ("aac" in c) 64 else 96 // unknown: assume an average stream
        val f = when {
            "opus" in c -> 2.0
            "aac+" in c || "he-aac" in c || "aacp" in c -> 1.3
            "aac" in c || "mp4" in c -> 1.6
            "ogg" in c || "vorbis" in c -> 1.3
            else -> 1.0
        }
        return (br * f).toInt()
    }

    /** The listed bit rate, else the one in the URL (`phr192-mp3`): an unlisted 192 MP3 lost to an 89 kbit/s AAC (car, 2026-12-23). */
    fun rate(s: Station): Int = if (s.bitrate > 0) s.bitrate else
        urlRate.findAll(s.url.substringAfter("://").substringAfter('/', "")).toList().singleOrNull()?.value?.toInt() ?: 0

    /** True when [b] sounds better than [a] (or the same, with less data). */
    fun better(a: Station, b: Station): Boolean {
        val ra = rate(a); val rb = rate(b)
        val aOver = ra > CAP; val bOver = rb > CAP
        if (aOver != bOver) return aOver // under the cap beats over it
        if (aOver) return rb < ra // both over: the smaller
        val qa = minOf(effective(a.codec, ra), ENOUGH)
        val qb = minOf(effective(b.codec, rb), ENOUGH)
        return qb > qa || (qb == qa && rb in 1 until ra)
    }

    private val rates = "24|32|40|48|56|64|80|96|112|128|160|192|256|320"
    private val noise = Regex("""(?i)(\b($rates)\s*(k|kb|kbps|kbit|kbit/s)?\b|\b(mp3|aac\+?|aacp|ogg|opus|flac|hq|hd|lq|high quality|low quality)\b|[\[\](){}|·•\-_:/.,!]+)""")

    /** Same station, different stream: name without bit rate / codec words, plus the country. */
    fun key(s: Station): String =
        s.countryCode.uppercase() + "|" + s.name.lowercase().replace(noise, " ").replace(Regex("\\s+"), " ").trim()

    /** Every station plays the best stream listed for it; the replaced URL stays as [Station.alt]. */
    fun upgradeStreams(list: List<Station>, bad: Set<String> = emptySet()): List<Station> {
        val best = HashMap<String, Station>()
        for (s in list) {
            if (s.url in bad) continue
            val k = key(s)
            val cur = best[k]
            if (cur == null || better(cur, s)) best[k] = s
        }
        return list.map { s ->
            val b = best[key(s)]
            if (b == null || b.url == s.url || !better(s, b)) s
            else s.copy(url = b.url, codec = b.codec, bitrate = b.bitrate, alt = s.alt.ifBlank { s.url })
        }
    }

    private val urlRate = Regex("""(?<=[^0-9])($rates)(?=(k|kbps)?([^0-9]|$))""")

    /** Is it worth trying [betterVariants] for this stream? */
    fun wantsProbe(s: Station): Boolean = rate(s) > CAP || effective(s.codec, rate(s)) < PROBE_BELOW

    /**
     * Other bit rates of the same URL to try, best first (only when the URL clearly carries one rate):
     * higher ones up to [CAP], or [CAP] itself when the listed stream is over it.
     */
    fun betterVariants(url: String, kbps: Int): List<Pair<String, Int>> {
        val path = url.substringAfter("://").substringAfter('/', "")
        val prefix = url.removeSuffix(path)
        val hits = urlRate.findAll(path).toList()
        if (hits.size != 1) return emptyList()
        val m = hits[0]
        val inUrl = m.value.toInt()
        if (kbps > 0 && kbps != inUrl) return emptyList() // the number isn't the bit rate
        val targets = if (inUrl > CAP) listOf(CAP) else listOf(320, 256, 192, 160).filter { it in (inUrl + 1)..CAP }
        return targets.map { r ->
            prefix + path.replaceRange(m.range, r.toString()) to r
        }
    }
}
