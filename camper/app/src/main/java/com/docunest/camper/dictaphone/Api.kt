package com.docunest.camper.dictaphone

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder

/**
 * REST API for the Mac (or any device on the camper network), served by HttpServer under
 * /api/dictaphone/v1. Recording ids look like "2026-11-30_091500" (date_time of the first sound).
 *
 *   GET    /status                         recorder status (same as the screen)
 *   GET    /recordings?since=&until=&other=include|only|exclude&limit=   newest first
 *   GET    /recordings/<id>                full metadata: times, speech spans, transcript segments, custom
 *   GET    /recordings/<id>/audio          .m4a (Range supported)
 *   GET    /recordings/<id>/transcript     plain text with clock times
 *   PATCH  /recordings/<id>                {"custom": {...}} merged (null removes a key);
 *                                          {"transcript": {"segments": [{start,end,text,voice?}], "source": "mac-whisper"}} replaces it
 *   DELETE /recordings/<id>                to trash (purged after 7 days); ?hard=1 deletes now
 *   POST   /recordings/<id>/keep           an other-voice (TV) recording becomes a normal one and is transcribed
 *
 * Reading is open on the camper network, like the screen. Changes need the key shown on the
 * Dictaphone screen ("Mac access"): header "Authorization: Bearer <key>".
 */
class Api(private val d: Dictaphone) {
    class Resp(val code: Int, val type: String = "application/json", val body: ByteArray = ByteArray(0), val file: File? = null)

    private fun json(code: Int, j: Any) = Resp(code, body = j.toString().toByteArray())
    private fun err(code: Int, msg: String) = json(code, JSONObject().put("error", msg))

    fun handle(method: String, rawPath: String, auth: String?, body: ByteArray): Resp {
        val path = rawPath.substringBefore("?").removePrefix("/api/dictaphone/v1").trimEnd('/')
        val q = query(rawPath)
        val parts = path.trimStart('/').split("/").filter { it.isNotEmpty() }.map { URLDecoder.decode(it, "UTF-8") }
        val write = method != "GET" && method != "HEAD"
        if (write && !d.apiKeyOk(auth?.removePrefix("Bearer ")?.trim())) return err(401, "key required: Authorization: Bearer <key from the Z1 Dictaphone screen>")
        return runCatching {
            when {
                parts == listOf("status") && method == "GET" -> json(200, d.status())
                parts == listOf("recordings") && method == "GET" -> json(200, JSONObject().put("recordings", d.listApi(
                    since = q["since"], until = q["until"], other = q["other"] ?: "include", limit = q["limit"]?.toIntOrNull() ?: 200)))
                parts.size >= 2 && parts[0] == "recordings" -> recording(method, parts[1], parts.getOrNull(2), q, body)
                else -> err(404, "unknown endpoint")
            }
        }.getOrElse { err(500, it.message ?: it.toString()) }
    }

    private fun recording(method: String, id: String, sub: String?, q: Map<String, String>, body: ByteArray): Resp {
        val rec = d.find(id) ?: return err(404, "no recording $id")
        return when {
            sub == null && method == "GET" -> json(200, d.metaApi(rec))
            sub == "audio" && method == "GET" -> rec.audio.takeIf { it.exists() }?.let { Resp(200, "audio/mp4", file = it) } ?: err(404, "no audio")
            sub == "transcript" && method == "GET" -> Resp(200, "text/plain; charset=utf-8", rec.txt.takeIf { it.exists() }?.readBytes() ?: ByteArray(0))
            sub == null && method == "PATCH" -> {
                val j = JSONObject(String(body, Charsets.UTF_8))
                json(200, d.patch(rec, j.optJSONObject("custom"), j.optJSONObject("transcript")))
            }
            sub == null && method == "DELETE" -> json(200, d.delete(rec, hard = q["hard"] == "1"))
            sub == "keep" && method == "POST" -> json(200, d.keep(rec.legacyId))
            else -> err(405, "not allowed")
        }
    }

    private fun query(raw: String): Map<String, String> = raw.substringAfter("?", "").split("&").filter { it.contains("=") }
        .associate { URLDecoder.decode(it.substringBefore("="), "UTF-8") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
}

/** Where one recording's files are. */
class Rec(val id: String, val dir: File, val base: String, val where: String) {
    val json get() = File(dir, "$base.json")
    val audio get() = File(dir, "$base.m4a")
    val txt get() = File(dir, "$base.txt")
    /** The id the screen uses ("2026-11-30/091500", "_maybe/…"). */
    val legacyId get() = (if (where == "maybe") "_maybe/" else "") + "${dir.name}/$base"

    companion object {
        /** "2026-11-30_091500" ↔ folder 2026-11-30, files 091500.* */
        fun split(id: String): Pair<String, String>? {
            val m = Regex("^(\\d{4}-\\d{2}-\\d{2})_(\\d{6}(?:-\\d+)?)$").find(id) ?: return null
            return m.groupValues[1] to m.groupValues[2]
        }
        fun idOf(date: String, base: String) = "${date}_$base"
    }
}

/** Merges [patch] into [into]: null removes a key, objects merge recursively, anything else replaces. */
fun mergeJson(into: JSONObject, patch: JSONObject): JSONObject {
    for (k in patch.keys()) {
        val v = patch.get(k)
        when {
            v == JSONObject.NULL -> into.remove(k)
            v is JSONObject && into.optJSONObject(k) != null -> mergeJson(into.getJSONObject(k), v)
            else -> into.put(k, v)
        }
    }
    return into
}

/** A transcript pushed from outside (e.g. a bigger Whisper on the Mac): checked and normalized, or an error. */
fun parseTranscript(t: JSONObject): Pair<JSONArray, String>? {
    val segs = t.optJSONArray("segments") ?: return null
    val out = JSONArray()
    for (i in 0 until segs.length()) {
        val s = segs.optJSONObject(i) ?: return null
        val start = s.optDouble("start", Double.NaN); val end = s.optDouble("end", Double.NaN)
        if (start.isNaN() || end.isNaN() || end < start || start < 0) return null
        out.put(JSONObject().put("start", start).put("end", end).put("text", s.optString("text").trim())
            .put("voice", s.opt("voice")?.takeIf { it is String } ?: JSONObject.NULL))
    }
    val source = t.optString("source", "external").take(40).ifBlank { "external" }
    return out to source
}
