package com.docunest.dock.home.cast

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.docunest.dock.home.HomeLog
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Pure helpers for the H.264 stream (start-code format), tested without a device. */
object Nal {
    /** The stream's settings (SPS) at the front of [d], or null: a new one means a new size, so a new decoder. */
    fun sps(d: ByteArray): ByteArray? {
        val a = next(d, 0)
        if (a < 0 || a >= d.size || (d[a].toInt() and 0x1f) != 7) return null
        val n = next(d, a)
        return d.copyOfRange(a, if (n < 0) d.size else n - 3 - (if (d[n - 4] == 0.toByte()) 1 else 0))
    }
    /** Index just after the next 00 00 01. */
    private fun next(d: ByteArray, from: Int): Int {
        var i = from
        while (i + 2 < d.size) { if (d[i] == 0.toByte() && d[i + 1] == 0.toByte() && d[i + 2] == 1.toByte()) return i + 3; i++ }
        return -1
    }
    /** The largest [w]×[h]-shaped size inside [boxW]×[boxH]. */
    fun fit(w: Int, h: Int, boxW: Int, boxH: Int): Pair<Int, Int> =
        if (w <= 0 || h <= 0) boxW to boxH else if (w.toLong() * boxH > h.toLong() * boxW) boxW to (boxW.toLong() * h / w).toInt() else (boxH.toLong() * w / h).toInt() to boxH
}

/** The picture: H.264 → the unit's video chip → [surface], each frame shown as soon as it is ready. */
class VideoOut(private val surface: Surface, private val onSize: (Int, Int) -> Unit) {
    private val q = ArrayBlockingQueue<ByteArray>(120)
    @Volatile private var on = true
    @Volatile var frames = 0; private set
    @Volatile var dropped = 0; private set
    private val worker = Thread({ run() }, "cast-video").apply { start() }

    fun push(d: ByteArray) { if (!q.offer(d)) { q.clear(); needKey = true; dropped++ } }
    @Volatile private var needKey = true

    private fun run() {
        var codec: MediaCodec? = null; var sps: ByteArray? = null
        val info = MediaCodec.BufferInfo()
        fun close() { codec?.let { c -> runCatching { c.stop() }; runCatching { c.release() } }; codec = null }
        while (on) {
            try {
                val d = q.poll(if (codec == null) 200 else 4, TimeUnit.MILLISECONDS)
                if (d != null) {
                    val s = Nal.sps(d)
                    if (s != null && !s.contentEquals(sps)) {
                        close(); sps = s
                        val f = MediaFormat.createVideoFormat("video/avc", 1280, 720)
                        f.setInteger(MediaFormat.KEY_PRIORITY, 0)
                        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2_000_000)
                        codec = MediaCodec.createDecoderByType("video/avc").also { it.configure(f, surface, null, 0); it.start() }
                        HomeLog.add("CAST", "video decoder ${codec?.name}")
                    }
                    if (s != null) needKey = false
                    val c = codec
                    if (c != null && !needKey) {
                        var i: Int
                        do { i = c.dequeueInputBuffer(10_000); drain(c, info, 0) } while (i < 0 && on)
                        if (i >= 0) { val b = c.getInputBuffer(i)!!; b.clear(); b.put(d); c.queueInputBuffer(i, 0, d.size, System.nanoTime() / 1000, 0) }
                    }
                }
                codec?.let { drain(it, info, 0) }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                HomeLog.add("CAST", "video: ${e.javaClass.simpleName} ${e.message}")
                close(); sps = null; needKey = true
            }
        }
        close()
    }

    private fun drain(c: MediaCodec, info: MediaCodec.BufferInfo, wait: Long) {
        while (true) {
            val o = c.dequeueOutputBuffer(info, wait)
            if (o >= 0) { c.releaseOutputBuffer(o, true); frames++ }
            else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) c.outputFormat.let { f ->
                val crop = f.containsKey("crop-right")
                val w = if (crop) f.getInteger("crop-right") - f.getInteger("crop-left") + 1 else f.getInteger(MediaFormat.KEY_WIDTH)
                val h = if (crop) f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1 else f.getInteger(MediaFormat.KEY_HEIGHT)
                onSize(w, h)
            } else return
        }
    }

    fun close() { on = false; worker.interrupt(); worker.join(1500) }
}

/** The sound: AAC-ELD while mirroring (type 8), AAC-LC (4). ALAC (2), used for music without a picture, isn't decoded. */
class AudioOut(private val type: Int) {
    private val q = ArrayBlockingQueue<ByteArray>(60)
    @Volatile private var on = true
    @Volatile var volume = 1f
    private val worker = Thread({ runCatching { run() }.onFailure { HomeLog.add("CAST", "sound: ${it.javaClass.simpleName} ${it.message}") } }, "cast-audio").apply { start() }

    /** Too far behind: the oldest goes, so the sound stays with the picture. */
    fun push(d: ByteArray) { while (!q.offer(d)) q.poll() }

    private fun run() {
        val csd = when (type) { 8 -> byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00); 4 -> byteArrayOf(0x12, 0x10); else -> { HomeLog.add("CAST", "sound type $type not supported"); return } }
        val f = MediaFormat.createAudioFormat("audio/mp4a-latm", 44100, 2).apply { setByteBuffer("csd-0", ByteBuffer.wrap(csd)) }
        val c = MediaCodec.createDecoderByType("audio/mp4a-latm").also { it.configure(f, null, null, 0); it.start() }
        val fmt = AudioFormat.Builder().setSampleRate(44100).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioFormat(fmt).setBufferSizeInBytes(maxOf(min, 44100 * 4 / 8)).build()
        track.play()
        val info = MediaCodec.BufferInfo(); var v = -1f
        try {
            while (on) {
                val d = try { q.poll(20, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null }
                if (v != volume) { v = volume; track.setVolume(v) }
                if (d != null) { val i = c.dequeueInputBuffer(20_000); if (i >= 0) { val b = c.getInputBuffer(i)!!; b.clear(); b.put(d); c.queueInputBuffer(i, 0, d.size, 0, 0) } }
                while (true) {
                    val o = c.dequeueOutputBuffer(info, 0)
                    if (o >= 0) { val b = c.getOutputBuffer(o)!!; b.position(info.offset).limit(info.offset + info.size); track.write(b, info.size, AudioTrack.WRITE_BLOCKING); c.releaseOutputBuffer(o, false) }
                    else if (o != MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) break
                }
            }
        } finally { runCatching { track.release() }; runCatching { c.stop() }; c.release() }
    }

    fun close() { on = false; worker.interrupt(); worker.join(1000) }
}
