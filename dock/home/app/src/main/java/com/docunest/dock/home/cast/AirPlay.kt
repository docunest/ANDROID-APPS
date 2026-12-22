package com.docunest.dock.home.cast

/** The native AirPlay receiver (cpp/cast.c). Its calls come on the library's own threads. */
class AirPlay(private val out: Out) {
    interface Out {
        fun video(data: ByteArray, timeUs: Long)
        fun audio(data: ByteArray, timeUs: Long)
        /** Shown size [w]×[h] of the coming picture; again when the phone is turned. */
        fun size(hevc: Boolean, w: Int, h: Int)
        fun audioFormat(type: Int)
        fun client(name: String, model: String)
        /** The connection broke: the receiver needs a restart to be found again. */
        fun lost()
        fun stopped()
        fun volume(db: Float)
    }

    external fun start(name: String, mac: ByteArray, id: String, keyFile: String, w: Int, h: Int): Int
    external fun stop()

    // Called by name from cast.c (kept in proguard-rules.pro).
    fun onVideo(d: ByteArray, t: Long) = out.video(d, t)
    fun onAudio(d: ByteArray, t: Long) = out.audio(d, t)
    fun onSize(hevc: Boolean, ws: Int, hs: Int, w: Int, h: Int) = if (ws > 0 && hs > 0) out.size(hevc, ws, hs) else out.size(hevc, w, h)
    fun onAudioFormat(ct: Int) = out.audioFormat(ct)
    fun onClient(name: ByteArray, model: ByteArray) = out.client(String(name), String(model))
    fun onReset(why: Int) = out.lost()
    fun onStopped() = out.stopped()
    fun onVolume(db: Float) = out.volume(db)

    companion object { init { System.loadLibrary("cast") } }
}
