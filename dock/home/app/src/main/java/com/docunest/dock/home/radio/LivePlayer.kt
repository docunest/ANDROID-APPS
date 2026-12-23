package com.docunest.dock.home.radio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat

/** Header of one MP3 (layer III) or AAC (ADTS) frame. Pure: tested without a device. */
class FrameHead(val size: Int, val rate: Int, val channels: Int, val samples: Int, val aac: Boolean) {
    fun sameStream(o: FrameHead) = aac == o.aac && rate == o.rate && samples == o.samples

    companion object {
        const val BYTES = 7
        private val V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        private val V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        private val MP3 = intArrayOf(44100, 48000, 32000)
        private val AAC = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

        /** The frame that starts at [o] ([BYTES] bytes needed), or null when none does. */
        fun at(b: ByteArray, o: Int): FrameHead? {
            fun u(i: Int) = b[o + i].toInt() and 0xFF
            if (u(0) != 0xFF || u(1) and 0xE0 != 0xE0) return null
            if (u(1) and 0xF6 == 0xF0) { // ADTS
                val rate = AAC.getOrNull(u(2) shr 2 and 15) ?: return null
                val size = (u(3) and 3 shl 11) or (u(4) shl 3) or (u(5) shr 5)
                val ch = (u(2) and 1 shl 2) or (u(3) shr 6)
                return if (size < 8) null else FrameHead(size, rate, if (ch == 0) 2 else ch, 1024 * ((u(6) and 3) + 1), true)
            }
            val version = u(1) shr 3 and 3 // 3 = MPEG-1, 2 = MPEG-2, 0 = MPEG-2.5
            if (version == 1 || u(1) shr 1 and 3 != 1) return null // layer III only
            val kbps = (if (version == 3) V1 else V2).getOrNull(u(2) shr 4) ?: return null
            val base = MP3.getOrNull(u(2) shr 2 and 3) ?: return null
            if (kbps == 0) return null
            val rate = when (version) { 3 -> base; 2 -> base / 2; else -> base / 4 }
            val samples = if (version == 3) 1152 else 576
            return FrameHead(samples / 8 * kbps * 1000 / rate + (u(2) shr 1 and 1), rate, if (u(3) shr 6 == 3) 1 else 2, samples, false)
        }
    }
}

/** Cuts a live [Buffer] into whole frames, from byte [from] on; finds the next frame again after a broken connection. */
class FrameReader(private val buffer: Buffer, from: Long) {
    private val at = longArrayOf(from)
    private var held = ByteArray(0)
    private var off = 0
    private var last: FrameHead? = null
    var head: FrameHead? = null
        private set
    /** Bytes thrown away without finding a frame: a format this player doesn't know. */
    var lost = 0L
        private set
    /** An Ogg page seen: Vorbis, Opus or FLAC, for Android's player. Known at once, not after [lost] has grown for seconds. */
    var ogg = false
        private set
    @Volatile var ended = false
        private set
    private var bytes = 0L; private var ms = 0.0
    val kbps get() = if (ms > 0) (bytes * 8 / ms).toInt() else 0

    private fun have(n: Int, until: Long): Boolean {
        while (held.size - off < n) {
            val left = until - System.currentTimeMillis()
            val chunk = ByteArray(16 * 1024)
            val got = buffer.read(at, chunk, maxOf(left, 0))
            if (got < 0) { ended = true; return false }
            if (got == 0) return false
            held = held.copyOfRange(off, held.size) + chunk.copyOf(got); off = 0
        }
        return true
    }

    /** The next frame, or null when none came within [timeoutMs] (or the stream [ended]). */
    fun next(timeoutMs: Long): ByteArray? {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (!have(FrameHead.BYTES, until)) return null
            val h = FrameHead.at(held, off)
            if (h != null) {
                val known = last?.sameStream(h) == true
                // Two bytes can look like a header by chance: a new start counts only when the next frame follows it.
                if (!have(h.size + if (known) 0 else FrameHead.BYTES, until)) return null
                if (known || FrameHead.at(held, off + h.size)?.sameStream(h) == true) {
                    val f = held.copyOfRange(off, off + h.size)
                    off += h.size; last = h; head = h; lost = 0
                    bytes += h.size; ms += h.samples * 1000.0 / h.rate
                    return f
                }
            }
            if (last == null && held[off] == 'O'.code.toByte() && held[off + 1] == 'g'.code.toByte() && held[off + 2] == 'g'.code.toByte() &&
                held[off + 3] == 'S'.code.toByte() && held[off + 4] == 0.toByte()) { ogg = true; return null }
            last = null; off++; lost++
        }
    }

    /** Sound waiting in the buffer, in ms. */
    fun aheadMs(): Long = if (kbps == 0) 0 else (buffer.written - at[0] + held.size - off) * 8 / kbps
}

/**
 * Plays a live MP3/AAC [Buffer] straight through the unit's decoder. Android's own player needed 3–8 s (AAC: often never)
 * before a live stream sounded, and paused ~9 s to fill up again after a hiccup (car, 2026-12-23). This one starts with
 * [START_MS] of sound: stations send several seconds at once, so the reserve grows by itself.
 */
class LivePlayer(
    private val buffer: Buffer,
    from: Long,
    @Volatile private var level: Float,
    private val onStart: () -> Unit,
    /** Not MP3 or AAC after all, or the unit has no decoder for it. */
    private val onUnsupported: (String) -> Unit,
    /** Its audio session, for the equalizer. */
    private val onSession: (Int) -> Unit = {},
) {
    private val frames = FrameReader(buffer, from)
    @Volatile private var stop = false
    private val lock = Any()
    private var track: AudioTrack? = null
    private var codec: MediaCodec? = null
    private var rate = 0; private var channels = 0
    private var written = 0L // sample frames given to the track
    private var pcm = ByteArray(0)
    private var started = false
    val kbps get() = frames.kbps

    fun start() { Thread({ run() }, "radio-play").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() } }
    fun level(v: Float) { level = v; synchronized(lock) { track?.runCatching { setVolume(v) } } }
    /** Sample frames really played; moves only while sound goes out. */
    fun position(): Int = synchronized(lock) { track?.runCatching { playbackHeadPosition }?.getOrNull() ?: 0 }
    /** Silent at once; the thread then cleans up. */
    fun release() { stop = true; synchronized(lock) { track?.runCatching { pause(); flush() } } }

    private fun run() {
        var failed = 0
        try {
            var need = START_MS; var fill = true; var fillUntil = System.currentTimeMillis() + FILL_MAX_MS
            var held: ByteArray? = null
            while (!stop) {
                val f = held ?: frames.next(200)
                held = null
                if (f == null) {
                    if (frames.ended) return
                    if (frames.ogg) { onUnsupported("an Ogg stream"); return }
                    if (frames.lost > 96 * 1024) { onUnsupported("no MP3 or AAC in it"); return }
                    drain(0)
                    if (started && !fill && position().toLong() and 0xFFFFFFFFL >= written) { fill = true; need = REFILL_MS; fillUntil = System.currentTimeMillis() + FILL_MAX_MS }
                    continue
                }
                if (fill) {
                    if (frames.aheadMs() < need && System.currentTimeMillis() < fillUntil) { held = f; Thread.sleep(30); continue }
                    fill = false
                }
                try { feed(f, frames.head!!); if (started) failed = 0 } catch (e: IllegalStateException) { // CodecException too
                    closeCodec()
                    if (++failed > 20) { onUnsupported("the unit can't decode it"); return }
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (!stop) onUnsupported(e.javaClass.simpleName)
        } finally {
            closeCodec()
            synchronized(lock) { track?.runCatching { release() }; track = null }
        }
    }

    private fun feed(f: ByteArray, h: FrameHead) {
        if (codec == null || h.rate != rate || h.channels != channels) {
            closeCodec()
            val mime = if (h.aac) MediaFormat.MIMETYPE_AUDIO_AAC else MediaFormat.MIMETYPE_AUDIO_MPEG
            rate = h.rate; channels = h.channels
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(MediaFormat.createAudioFormat(mime, h.rate, h.channels).apply { if (h.aac) setInteger(MediaFormat.KEY_IS_ADTS, 1) }, null, null, 0)
                start()
            }
        }
        val c = codec!!
        while (!stop) {
            val i = c.dequeueInputBuffer(5_000)
            if (i >= 0) { c.getInputBuffer(i)!!.apply { clear(); put(f) }; c.queueInputBuffer(i, 0, f.size, 0, 0); break }
            drain(5_000)
        }
        drain(0)
    }

    private fun drain(waitUs: Long) {
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        while (!stop) {
            val i = c.dequeueOutputBuffer(info, waitUs)
            if (i < 0) { if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue else return }
            if (info.size > 0) {
                val fmt = c.outputFormat // HE-AAC: twice the rate the frames say
                if (pcm.size < info.size) pcm = ByteArray(info.size)
                c.getOutputBuffer(i)!!.apply { position(info.offset); get(pcm, 0, info.size) }
                sound(info.size, fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            }
            c.releaseOutputBuffer(i, false)
        }
    }

    private var trackRate = 0; private var trackCh = 0
    private fun sound(n: Int, r: Int, ch: Int) {
        val t = synchronized(lock) {
            if (track == null || r != trackRate || ch != trackCh) {
                track?.runCatching { release() }
                val mask = if (ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val size = maxOf(AudioTrack.getMinBufferSize(r, mask, AudioFormat.ENCODING_PCM_16BIT), r * 2 * ch / 2) // half a second
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(r).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(size).build().apply { setVolume(level); onSession(audioSessionId); play() }
                trackRate = r; trackCh = ch; written = 0
            }
            track!!
        }
        var o = 0
        while (o < n && !stop) { val w = t.write(pcm, o, n - o); if (w < 0) throw IllegalStateException("track $w"); o += w; if (w == 0) Thread.sleep(5) }
        written += o / (2 * ch)
        if (!started && position() > 0) { started = true; onStart() }
    }

    private fun closeCodec() { codec?.runCatching { stop() }; codec?.runCatching { release() }; codec = null }

    companion object {
        /** Player volume from the chosen level, a ringing timer and speech. Pure. */
        fun loudness(db: Int, timer: Boolean, speech: Boolean): Float =
            Math.pow(10.0, db / 20.0).toFloat() * minOf(if (timer) 0.15f else 1f, if (speech) 0.3f else 1f)

        const val START_MS = 1_500L
        /** After running dry: a bigger reserve, else it stutters on. */
        const val REFILL_MS = 4_000L
        const val FILL_MAX_MS = 8_000L
        /** A station that was kept ready starts this far behind live. */
        const val BEHIND = 200 * 1024L
    }
}
