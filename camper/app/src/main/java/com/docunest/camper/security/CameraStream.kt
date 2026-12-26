package com.docunest.camper.security

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Photo fallback of the camera test page (the page's main view is WebRTC video, [LiveCall]): GET /api/camera/frame
 * gives the newest JPEG. The page asks for the next one only after showing the last, so nothing can queue up and
 * fall behind: a slow phone just gets fewer frames. The camera stays open while frames are asked for and closes
 * 5 s after the last request; a live call takes the camera over ([stopAll]).
 */
class CameraStream(private val ctx: Context) {
    companion object { private const val TAG = "camper-camera"; const val W = 960; const val H = 720; private const val IDLE_MS = 5000L }

    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val lock = Object()
    private var facing: String? = null
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile private var latest: ByteArray? = null
    @Volatile private var latestAt = 0L
    @Volatile private var askedAt = 0L
    private var made = 0; private var served = 0; private var since = 0L

    fun cameraId(facing: String): String? = cm.cameraIdList.firstOrNull {
        val f = cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING)
        f == if (facing == "back") CameraCharacteristics.LENS_FACING_BACK else CameraCharacteristics.LENS_FACING_FRONT
    }

    fun info(): JSONObject = JSONObject().put("cameras", JSONArray(cm.cameraIdList.map { id ->
        val c = cm.getCameraCharacteristics(id)
        JSONObject().put("id", id)
            .put("facing", if (c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) "back" else "front")
            .put("rotation", c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0)
    }))

    /** The newest frame of [cam] newer than [afterMs] (waits up to 2 s); opens the camera if needed. */
    fun frame(cam: String, afterMs: Long): Pair<ByteArray, Long>? {
        askedAt = System.currentTimeMillis()
        synchronized(lock) { if (facing != cam) { close(); open(cam) } }
        val until = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < until) {
            val f = latest; val t = latestAt
            if (f != null && t > afterMs) { served++; return f to t }
            Thread.sleep(10)
        }
        return latest?.let { it to latestAt }
    }

    /** A live call needs the camera. */
    fun stopAll() = synchronized(lock) { close() }

    @SuppressLint("MissingPermission")
    private fun open(cam: String) {
        val id = cameraId(cam) ?: return
        facing = cam; latest = null; latestAt = 0
        val t = HandlerThread("camera-$cam").apply { start() }
        thread = t
        val h = Handler(t.looper)
        val r = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 2)
        reader = r
        made = 0; served = 0; since = System.currentTimeMillis()
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
            try { latest = jpeg(img); latestAt = System.currentTimeMillis(); made++ } finally { img.close() }
            val now = System.currentTimeMillis()
            if (now - since > 10_000) { Log.i(TAG, "$cam: ${made / 10} fps from the camera, ${served / 10} fps shown"); made = 0; served = 0; since = now }
            if (now - askedAt > IDLE_MS) h.post { synchronized(lock) { if (facing == cam) close() } }
        }, h)
        cm.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                synchronized(lock) { if (reader !== r) { d.close(); return } ; device = d }
                @Suppress("DEPRECATION")
                d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        synchronized(lock) { if (reader !== r) { s.close(); return }; session = s }
                        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(r.surface)
                            fpsRange(id)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                        }.build()
                        runCatching { s.setRepeatingRequest(req, null, h) }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) { Log.e(TAG, "configure failed") }
                }, h)
            }
            override fun onDisconnected(d: CameraDevice) { d.close() }
            override fun onError(d: CameraDevice, error: Int) { Log.e(TAG, "camera error $error"); d.close() }
        }, h)
        Log.i(TAG, "$cam camera open for photos")
    }

    private fun close() {
        if (facing == null) return
        runCatching { session?.close() }; runCatching { device?.close() }; runCatching { reader?.close() }
        thread?.quitSafely()
        Log.i(TAG, "$facing camera closed")
        session = null; device = null; reader = null; thread = null; facing = null; latest = null
    }

    /** A steady frame rate: the range with the highest minimum (dark rooms otherwise drop to a few fps). */
    private fun fpsRange(id: String): android.util.Range<Int>? =
        cm.getCameraCharacteristics(id).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper <= 30 }?.maxWithOrNull(compareBy({ it.lower }, { it.upper }))

    private fun jpeg(img: Image): ByteArray {
        val w = img.width; val h = img.height
        val nv21 = ByteArray(w * h * 3 / 2)
        val y = img.planes[0]; val u = img.planes[1]; val v = img.planes[2]
        var o = 0
        val yb = y.buffer
        if (y.rowStride == w) { yb.position(0); yb.get(nv21, 0, w * h); o = w * h }
        else for (row in 0 until h) { yb.position(row * y.rowStride); yb.get(nv21, o, w); o += w }
        val vb = v.buffer; val ub = u.buffer
        val vRow = ByteArray(v.rowStride); val uRow = ByteArray(u.rowStride)
        for (row in 0 until h / 2) {
            vb.position(row * v.rowStride); vb.get(vRow, 0, minOf(v.rowStride, vb.remaining()))
            ub.position(row * u.rowStride); ub.get(uRow, 0, minOf(u.rowStride, ub.remaining()))
            for (col in 0 until w / 2) { nv21[o++] = vRow[col * v.pixelStride]; nv21[o++] = uRow[col * u.pixelStride] }
        }
        return ByteArrayOutputStream().also { YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 75, it) }.toByteArray()
    }
}
