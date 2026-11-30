package com.docunest.camper.dictaphone

import android.content.res.AssetManager
import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig

/**
 * Voice fingerprints on the Z1 itself (sherpa-onnx + 3D-Speaker CAM++, ~0.5 s per 3 s of audio on the
 * Z1). The model (assets/voice/campplus.onnx, 29 MB) is put into the APK by CI. Nothing leaves the phone.
 * Loaded on first use; if anything is missing, [available] is false and every speech is kept as before.
 */
class Speakers(private val assets: AssetManager) {
    companion object { const val MODEL = "voice/campplus.onnx" }

    @Volatile private var ex: SpeakerEmbeddingExtractor? = null
    @Volatile var error: String? = null; private set

    val available: Boolean get() = load() != null

    @Synchronized private fun load(): SpeakerEmbeddingExtractor? {
        ex?.let { return it }
        if (error != null) return null
        return runCatching {
            assets.open(MODEL).close()
            SpeakerEmbeddingExtractor(assets, SpeakerEmbeddingExtractorConfig(model = MODEL, numThreads = 2))
        }.onFailure { error = "voice model not loaded: ${it.message}"; Log.e(Dictaphone.TAG, "voice model", it) }
            .getOrNull().also { ex = it }
    }

    /** Fingerprint of 16 kHz mono samples (−1..1), normalized; null without a model. */
    @Synchronized fun fingerprint(samples: FloatArray): FloatArray? {
        val e = load() ?: return null
        val s = e.createStream()
        return try {
            s.acceptWaveform(samples, Dictaphone.RATE)
            s.inputFinished()
            if (!e.isReady(s)) null else VoiceId.normalize(e.compute(s))
        } finally { s.release() }
    }
}
