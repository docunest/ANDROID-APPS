package com.docunest.hike

import android.annotation.SuppressLint
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import java.util.concurrent.Executors

/**
 * Big buttons: white = photo, red = video (tap again to stop). The Z1's camera key works too. Originals go to the phone's
 * Pictures/Zygis and Movies/Zygis (they survive uninstalling the app) with the place written in; a small copy goes to the map.
 */
class CameraActivity : ComponentActivity() {
    private lateinit var view: PreviewView; private lateinit var shot: Button; private lateinit var film: Button; private lateinit var clock: TextView; private lateinit var thumb: ImageView
    private var cam: ProcessCameraProvider? = null; private var front = false; private var photo: ImageCapture? = null; private var video: VideoCapture<Recorder>? = null; private var rec: Recording? = null; private var busy = false
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val d = resources.displayMetrics.density; fun dp(n: Int) = (n * d).toInt()
        fun round(t: String, fill: Int, size: Int, act: () -> Unit) = Button(this).apply {
            text = t; textSize = size / 3.2f; setTextColor(Color.WHITE); setPadding(0, 0, 0, 0); minWidth = 0; minHeight = 0; stateListAnimator = null
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill); setStroke(dp(4), Color.WHITE) }; setOnClickListener { act() }
        }
        view = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FIT_CENTER }
        shot = round("📷", 0xFFEEEEEE.toInt(), 88) { takePhoto() }; film = round("🎬", 0xFFE53935.toInt(), 72) { toggleVideo() }
        clock = TextView(this).apply { textSize = 22f; setTextColor(Color.WHITE); setBackgroundColor(0xAAE53935.toInt()); setPadding(dp(14), dp(4), dp(14), dp(4)); visibility = View.GONE }
        thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setOnClickListener { finish() } }
        fun at(w: Int, h: Int, g: Int, l: Int, t: Int, r: Int, bt: Int) = FrameLayout.LayoutParams(w, h, g).apply { setMargins(dp(l), dp(t), dp(r), dp(bt)) }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); addView(view)
            addView(shot, at(dp(88), dp(88), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 0, 0, 26)); addView(film, at(dp(72), dp(72), Gravity.BOTTOM or Gravity.END, 0, 0, 26, 34))
            addView(thumb, at(dp(64), dp(64), Gravity.BOTTOM or Gravity.START, 26, 0, 0, 38)); addView(clock, at(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, 20, 0, 0))
            addView(round("✕", 0x88000000.toInt(), 54) { finish() }, at(dp(54), dp(54), Gravity.TOP or Gravity.START, 14, 14, 0, 0))
            addView(round("🔄", 0x88000000.toInt(), 54) { if (rec == null) { front = !front; bind(false) } }, at(dp(54), dp(54), Gravity.TOP or Gravity.END, 0, 14, 14, 0))
        })
        ProcessCameraProvider.getInstance(this).let { f -> f.addListener({ cam = runCatching { f.get() }.onFailure { fail(it) }.getOrNull(); bind(false) }, mainExecutor) }
    }

    /** Preview plus either photo or video: the Z1's camera can't do all three at once. */
    private fun bind(forVideo: Boolean): Boolean {
        val c = cam ?: return false; c.unbindAll()
        val p = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }; val sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        return runCatching {
            if (forVideo) {
                video = VideoCapture.withOutput(Recorder.Builder().setTargetVideoEncodingBitRate(8_000_000).setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD))).build()); photo = null
                c.bindToLifecycle(this, sel, p, video)
            } else {
                photo = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(92).build(); video = null
                c.bindToLifecycle(this, sel, p, photo)
            }
            true
        }.onFailure { fail(it) }.getOrDefault(false)
    }

    private fun values(name: String, type: String, dir: String) = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, type); put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Zygis") }
    private fun here(): Fix? = TrackService.fix?.takeIf { System.currentTimeMillis() - it.t < 180_000 }

    private fun takePhoto() {
        val ic = photo ?: return; if (busy) return; busy = true; shot.alpha = 0.4f
        val t = System.currentTimeMillis(); val at = here(); val id = "p$t"
        val meta = ImageCapture.Metadata().apply { isReversedHorizontal = front; at?.let { f -> location = Location("gps").apply { latitude = f.lat; longitude = f.lon; f.alt?.let { altitude = it } } } }
        val out = ImageCapture.OutputFileOptions.Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values("zygis-$t.jpg", "image/jpeg", "Pictures")).setMetadata(meta).build()
        ic.takePicture(out, io, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) { r.savedUri?.let { keep(id, t, at, "photo", it) { photoBitmap(it) } }; ready() }
            override fun onError(e: ImageCaptureException) { fail(e); ready() }
        })
    }
    private fun ready() = runOnUiThread { busy = false; shot.alpha = 1f }

    @SuppressLint("MissingPermission")
    private fun toggleVideo() {
        rec?.let { it.stop(); return }
        if (busy) return
        if (android.os.StatFs(filesDir.path).availableBytes < 700_000_000L) { clock.text = "Telefone nebėra vietos"; clock.visibility = View.VISIBLE; return }
        if (!bind(true)) return
        busy = true; val t = System.currentTimeMillis(); val at = here(); val began = SystemClock.elapsedRealtime()
        val o = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values("zygis-$t.mp4", "video/mp4", "Movies")).build()
        val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        rec = video!!.output.prepareRecording(this, o).apply { if (mic) withAudioEnabled() }.start(mainExecutor) { e ->
            when (e) {
                is VideoRecordEvent.Start -> { filming = true; window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); film.text = "⏹"; shot.visibility = View.INVISIBLE; clock.visibility = View.VISIBLE }
                is VideoRecordEvent.Status -> { val s = (SystemClock.elapsedRealtime() - began) / 1000; clock.text = "● %d:%02d".format(s / 60, s % 60) }
                is VideoRecordEvent.Finalize -> {
                    filming = false; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (hasWindowFocus()) Screen.touched(this)   // a full minute after the film
                    rec = null; busy = false; film.text = "🎬"; shot.visibility = View.VISIBLE; clock.visibility = View.GONE
                    if (e.hasError() && e.outputResults.outputUri == Uri.EMPTY) fail(RuntimeException("video ${e.error}"))
                    else { val u = e.outputResults.outputUri; io.execute { keep("v$t", t, at, "video", u) { MediaMetadataRetriever().run { setDataSource(this@CameraActivity, u); getFrameAtTime(0).also { release() } } } } }
                    if (!isFinishing && !isDestroyed) bind(false)
                }
            }
        }
    }

    private fun photoBitmap(u: Uri): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) }
        o.inJustDecodeBounds = false; o.inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(o.outWidth, o.outHeight) / 1280)); val b = contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val r = contentResolver.openInputStream(u)!!.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }
        val deg = when (r) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        return if (deg == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg) }, true)
    }
    private fun keep(id: String, t: Long, at: Fix?, kind: String, uri: Uri, load: () -> Bitmap?) {
        Db.get(this).addPhoto(id, t, at, kind, uri.toString())   // first, so a failed preview never hides the photo
        runCatching {
            val b = load() ?: return
            fun save(max: Int, small: Boolean): Bitmap { val k = minOf(1f, max.toFloat() / maxOf(b.width, b.height)); val s = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true); val f = Cfg.photoFile(this, id, small); val tmp = java.io.File(f.path + ".tmp"); tmp.outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 76, it) }; tmp.renameTo(f); return s }
            save(1280, false); val s = save(240, true); runOnUiThread { thumb.setImageBitmap(s) }
        }.onFailure { Log.e("hike", "thumb", it) }
        Sync.soon()
    }

    private fun fail(e: Throwable) { Log.e("hike", "camera", e); runOnUiThread { clock.text = "Kamera neveikia, bandyk dar kartą"; clock.visibility = View.VISIBLE } }
    override fun onKeyDown(k: Int, e: KeyEvent): Boolean = if (k == KeyEvent.KEYCODE_CAMERA || k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) { if (e.repeatCount == 0) { if (rec != null) toggleVideo() else takePhoto() }; true } else super.onKeyDown(k, e)
    override fun onUserInteraction() = Screen.touched(this)
    override fun onResume() { super.onResume(); Screen.touched(this) }
    override fun onPause() { Screen.left(this); super.onPause() }
    override fun onStart() { super.onStart(); open = true }
    @Suppress("DEPRECATION") override fun onWindowFocusChanged(f: Boolean) {
        super.onWindowFocusChanged(f)
        if (f) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
    override fun onDestroy() { open = false; filming = false; super.onDestroy() }
    companion object { @Volatile var open = false; @Volatile var filming = false }
    override fun onStop() { rec?.stop(); super.onStop() }
}
