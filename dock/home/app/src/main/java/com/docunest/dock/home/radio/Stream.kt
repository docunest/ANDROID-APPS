package com.docunest.dock.home.radio

import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

/**
 * Audio bytes of one live station, kept in memory (up to [CAP] bytes, a few minutes) so playback
 * can run behind real time: when the stream stalls (tunnel, weak hotspot) the player keeps
 * playing what is buffered and the reader reconnects; afterwards playback simply stays that much
 * behind, which absorbs the next gap too (SPEC §11).
 */
class Buffer(private val cap: Int = CAP) {
    private val data = ByteArray(cap)
    /** Total bytes ever written / position of the oldest byte still held. */
    @Volatile var written = 0L
        private set
    private val lock = Object()
    @Volatile var closed = false
        private set

    fun write(b: ByteArray, n: Int) = synchronized(lock) {
        for (i in 0 until n) data[((written + i) % cap).toInt()] = b[i]
        written += n
        lock.notifyAll()
    }

    /**
     * Reads from [at][0] and moves it on; blocks until data arrives or [timeoutMs]. Returns bytes
     * read, 0 on timeout, -1 when closed. A reader that fell more than [cap] behind skips ahead.
     */
    fun read(at: LongArray, out: ByteArray, timeoutMs: Long): Int = synchronized(lock) {
        val pos = at[0]
        val end = System.currentTimeMillis() + timeoutMs
        while (written <= pos && !closed) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return 0
            lock.wait(left)
        }
        if (written <= pos) return -1
        val start = maxOf(pos, written - cap) // overrun: skip to the oldest byte held
        val n = minOf(out.size.toLong(), written - start).toInt()
        for (i in 0 until n) out[i] = data[((start + i) % cap).toInt()]
        at[0] = start + n
        n
    }

    fun close() = synchronized(lock) { closed = true; lock.notifyAll() }

    companion object { const val CAP = 4 * 1024 * 1024 } // ~3 min at 192 kbit/s, 4 at 128; two stations at once while flicking
}

/**
 * Reads a live station: Shoutcast/Icecast with ICY metadata (`Icy-MetaData: 1`), strips the
 * metadata out of the audio, reports "Artist - Title" changes, and reconnects on its own.
 * Every audio byte goes to [buffer] and to [tee] (the recorder): recording costs no extra data.
 */
class LiveReader(
    private val url: String,
    private val userAgent: String,
    private val buffer: Buffer,
    private val onTitle: (String?) -> Unit,
    private val onState: (online: Boolean, why: String) -> Unit,
    private val tee: (ByteArray, Int) -> Unit,
    /** It can never play here ([Unplayable]); the reader has given up. */
    private val onUnplayable: (String) -> Unit = {},
) {
    @Volatile private var stop = false
    @Volatile var contentType = "audio/mpeg"
        private set
    @Volatile var bitrate = 0
        private set
    private var thread: Thread? = null

    fun start() {
        thread = Thread({ loop() }, "radio-reader").apply { isDaemon = true; start() }
    }

    fun stop() {
        stop = true
        thread?.interrupt()
        buffer.close()
    }

    private fun loop() {
        var backoff = 1000L
        var where = url
        var hls = Hls.isPlaylist(url, null)
        while (!stop) {
            val before = buffer.written
            try {
                if (hls) throw playHls(where)
                val c = URL(where).openConnection() as HttpURLConnection
                c.setRequestProperty("Icy-MetaData", "1")
                c.setRequestProperty("User-Agent", userAgent)
                c.connectTimeout = 8000
                c.readTimeout = 12000
                c.instanceFollowRedirects = true
                val code = c.responseCode
                if (code in 300..399) { c.getHeaderField("Location")?.let { where = it }; c.disconnect(); continue }
                if (code != 200) throw java.io.IOException("HTTP $code")
                if (Hls.isPlaylist(where, c.contentType)) { hls = true; where = c.url.toString(); c.disconnect(); continue }
                if (c.contentType.orEmpty().startsWith("video/")) { c.disconnect(); throw Unplayable("This station only sends video") }
                contentType = c.contentType?.substringBefore(';')?.takeIf { it.startsWith("audio") || it.contains("ogg") || it.contains("aac") } ?: contentType
                bitrate = c.getHeaderField("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull() ?: bitrate
                val metaInt = c.getHeaderField("icy-metaint")?.trim()?.toIntOrNull() ?: 0
                onState(true, "playing")
                c.inputStream.use { read(it, metaInt) }
                if (!stop) onState(false, "stream ended")
            } catch (e: Unplayable) {
                if (!stop) onUnplayable(e.message.orEmpty())
                break // trying again can't help
            } catch (e: Exception) {
                if (stop) break
                onState(false, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            }
            if (stop) break
            // Only real sound counts as success: a station that answers and hangs up at once was tried every second.
            if (buffer.written - before > 32 * 1024) backoff = 1000L
            try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
            backoff = minOf(backoff * 2, 15_000L)
        }
    }

    // ---- HLS: a list of short audio files ([Hls]) ----
    private var lastPiece = -1L
    /** Bytes of the piece after [lastPiece] that are already in the buffer (the connection broke in the middle of it). */
    private var partDone = 0L

    private fun open(u: String): HttpURLConnection = (URL(u).openConnection() as HttpURLConnection).apply {
        setRequestProperty("User-Agent", userAgent); connectTimeout = 8000; readTimeout = 12000
        val code = responseCode
        if (code != 200) { disconnect(); throw java.io.IOException("HTTP $code") }
    }

    /** Plays until stopped or the list ends; what it returns is why. */
    private fun playHls(from: String): java.io.IOException {
        var list = from; var freshAt = System.currentTimeMillis(); var hops = 0
        while (!stop) {
            val c = open(list)
            val text = c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            when (val p = Hls.parse(text, c.url.toString())) {
                is Hls.Playlist.Choose -> { if (++hops > 3) throw java.io.IOException("list of lists"); list = p.url; if (p.kbps > 0) bitrate = p.kbps }
                is Hls.Playlist.Pieces -> {
                    val todo = Hls.next(p.list, lastPiece)
                    for (piece in todo) { if (stop) break; piece(piece); freshAt = System.currentTimeMillis() }
                    if (p.ended) return java.io.IOException("stream ended")
                    if (System.currentTimeMillis() - freshAt > maxOf(30_000L, p.targetS * 4000L)) throw java.io.IOException("no new sound")
                    if (todo.isEmpty()) Thread.sleep(p.targetS * 1000L / 3)
                }
            }
        }
        return java.io.IOException("stopped")
    }

    private fun piece(p: Hls.Piece) {
        if (p.seq != lastPiece + 1) { partDone = 0; lastPiece = p.seq - 1 } // the first one, or a gap
        val c = open(p.url)
        c.contentType?.substringBefore(';')?.takeIf { it.startsWith("audio") }?.let { contentType = it }
        val size = c.contentLength.toLong(); var came = 0L
        c.inputStream.use { raw ->
            val input = object : java.io.FilterInputStream(raw) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) came += it }
            }
            var skip = partDone
            fun put(b: ByteArray, n: Int) {
                val s = minOf(skip, n.toLong()).toInt(); skip -= s
                if (n > s) { val out = if (s == 0) b else b.copyOfRange(s, n); buffer.write(out, n - s); tee(out, n - s); partDone += n - s }
            }
            onState(true, "playing")
            val first = Hls.skipTags(input) { onTitle(it) }
            put(first, first.size)
            val buf = ByteArray(16 * 1024)
            while (!stop) { val n = input.read(buf); if (n < 0) break; put(buf, n) }
        }
        // A broken connection can look like the end: the rest is fetched again, else a few seconds of sound are missing.
        if (!stop && size > 0 && came < size) throw java.io.IOException("connection broke")
        if (!stop) { lastPiece = p.seq; partDone = 0 }
    }

    private fun read(input: InputStream, metaInt: Int) {
        val buf = ByteArray(16 * 1024)
        if (metaInt <= 0) {
            while (!stop) {
                val n = input.read(buf); if (n < 0) return
                buffer.write(buf, n); tee(buf, n)
            }
            return
        }
        var untilMeta = metaInt
        while (!stop) {
            val n = input.read(buf, 0, minOf(buf.size, untilMeta)); if (n < 0) return
            buffer.write(buf, n); tee(buf, n)
            untilMeta -= n
            if (untilMeta == 0) {
                val len = input.read() * 16
                if (len < 0) return
                if (len > 0) {
                    val meta = ByteArray(len)
                    var got = 0
                    while (got < len) { val r = input.read(meta, got, len - got); if (r < 0) return; got += r }
                    onTitle(LibraryRule.streamTitle(String(meta, Charsets.UTF_8)))
                }
                untilMeta = metaInt
            }
        }
    }
}

/**
 * Serves the buffered station to Android's MediaPlayer on 127.0.0.1 (one random path per station,
 * so an old player can't read the new station). Starts sending once [prebufferBytes] are in.
 */
class LocalServer {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    @Volatile private var current: Triple<String, Buffer, () -> String>? = null

    init {
        Thread({
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: continue
                Thread({ runCatching { serve(s) }; runCatching { s.close() } }, "radio-serve").apply { isDaemon = true; start() }
            }
        }, "radio-server").apply { isDaemon = true; start() }
    }

    /** Returns the URL for MediaPlayer. */
    fun publish(buffer: Buffer, contentType: () -> String): String {
        val path = "/live/" + java.util.UUID.randomUUID().toString().take(8)
        current = Triple(path, buffer, contentType)
        return "http://127.0.0.1:$port$path"
    }

    private fun serve(s: Socket) {
        s.soTimeout = 15_000
        val reader = s.getInputStream().bufferedReader()
        val reqLine = reader.readLine() ?: return
        val path = reqLine.split(' ').getOrNull(1) ?: return
        // Android's player reconnects with "Range: bytes=N-" after a hiccup: carry on from N, don't
        // start the buffer over (that replayed minutes of old audio).
        var from = 0L
        while (true) {
            val h = reader.readLine() ?: break
            if (h.isEmpty()) break
            Regex("^range:\\s*bytes=(\\d+)-", RegexOption.IGNORE_CASE).find(h)?.let { from = it.groupValues[1].toLongOrNull() ?: 0L }
        }
        val cur = current
        val out: OutputStream = s.getOutputStream()
        if (cur == null || cur.first != path) {
            out.write("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray()); return
        }
        val buffer = cur.second
        // Start a little behind live: ~8 s of audio first, so short hiccups never reach the speaker.
        val start = System.currentTimeMillis()
        while (buffer.written < PREBUFFER && System.currentTimeMillis() - start < 10_000 && !buffer.closed) Thread.sleep(100)
        val head = if (from > 0) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-${LIVE_END - 1}/$LIVE_END\r\n" else "HTTP/1.0 200 OK\r\n"
        out.write((head + "Content-Type: ${cur.third()}\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray())
        val at = longArrayOf(from)
        val chunk = ByteArray(16 * 1024)
        while (current?.first == path) {
            val n = buffer.read(at, chunk, 1000)
            if (n < 0) return
            if (n == 0) continue
            out.write(chunk, 0, n)
        }
    }

    fun close() = runCatching { server.close() }

    companion object {
        const val PREBUFFER = 128 * 1024L // ~8 s at 128 kbit/s
        /** A live stream has no end: a made-up total so ranged answers are well-formed. */
        const val LIVE_END = 1L shl 40
    }
}
