package com.docunest.camper.dictaphone

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.File

/**
 * 16-bit mono PCM → .m4a (AAC-LC, 32 kbit/s ≈ 14 MB per hour) with Android's own encoder.
 * Streams: memory use doesn't grow with the length of the recording.
 */
class AacWriter(private val file: File, private val sampleRate: Int = 16000, bitrate: Int = 32000) : Closeable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer: MediaMuxer
    private var track = -1
    private var started = false
    private var samples = 0L
    private val info = MediaCodec.BufferInfo()

    init {
        file.parentFile?.mkdirs()
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    fun write(pcm: ByteArray, len: Int = pcm.size) {
        var off = 0
        while (off < len) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i < 0) { drain(false); continue }
            val buf = codec.getInputBuffer(i)!!
            buf.clear()
            val n = minOf(buf.remaining(), len - off) and 1.inv()
            buf.put(pcm, off, n)
            codec.queueInputBuffer(i, 0, n, samples * 1_000_000 / sampleRate, 0)
            samples += n / 2
            off += n
            drain(false)
        }
    }

    private fun drain(eos: Boolean) {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, if (eos) 10_000 else 0)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> if (eos) continue else return
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true }
                o >= 0 -> {
                    val buf = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) { buf.position(info.offset); buf.limit(info.offset + info.size); muxer.writeSampleData(track, buf, info) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    val seconds get() = samples.toDouble() / sampleRate

    override fun close() {
        runCatching {
            val i = codec.dequeueInputBuffer(100_000)
            if (i >= 0) codec.queueInputBuffer(i, 0, 0, samples * 1_000_000 / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        }
        runCatching { codec.stop() }; codec.release()
        runCatching { if (started) muxer.stop() }; runCatching { muxer.release() }
        if (!started) file.delete()
    }
}
