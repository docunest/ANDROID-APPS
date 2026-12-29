package com.docunest.hike

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Properties

/** Everything the hike collects. Stays on the phone; `sent` only marks what the parents already have. */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "hike.db", null, 2) {
    companion object {
        private const val FIND = "CREATE TABLE find(id TEXT PRIMARY KEY, item TEXT, t INTEGER, lon REAL, lat REAL, gone INTEGER NOT NULL DEFAULT 0, sent INTEGER NOT NULL DEFAULT 0)"
        @Volatile private var one: Db? = null
        fun get(ctx: Context): Db = one ?: synchronized(this) { one ?: Db(ctx.applicationContext).also { one = it } }
    }

    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE point(t INTEGER PRIMARY KEY, lon REAL, lat REAL, alt REAL, acc REAL, sent INTEGER NOT NULL DEFAULT 0)")
        db.execSQL(FIND)
        db.execSQL("CREATE TABLE photo(id TEXT PRIMARY KEY, t INTEGER, lon REAL, lat REAL, kind TEXT, uri TEXT, sent INTEGER NOT NULL DEFAULT 0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {
        if (a < 2) { db.execSQL("DROP TABLE find"); db.execSQL(FIND) }   // version 1 never left the desk
    }

    fun addPoint(p: Fix) = writableDatabase.insertWithOnConflict("point", null, ContentValues().apply {
        put("t", p.t); put("lon", p.lon); put("lat", p.lat); if (p.alt != null) put("alt", p.alt); put("acc", p.acc)
    }, SQLiteDatabase.CONFLICT_IGNORE)

    private fun points(where: String, args: Array<String>, limit: Int): JSONArray = JSONArray().also { a ->
        readableDatabase.rawQuery("SELECT t,lon,lat,alt,acc FROM point WHERE $where ORDER BY t LIMIT $limit", args).use { c ->
            while (c.moveToNext()) a.put(JSONArray().put(c.getLong(0)).put(r6(c.getDouble(1))).put(r6(c.getDouble(2)))
                .put(if (c.isNull(3)) JSONObject.NULL else Math.round(c.getDouble(3))).put(Math.round(c.getDouble(4))))
        }
    }
    private fun r6(d: Double) = Math.round(d * 1e6) / 1e6
    fun pointsAfter(t: Long) = points("t>?", arrayOf(t.toString()), 50_000)
    fun unsentPoints() = points("sent=0", emptyArray(), 500)
    fun lastPoint(): Fix? = readableDatabase.rawQuery("SELECT t,lon,lat,alt,acc FROM point ORDER BY t DESC LIMIT 1", null).use { c ->
        if (c.moveToFirst()) Fix(c.getLong(0), c.getDouble(1), c.getDouble(2), if (c.isNull(3)) null else c.getDouble(3), c.getDouble(4)) else null
    }
    fun pointsSent(a: JSONArray) = writableDatabase.run {
        beginTransaction()
        try { for (i in 0 until a.length()) execSQL("UPDATE point SET sent=1 WHERE t=?", arrayOf(a.getJSONArray(i).getLong(0))); setTransactionSuccessful() } finally { endTransaction() }
    }

    /** A place on the trail reached (id = item = the place) or something in nature marked with "Radau!" (its own id and spot). */
    fun addFind(id: String, item: String, t: Long, lon: Double?, lat: Double?): Boolean = writableDatabase.insertWithOnConflict("find", null, ContentValues().apply {
        put("id", id); put("item", item); put("t", t); if (lon != null && lat != null) { put("lon", lon); put("lat", lat) }
    }, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    fun dropFind(id: String) = writableDatabase.execSQL("UPDATE find SET gone=1,sent=0 WHERE id=?", arrayOf(id))
    /** [[id, item, t, lon, lat, gone]] as the page and the server read it. */
    fun finds(onlyUnsent: Boolean = false): JSONArray = JSONArray().also { a ->
        readableDatabase.rawQuery("SELECT id,item,t,lon,lat,gone FROM find" + (if (onlyUnsent) " WHERE sent=0" else "") + " ORDER BY t LIMIT 500", null).use { c ->
            while (c.moveToNext()) a.put(JSONArray().put(c.getString(0)).put(c.getString(1)).put(c.getLong(2)).put(if (c.isNull(3)) JSONObject.NULL else c.getDouble(3)).put(if (c.isNull(4)) JSONObject.NULL else c.getDouble(4)).put(c.getInt(5)))
        }
    }
    /** `gone` is part of the match: something removed while its batch was on the way still has to be sent. */
    fun findsSent(a: JSONArray) { for (i in 0 until a.length()) a.getJSONArray(i).let { writableDatabase.execSQL("UPDATE find SET sent=1 WHERE id=? AND gone=?", arrayOf(it.getString(0), it.getInt(5))) } }

    fun addPhoto(id: String, t: Long, at: Fix?, kind: String, uri: String) = writableDatabase.insert("photo", null, ContentValues().apply {
        put("id", id); put("t", t); if (at != null) { put("lon", at.lon); put("lat", at.lat) }; put("kind", kind); put("uri", uri)
    })
    data class Photo(val id: String, val t: Long, val lon: Double?, val lat: Double?, val kind: String, val uri: String)
    fun photos(where: String = "1"): List<Photo> = readableDatabase.rawQuery("SELECT id,t,lon,lat,kind,uri FROM photo WHERE $where ORDER BY t", null).use { c ->
        buildList { while (c.moveToNext()) add(Photo(c.getString(0), c.getLong(1), if (c.isNull(2)) null else c.getDouble(2), if (c.isNull(3)) null else c.getDouble(3), c.getString(4), c.getString(5))) }
    }
    fun photoSent(id: String) = writableDatabase.execSQL("UPDATE photo SET sent=1 WHERE id=?", arrayOf(id))

    fun count(sql: String): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM $sql", null).use { it.moveToFirst(); it.getInt(0) }
}

data class Fix(val t: Long, val lon: Double, val lat: Double, val alt: Double?, val acc: Double) {
    fun metresTo(o: Fix) = metresTo(o.lon, o.lat)
    fun metresTo(lon2: Double, lat2: Double): Double {
        val k = Math.cos(Math.toRadians((lat + lat2) / 2))
        return Math.hypot((lon - lon2) * 111320 * k, (lat - lat2) * 110950)
    }
}

/** hike.env next to the map pack (pushed over adb, never in git): HIKE_URL, HIKE_TOKEN. */
object Cfg {
    fun dir(ctx: Context): File = ctx.getExternalFilesDir(null) ?: ctx.filesDir
    private fun load(ctx: Context) = Properties().apply { runCatching { File(dir(ctx), "hike.env").inputStream().use { load(it) } } }
    fun url(ctx: Context): String? = load(ctx).getProperty("HIKE_URL")?.trim()?.trimEnd('/')
    fun token(ctx: Context): String? = load(ctx).getProperty("HIKE_TOKEN")?.trim()
    fun photoFile(ctx: Context, id: String, small: Boolean = false) = File(File(ctx.filesDir, "photos").apply { mkdirs() }, id + if (small) "-s.jpg" else ".jpg")
}
