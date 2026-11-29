package za.co.lockwatch

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.WindowManager
import java.io.File

/**
 * Invisible screen that snaps one front-camera photo and closes itself.
 * (Android only lets an app use the camera while one of its screens is open.)
 */
class PhotoActivity : Activity() {

    companion object {
        fun launch(c: Context) {
            if (c.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                Store.debug(c, "photo skipped: camera permission not given")
                return
            }
            try {
                c.startActivity(
                    Intent(c, PhotoActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                )
            } catch (e: Exception) {
                Store.debug(c, "photo launch failed: ${e.message}")
            }
        }
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var cam: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var jpeg: ImageReader? = null
    private var preview: ImageReader? = null
    @Volatile private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )
        val t = HandlerThread("lw-cam").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        handler = h
        h.post {
            try { open() } catch (e: Exception) { fail("open: ${e.message}") }
        }
        Handler(Looper.getMainLooper()).postDelayed({ if (!finished) fail("timeout") }, 7000)
    }

    private fun open() {
        val h = handler ?: return
        val cm = getSystemService(CameraManager::class.java) ?: return fail("no camera service")
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_FRONT
        } ?: return fail("no front camera")
        val ch = cm.getCameraCharacteristics(id)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fail("no stream map")

        val js = map.getOutputSizes(ImageFormat.JPEG).sortedBy { it.width * it.height }
        if (js.isEmpty()) return fail("no jpeg sizes")
        val jsz = js.lastOrNull { it.width * it.height <= 2_800_000 } ?: js.first()
        val ps = map.getOutputSizes(ImageFormat.YUV_420_888).sortedBy { it.width * it.height }
        if (ps.isEmpty()) return fail("no preview sizes")
        val psz = ps.firstOrNull { it.width >= 320 } ?: ps.first()

        val pr = ImageReader.newInstance(psz.width, psz.height, ImageFormat.YUV_420_888, 3)
        preview = pr
        pr.setOnImageAvailableListener({ r ->
            try { r.acquireLatestImage()?.close() } catch (_: Exception) {}
        }, h)

        val jr = ImageReader.newInstance(jsz.width, jsz.height, ImageFormat.JPEG, 2)
        jpeg = jr
        jr.setOnImageAvailableListener({ r ->
            try {
                val img = r.acquireLatestImage()
                if (img != null) {
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    img.close()
                    save(bytes)
                }
            } catch (e: Exception) {
                fail("read: ${e.message}")
            }
        }, h)

        val orient = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    cam = d
                    try { configure(d, pr, jr, orient) } catch (e: Exception) { fail("config: ${e.message}") }
                }
                override fun onDisconnected(d: CameraDevice) { fail("camera disconnected") }
                override fun onError(d: CameraDevice, error: Int) { fail("camera error $error") }
            }, h)
        } catch (e: SecurityException) {
            fail("no camera permission")
        }
    }

    private fun configure(d: CameraDevice, pr: ImageReader, jr: ImageReader, orient: Int) {
        @Suppress("DEPRECATION")
        d.createCaptureSession(listOf(pr.surface, jr.surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                session = s
                try {
                    val rq = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    rq.addTarget(pr.surface)
                    rq.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    s.setRepeatingRequest(rq.build(), null, handler)
                    // Let exposure settle so the face isn't dark.
                    handler?.postDelayed({ shoot(d, s, jr, orient) }, 1000)
                } catch (e: Exception) {
                    fail("preview: ${e.message}")
                }
            }

            override fun onConfigureFailed(s: CameraCaptureSession) { fail("configure failed") }
        }, handler)
    }

    private fun shoot(d: CameraDevice, s: CameraCaptureSession, jr: ImageReader, orient: Int) {
        if (finished) return
        try {
            val rq = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            rq.addTarget(jr.surface)
            rq.set(CaptureRequest.JPEG_ORIENTATION, orient)
            rq.set(CaptureRequest.JPEG_QUALITY, 85.toByte())
            s.capture(rq.build(), null, handler)
        } catch (e: Exception) {
            fail("capture: ${e.message}")
        }
    }

    private fun save(bytes: ByteArray) {
        val dir = File(filesDir, "photos").apply { mkdirs() }
        val f = File(dir, "${System.currentTimeMillis()}.jpg")
        f.writeBytes(bytes)
        val path = f.absolutePath
        runOnUiThread {
            val svc = WatchService.instance
            if (svc != null) svc.onPhoto(path) else Store.attachToLatest(this, path)
        }
        finishUp()
    }

    private fun fail(msg: String) {
        Store.debug(this, "photo failed: $msg")
        finishUp()
    }

    @Synchronized
    private fun finishUp() {
        if (finished) return
        finished = true
        try { session?.close() } catch (_: Exception) {}
        try { cam?.close() } catch (_: Exception) {}
        val h = handler
        val closeReaders = Runnable {
            try { preview?.close() } catch (_: Exception) {}
            try { jpeg?.close() } catch (_: Exception) {}
            thread?.quitSafely()
        }
        if (h != null) h.postDelayed(closeReaders, 300) else closeReaders.run()
        runOnUiThread {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onDestroy() {
        if (!finished) finishUp()
        super.onDestroy()
    }
}
