package com.docunest.hike

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Map tiles: first the offline pack (pack.db, made by tools/tiles.py), then tiles seen online before, then the internet,
 * and with none of these the nearest coarser tile enlarged, so the map is blurry rather than empty.
 */
class Tiles(private val ctx: Context) {
    private val pack: SQLiteDatabase? = runCatching {
        val f = File(Cfg.dir(ctx), "pack.db")
        if (f.exists()) SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) else null
    }.onFailure { Log.e("hike", "pack", it) }.getOrNull()
    private val seen: SQLiteDatabase? = runCatching { ctx.openOrCreateDatabase("seen-tiles.db", 0, null).apply {
        execSQL("CREATE TABLE IF NOT EXISTS tiles(l TEXT,z INT,x INT,y INT,d BLOB,PRIMARY KEY(l,z,x,y)) WITHOUT ROWID")
    } }.getOrNull()
    val packed get() = pack != null

    private fun read(db: SQLiteDatabase?, l: String, z: Int, x: Int, y: Int): ByteArray? =
        db?.rawQuery("SELECT d FROM tiles WHERE l=? AND z=? AND x=? AND y=?", arrayOf(l, "$z", "$x", "$y"))?.use { if (it.moveToFirst()) it.getBlob(0) else null }

    fun get(l: String, z: Int, x: Int, y: Int): ByteArray? {
        read(pack, l, z, x, y)?.let { return it }
        if (l == "dem") return null
        read(seen, l, z, x, y)?.let { return it }
        url(l, z, x, y)?.takeIf { Net.online(ctx) }?.let { u ->
            runCatching { Net.request(u, timeout = 10_000) }.getOrNull()?.takeIf { it.size > 100 }?.let { d ->
                runCatching { seen?.execSQL("INSERT OR REPLACE INTO tiles VALUES(?,?,?,?,?)", arrayOf<Any>(l, z, x, y, d)) }
                return d
            }
        }
        for (up in 1..6) {
            if (z - up < 0) break
            val px = x shr up; val py = y shr up
            val d = read(pack, l, z - up, px, py) ?: read(seen, l, z - up, px, py) ?: continue
            return runCatching { enlarge(d, up, x - (px shl up), y - (py shl up)) }.getOrNull()
        }
        return null
    }

    private fun enlarge(d: ByteArray, up: Int, dx: Int, dy: Int): ByteArray {
        val b = BitmapFactory.decodeByteArray(d, 0, d.size); val s = maxOf(1, b.width shr up)
        val part = Bitmap.createBitmap(b, dx * s, dy * s, s, s); val big = Bitmap.createScaledBitmap(part, 256, 256, true)
        return ByteArrayOutputStream().also { big.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun url(l: String, z: Int, x: Int, y: Int): String? {
        fun ign(path: String, layer: String) = "https://www.ign.es/wmts/$path?layer=$layer&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0&Format=image/jpeg&TileMatrix=$z&TileCol=$x&TileRow=$y"
        return when (l) { "topo" -> ign("mapa-raster", "MTN"); "sat" -> ign("pnoa-ma", "OI.OrthoimageCoverage"); "osm" -> "https://tile.openstreetmap.org/$z/$x/$y.png"; else -> null }
    }
}
