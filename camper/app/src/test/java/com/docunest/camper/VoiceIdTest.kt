package com.docunest.camper

import com.docunest.camper.dictaphone.Span
import com.docunest.camper.dictaphone.Voice
import com.docunest.camper.dictaphone.VoiceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Family-vs-TV rules. The fingerprints here are synthetic; real ones were checked with the model (see VoiceId). */
class VoiceIdTest {
    private val rnd = Random(3)
    private fun randomVec() = VoiceId.normalize(FloatArray(512) { rnd.nextFloat() * 2 - 1 })
    /** A fingerprint of the same person: the profile plus noise, giving cosine ≈ [sim]. */
    private fun near(base: FloatArray, sim: Double): FloatArray {
        val n = randomVec(); val k = Math.sqrt(1 - sim * sim)
        return VoiceId.normalize(FloatArray(512) { (base[it] * sim + n[it] * k).toFloat() })
    }

    private val ona = Voice("Ona", randomVec(), 21.0, 0)
    private val leonas = Voice("Leonas", randomVec(), 24.0, 0)

    @Test fun windowsSpreadOverTheClip() {
        assertTrue(VoiceId.windows(1000).isEmpty())                          // too short to judge
        assertEquals(listOf(Span(0, 2000)), VoiceId.windows(2000))
        val w = VoiceId.windows(60_000)
        assertEquals(10, w.size); assertEquals(0L, w.first().start); assertEquals(60_000L, w.last().end)
        assertTrue(w.all { it.length == 3000L })
        assertEquals(12, VoiceId.windows(600_000).size)                      // capped: ~6 s of Z1 CPU per clip
    }

    @Test fun familyVoiceIsRecognisedEvenWhenFar() {
        val v = VoiceId.judge(listOf(near(ona.embedding, 0.55), near(ona.embedding, 0.7)), listOf(ona, leonas))
        assertTrue(v.family); assertEquals("Ona", v.voice); assertEquals(2, v.checked)
    }

    @Test fun tvIsOther() {
        val tv = randomVec()
        val v = VoiceId.judge(listOf(near(tv, 0.9), near(tv, 0.8), near(tv, 0.85)), listOf(ona, leonas))
        assertFalse(v.family); assertNull(v.voice); assertTrue(v.score < VoiceId.THRESHOLD)
    }

    @Test fun familyTalkingOverTheTvIsFamily() {
        val tv = randomVec()
        val v = VoiceId.judge(listOf(near(tv, 0.9), near(leonas.embedding, 0.6), near(tv, 0.9)), listOf(ona, leonas))
        assertTrue(v.family); assertEquals("Leonas", v.voice)
    }

    @Test fun withoutVoicesOrFingerprintsNothingIsDropped() {
        assertTrue(VoiceId.judge(listOf(randomVec()), emptyList()).family)
        assertTrue(VoiceId.judge(emptyList(), listOf(ona)).family)
    }

    @Test fun profilesSurviveSavingAndNamesAreHandles() {
        val back = Voice.from(org.json.JSONObject(ona.json().toString()))
        assertEquals("Ona", back.name); assertEquals(1.0, VoiceId.cosine(back.embedding, ona.embedding), 1e-6)
        assertEquals("Ona Maria", Voice.cleanName("  Ona   Maria "))
        assertEquals("Tėtis", Voice.cleanName("Tėtis"))
        assertNull(Voice.cleanName("")); assertNull(Voice.cleanName("<script>"))
    }
}
