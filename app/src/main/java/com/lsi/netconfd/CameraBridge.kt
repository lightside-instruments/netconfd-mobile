package com.lsi.netconfd

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal object CameraBridge {
    const val REAR = 1
    const val FRONT = 2
    private class Grant(val context: Application, val lenses: Int)
    @Volatile private var grant: Grant? = null
    private val handler by lazy {
        Handler(HandlerThread("NETCONF camera").apply { start() }.looper)
    }

    fun share(context: Application, lenses: Int) {
        grant = if (lenses == 0) null else Grant(context, lenses)
        NativeAgent.shareCameras(lenses)
    }

    private fun cameraId(manager: CameraManager, lens: Int): String? {
        val facing = if (lens == FRONT) CameraCharacteristics.LENS_FACING_FRONT
                     else CameraCharacteristics.LENS_FACING_BACK
        return manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == facing
        }
    }

    fun available(context: Context, lens: Int) = runCatching {
        cameraId(context.getSystemService(CameraManager::class.java), lens) != null
    }.getOrDefault(false)

    // Called on the NETCONF worker. Keep callbacks off both that thread and the UI.
    @JvmStatic fun capture(lens: Int): ByteArray? {
        val access = grant ?: return null
        if (access.lenses and lens == 0) return null
        val context = access.context
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return null
        val manager = context.getSystemService(CameraManager::class.java)
        val id = cameraId(manager, lens) ?: return null
        val info = manager.getCameraCharacteristics(id)
        val size = info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
            ?.getOutputSizes(ImageFormat.JPEG)?.minByOrNull { abs(it.width * it.height - 1280 * 720) }
            ?: return null
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1)
        val done = CountDownLatch(1)
        var jpeg: ByteArray? = null
        var opened: CameraDevice? = null
        fun valid() = grant === access && done.count > 0 && NativeAgent.agentStatus() == 2
        try {
            reader.setOnImageAvailableListener({ source ->
                try {
                    if (valid()) source.acquireNextImage()?.use { image ->
                        val buffer = image.planes[0].buffer
                        if (buffer.remaining() <= 4 * 1024 * 1024)
                            jpeg = ByteArray(buffer.remaining()).also { buffer.get(it) }
                    }
                } catch (_: IllegalStateException) {
                    // A disconnected camera can invalidate a pending image.
                } finally {
                    done.countDown()
                }
            }, handler)
            if (!valid()) return null
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onDisconnected(device: CameraDevice) { device.close(); done.countDown() }
                override fun onError(device: CameraDevice, error: Int) = onDisconnected(device)
                override fun onOpened(device: CameraDevice) {
                    opened = device
                    if (!valid()) return onDisconnected(device)
                    runCatching {
                        val surface = reader.surface
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                            addTarget(surface)
                            set(CaptureRequest.JPEG_QUALITY, 85.toByte())
                            set(CaptureRequest.JPEG_ORIENTATION, info[CameraCharacteristics.SENSOR_ORIENTATION])
                        }.build()
                        @Suppress("DEPRECATION")
                        device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigureFailed(session: CameraCaptureSession) = done.countDown()
                            override fun onConfigured(session: CameraCaptureSession) {
                                if (!valid()) return done.countDown()
                                runCatching {
                                    session.capture(request, object : CameraCaptureSession.CaptureCallback() {
                                        override fun onCaptureFailed(session: CameraCaptureSession,
                                            request: CaptureRequest, failure: CaptureFailure) = done.countDown()
                                    }, handler)
                                }.onFailure { done.countDown() }
                            }
                        }, handler)
                    }.onFailure { done.countDown() }
                }
            }, handler)
            return if (done.await(5, TimeUnit.SECONDS) && grant === access) jpeg else null
        } finally {
            done.countDown()
            val closed = CountDownLatch(1)
            handler.post {
                try {
                    opened?.close()
                    reader.close()
                } finally {
                    closed.countDown()
                }
            }
            // An unfiltered get may open the other camera immediately.
            closed.await(1, TimeUnit.SECONDS)
        }
    }
}
