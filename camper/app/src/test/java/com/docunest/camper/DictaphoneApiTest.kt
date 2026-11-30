package com.docunest.camper

import com.docunest.camper.dictaphone.Rec
import com.docunest.camper.dictaphone.mergeJson
import com.docunest.camper.dictaphone.parseTranscript
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** REST API helpers: ids, custom metadata merging, transcripts pushed from the Mac. */
class DictaphoneApiTest {
    @Test fun idsMapToFolders() {
        assertEquals("2026-11-30" to "091500", Rec.split("2026-11-30_091500"))
        assertEquals("2026-11-30" to "091500-1", Rec.split("2026-11-30_091500-1"))
        assertNull(Rec.split("../etc/passwd")); assertNull(Rec.split("2026-11-30_09"))
        assertEquals("2026-11-30_091500", Rec.idOf("2026-11-30", "091500"))
    }

    @Test fun customMetadataMergesAndNullRemoves() {
        val m = JSONObject("""{"topic":"route","rating":3,"place":{"name":"Porto","lat":41.1}}""")
        mergeJson(m, JSONObject("""{"rating":5,"topic":null,"place":{"lat":41.15},"tags":["plan"]}"""))
        assertEquals(5, m.getInt("rating")); assertFalse(m.has("topic"))
        assertEquals("Porto", m.getJSONObject("place").getString("name")); assertEquals(41.15, m.getJSONObject("place").getDouble("lat"), 1e-9)
        assertEquals("plan", m.getJSONArray("tags").getString(0))
    }

    @Test fun pushedTranscriptIsCheckedAndLabelled() {
        val (segs, source) = parseTranscript(JSONObject("""{"source":"mac-whisper","segments":[{"start":0,"end":2.5,"text":" Labas ","voice":"Ona"},{"start":3,"end":4,"text":"Ką?"}]}"""))!!
        assertEquals(2, segs.length()); assertEquals("Labas", segs.getJSONObject(0).getString("text")); assertEquals("mac-whisper", source)
        assertTrue(segs.getJSONObject(1).isNull("voice"))
        assertNull(parseTranscript(JSONObject("""{"segments":[{"start":5,"end":2,"text":"x"}]}""")))
        assertNull(parseTranscript(JSONObject("""{"text":"no segments"}""")))
        assertEquals("external", parseTranscript(JSONObject("""{"segments":[]}"""))!!.second)
    }
}
