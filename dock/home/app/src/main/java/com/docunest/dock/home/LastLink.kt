package com.docunest.dock.home

import android.content.Context
import org.json.JSONObject

/** The last destination given to Waze, from anywhere, to send again as it was (owner, 2026-12-28: Waze missed one). */
object LastLink {
    /** A place without a position (search by name only) has no lat/lng: JSON can't hold "not a number". */
    fun place(title: String, address: String, lat: Double, lng: Double): JSONObject = JSONObject().put("title", title).put("address", address)
        .apply { if (!lat.isNaN() && !lng.isNaN()) put("lat", lat).put("lng", lng) }

    fun keep(c: Context, p: JSONObject) = c.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("lastLink", p.toString()).apply()
    fun get(c: Context): JSONObject? = c.getSharedPreferences("home", Context.MODE_PRIVATE).getString("lastLink", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    fun name(p: JSONObject): String = p.optString("title").ifBlank { p.optString("address") }.ifBlank { "the last destination" }
}
