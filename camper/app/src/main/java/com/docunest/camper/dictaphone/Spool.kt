package com.docunest.camper.dictaphone

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * The always-on tape: processed 16 kHz mono PCM in one-minute files named by their start time (ms).
 * On disk, not RAM, so a power cut keeps what was heard. [Planner] decides what to export; the rest
 * is deleted. Typical size: the padding (a few minutes ≈ 2 MB per minute).
 */
class Spool(private val dir: File, private val rate: Int = 16000, private val chunkMs: Long = 60_000L) {
    private var out: FileOutputStream? = null
    private var chunkStart = 0L
    private var chunkBytes = 0L
    private val bytesPerMs get() = rate * 2 / 1000

    init { dir.mkdirs() }

    /** Appends a hop that ended at wall time [endMs]. */
    @Synchronized fun append(pcm: ByteArray, len: Int, endMs: Long) {
        if (out == null || chunkBytes >= chunkMs * bytesPerMs) {
            runCatching { out?.close() }
            chunkStart = endMs - len / bytesPerMs
            chunkBytes = 0
            out = FileOutputStream(File(dir, "$chunkStart.pcm"), true)
        }
        out!!.write(pcm, 0, len)
        out!!.flush()
        chunkBytes += len
    }

    @Synchronized fun close() { runCatching { out?.close() }; out = null }

    private data class Chunk(val file: File, val start: Long, val end: Long)

    private fun chunks(): List<Chunk> = (dir.listFiles() ?: emptyArray()).mapNotNull { f ->
        val start = f.name.removeSuffix(".pcm").toLongOrNull() ?: return@mapNotNull null
        Chunk(f, start, start + f.length() / bytesPerMs)
    }.sortedBy { it.start }

    fun oldest(): Long? = chunks().firstOrNull()?.start
    fun seconds(): Long = chunks().sumOf { it.end - it.start } / 1000

    /** Streams the audio between [from] and [to] (ms) to [sink]; gaps (app was off) are simply skipped. */
    fun read(from: Long, to: Long, sink: (ByteArray, Int) -> Unit) {
        val buf = ByteArray(32_000)
        for (c in chunks()) {
            if (c.end <= from || c.start >= to) continue
            val a = ((maxOf(from, c.start) - c.start) * bytesPerMs) and 1L.inv()
            val b = ((minOf(to, c.end) - c.start) * bytesPerMs) and 1L.inv()
            RandomAccessFile(c.file, "r").use { f ->
                f.seek(a)
                var left = b - a
                while (left > 0) {
                    val n = f.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n <= 0) break
                    sink(buf, n and 1.inv()); left -= n
                }
            }
        }
    }

    /** Deletes chunks that end at or before [until] (never the one being written). */
    @Synchronized fun deleteBefore(until: Long) {
        for (c in chunks()) if (c.end <= until && !(out != null && c.start == chunkStart)) c.file.delete()
    }
}
