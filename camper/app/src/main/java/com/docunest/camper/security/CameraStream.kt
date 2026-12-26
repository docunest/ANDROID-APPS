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
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Camera test view on the camper Wi-Fi: GET /api/camera/stream?cam=front|back is an MJPEG stream (multipart JPEGs)
 * that any browser shows in an <img>. Only while someone watches; one viewer at a time (a new one, or a live call,
 * takes the camera over). The picture comes as the sensor gives it; /api/camera/info says how to rotate it.
 * No lag over frame rate: only the newest frame waits to be sent, and the socket's send buffer is tiny, so a slow
 * phone gets fewer frames instead of older ones.
 */
class CameraStream(private val ctx: Context) {
    companion object { private const val TAG = "camper-camera"; const val W = 640; const val H = 480 }

    private val cm = ctx.getSystemService(CameraManager::class.java)
    @Volatile private var generation = 0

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

    /** Ends any running stream (a live call needs the camera). */
    fun stopAll() { generation++ }

    /** Blocks while the viewer stays connected; writes the HTTP response itself. */
    @SuppressLint("MissingPermission")
    fun serve(socket: java.net.Socket, out: OutputStream, facing: String) {
        val id = cameraId(facing) ?: run {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
        }
        runCatching { socket.sendBufferSize = 16 * 1024; socket.tcpNoDelay = true }
        val mine = ++generation
        Thread.sleep(300) // let a previous viewer let go of the camera
        val thread = HandlerThread("camera-$facing").apply { start() }
        val handler = Handler(thread.looper)
        val frames = ArrayBlockingQueue<ByteArray>(1)
        var made = 0; var sent = 0; var since = System.currentTimeMillis()
        val reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 3)
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try { val jpg = jpeg(img); made++; frames.clear(); frames.offer(jpg) } finally { img.close() }
        }, handler)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    device = d
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            session = s
                            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(reader.surface)
                                fpsRange(id)?.let { set(android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                            }.build()
                            runCatching { s.setRepeatingRequest(req, null, handler) }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) { Log.e(TAG, "configure failed") }
                    }, handler)
                }
                override fun onDisconnected(d: CameraDevice) { d.close() }
                override fun onError(d: CameraDevice, error: Int) { Log.e(TAG, "camera error $error"); d.close() }
            }, handler)
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=frame\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            Log.i(TAG, "streaming $facing camera")
            var empty = 0
            while (generation == mine) {
                val f = frames.poll(1, TimeUnit.SECONDS)
                if (f == null) { if (++empty > 10) break else continue }
                empty = 0
                out.write("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.size}\r\n\r\n".toByteArray())
                out.write(f); out.write("\r\n".toByteArray()); out.flush(); sent++
                val now = System.currentTimeMillis()
                if (now - since > 10_000) { Log.i(TAG, "$facing: ${made / 10} fps from the camera, ${sent / 10} fps sent"); made = 0; sent = 0; since = now }
            }
        } catch (_: java.io.IOException) { // viewer left
        } finally {
            runCatching { session?.close() }; runCatching { device?.close() }
            reader.close(); thread.quitSafely()
            Log.i(TAG, "stream $facing ended")
        }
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
        for (row in 0 until h) { y.buffer.position(row * y.rowStride); y.buffer.get(nv21, o, w); o += w }
        for (row in 0 until h / 2) for (col in 0 until w / 2) {
            nv21[o++] = v.buffer.get(row * v.rowStride + col * v.pixelStride)
            nv21[o++] = u.buffer.get(row * u.rowStride + col * u.pixelStride)
        }
        return ByteArrayOutputStream().also { YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 60, it) }.toByteArray()
    }
}
