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

    companion object { const val CAP = 8 * 1024 * 1024 } // ~3.5 min at 320 kbit/s, ~8 min at 128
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
        while (!stop) {
            try {
                val c = URL(where).openConnection() as HttpURLConnection
                c.setRequestProperty("Icy-MetaData", "1")
                c.setRequestProperty("User-Agent", userAgent)
                c.connectTimeout = 8000
                c.readTimeout = 12000
                c.instanceFollowRedirects = true
                val code = c.responseCode
                if (code in 300..399) { c.getHeaderField("Location")?.let { where = it }; c.disconnect(); continue }
                if (code != 200) throw java.io.IOException("HTTP $code")
                contentType = c.contentType?.substringBefore(';')?.takeIf { it.startsWith("audio") || it.contains("ogg") || it.contains("aac") } ?: contentType
                bitrate = c.getHeaderField("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull() ?: bitrate
                val metaInt = c.getHeaderField("icy-metaint")?.trim()?.toIntOrNull() ?: 0
                onState(true, "playing")
                backoff = 1000L
                c.inputStream.use { read(it, metaInt) }
                if (!stop) onState(false, "stream ended")
            } catch (e: Exception) {
                if (stop) break
                onState(false, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            }
            if (stop) break
            try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
            backoff = minOf(backoff * 2, 15_000L)
        }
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
