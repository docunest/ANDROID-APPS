package com.docunest.dock.home

import android.app.Application
import org.mapsforge.core.model.Tile
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.layer.cache.InMemoryTileCache
import org.mapsforge.map.layer.renderer.DatabaseRenderer
import org.mapsforge.map.layer.renderer.RendererJob
import org.mapsforge.map.model.DisplayModel
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture
import java.io.ByteArrayOutputStream
import java.io.File

/** Map tiles drawn on the unit from the offline map files: what every map in Car home shows without internet. */
object OfflineTiles {
    private var store: MultiMapDataStore? = null
    private var renderer: DatabaseRenderer? = null
    private var theme: RenderThemeFuture? = null
    private val display by lazy { DisplayModel().apply { setFixedTileSize(256) } }

    /** (Re)opens the files. Cheap: only their headers are read. */
    @Synchronized fun open(app: Application, files: List<File>) {
        if (theme == null) {
            AndroidGraphicFactory.createInstance(app)
            theme = RenderThemeFuture(AndroidGraphicFactory.INSTANCE, MapsforgeThemes.DEFAULT, display).also { Thread(it).start() }
        }
        runCatching { store?.close() }
        val s = MultiMapDataStore(MultiMapDataStore.DataPolicy.DEDUPLICATE); var n = 0
        for (f in files) runCatching { s.addMapDataStore(MapFile(f), false, false); n++ }.onFailure { HomeLog.add("MAPS", "can't read ${f.name}: ${it.message}") }
        store = if (n > 0) s else null
        renderer = store?.let { DatabaseRenderer(it, AndroidGraphicFactory.INSTANCE, InMemoryTileCache(16), null, true, false, null) }
    }

    /** A PNG, or null where no file covers the tile. One at a time: the renderer isn't made for more. */
    @Synchronized fun png(z: Int, x: Int, y: Int): ByteArray? {
        val s = store ?: return null; val r = renderer ?: return null; val t = theme ?: return null
        val tile = Tile(x, y, z.toByte(), 256)
        if (!s.supportsTile(tile)) return null
        val bmp = runCatching { r.executeJob(RendererJob(tile, s, t, display, 1f, false, false)) }.onFailure { HomeLog.add("MAPS", "tile $z/$x/$y: ${it.message}") }.getOrNull() ?: return null
        return ByteArrayOutputStream(24_000).also { AndroidGraphicFactory.getBitmap(bmp).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
