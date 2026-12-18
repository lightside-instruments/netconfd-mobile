package com.lsi.netconfd

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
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

    private fun calibration(info: CameraCharacteristics) =
        when (info[CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION]) {
            CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> 1
            CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> 2
            else -> 0
        }

    fun available(context: Context, lens: Int) = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        val id = cameraId(manager, lens) ?: return false
        val info = manager.getCameraCharacteristics(id)
        val sizes = info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
            ?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            .filter { it.width.toLong() * it.height <= 24_000_000 }
            .distinct().sortedByDescending { it.width * it.height }
        val quality = calibration(info)
        val canSetDistance = quality != 0 && info[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
            ?.contains(CaptureRequest.CONTROL_AF_MODE_OFF) == true &&
            CaptureRequest.LENS_FOCUS_DISTANCE in info.availableCaptureRequestKeys
        val minimum = if (canSetDistance)
            minimumFocusMm(info[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE]) else 0
        NativeAgent.cameraFocusRange(lens, quality, minimum)
        NativeAgent.cameraResolutions(lens, sizes.joinToString(" ") { "${it.width}x${it.height}" })
        sizes.isNotEmpty()
    }.getOrDefault(false)

    private fun CaptureRequest.Builder.configure(info: CameraCharacteristics, focus: Int, focusMm: Int,
                                                  iso: Int, shutterUs: Int, zoomPercent: Int) {
        if (focus >= 0) {
            val nearest = requireNotNull(info[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE])
            require(nearest > 0 && info[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
                ?.contains(CaptureRequest.CONTROL_AF_MODE_OFF) == true)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            val distance = if (focusMm >= 0) focusDiopters(focusMm) else nearest * focus / 1000f
            set(CaptureRequest.LENS_FOCUS_DISTANCE, distance)
        }
        if (iso > 0) {
            val nanos = shutterUs * 1000L
            require(info[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true)
            require(info[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE]?.contains(iso) == true)
            require(info[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE]?.contains(nanos) == true)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, nanos)
        }
        if (zoomPercent > 100) {
            val zoom = zoomPercent / 100f
            require(zoom <= requireNotNull(info[CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM]))
            val sensor = requireNotNull(info[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE])
            val dx = (sensor.width() - (sensor.width() / zoom).toInt()) / 2
            val dy = (sensor.height() - (sensor.height() / zoom).toInt()) / 2
            set(CaptureRequest.SCALER_CROP_REGION, Rect(sensor).apply { inset(dx, dy) })
        }
    }

    private fun settleFocus(session: CameraCaptureSession, request: CaptureRequest,
                            focus: Int, nearest: Float?, valid: () -> Boolean,
                            capture: () -> Unit, fail: () -> Unit) {
        val lens = ManualFocus(focus)
        session.setRepeatingRequest(request, object : CameraCaptureSession.CaptureCallback() {
            private var finished = false

            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest,
                                            result: TotalCaptureResult) {
                if (finished || !valid()) return
                val moving = result[CaptureResult.LENS_STATE] == CaptureResult.LENS_STATE_MOVING
                val position = focusPosition(result[CaptureResult.LENS_FOCUS_DISTANCE], nearest)
                if (!lens.ready(android.os.SystemClock.elapsedRealtime(), moving, position)) return
                finished = true
                runCatching {
                    session.stopRepeating()
                    capture()
                }.onFailure { fail() }
            }

            override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest,
                                         failure: CaptureFailure) {
                if (!finished) {
                    finished = true
                    fail()
                }
            }
        }, handler)
    }

    // Called on the NETCONF worker. Keep callbacks off both that thread and the UI.
    @JvmStatic fun capture(lens: Int, positionTarget: Int, iso: Int, shutterUs: Int,
                           zoomPercent: Int, width: Int, height: Int, focusMm: Int,
                           observedFocus: IntArray): ByteArray? {
        observedFocus.fill(-1)
        val access = grant ?: return null
        if (access.lenses and lens == 0) return null
        val context = access.context
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return null
        val manager = context.getSystemService(CameraManager::class.java)
        val id = cameraId(manager, lens) ?: return null
        val info = manager.getCameraCharacteristics(id)
        val streams = info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] ?: return null
        val size = streams.getOutputSizes(ImageFormat.JPEG)
            ?.firstOrNull { it.width == width && it.height == height } ?: return null
        val nearest = info[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE]
        val physical = calibration(info) != 0
        val focus = if (focusMm >= 0) {
            if (!physical || nearest == null || focusDiopters(focusMm) > nearest) return null
            focusPosition(focusDiopters(focusMm), nearest) ?: return null
        } else positionTarget
        val previewSize = if (focus >= 0) {
            streams.getOutputSizes(ImageFormat.YUV_420_888)
                ?.minByOrNull { abs(it.width * it.height - 640 * 480) } ?: return null
        } else null
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1)
        var preview: ImageReader? = null
        val done = CountDownLatch(1)
        // The JPEG and metadata callbacks can arrive in either order.
        val metadata = CountDownLatch(1)
        var position = -1
        var distanceMm = -1
        var jpeg: ByteArray? = null
        var opened: CameraDevice? = null
        fun valid() = grant === access && done.count > 0 && NativeAgent.agentStatus() == 2
        try {
            val warmup = previewSize?.let {
                ImageReader.newInstance(it.width, it.height, ImageFormat.YUV_420_888, 2)
            }
            preview = warmup
            warmup?.setOnImageAvailableListener({ source ->
                // Only the focus metadata is used. Discard the preview pixels.
                try { source.acquireLatestImage()?.close() } catch (_: IllegalStateException) {
                    // Reader closed while a callback was queued.
                }
            }, handler)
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
                            configure(info, focus, focusMm, iso, shutterUs, zoomPercent)
                            addTarget(surface)
                            set(CaptureRequest.JPEG_QUALITY, 85.toByte())
                            set(CaptureRequest.JPEG_ORIENTATION, info[CameraCharacteristics.SENSOR_ORIENTATION])
                        }.build()
                        @Suppress("DEPRECATION")
                        device.createCaptureSession(listOfNotNull(surface, warmup?.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigureFailed(session: CameraCaptureSession) = done.countDown()
                            private fun takePhoto(session: CameraCaptureSession) {
                                if (!valid()) return done.countDown()
                                runCatching {
                                    session.capture(request, object : CameraCaptureSession.CaptureCallback() {
                                        override fun onCaptureCompleted(session: CameraCaptureSession,
                                            request: CaptureRequest, result: TotalCaptureResult) {
                                            val reported = result[CaptureResult.LENS_FOCUS_DISTANCE]
                                            position = focusPosition(reported, nearest) ?: -1
                                            if (physical) distanceMm = observedFocusMm(reported)
                                            metadata.countDown()
                                        }
                                        override fun onCaptureFailed(session: CameraCaptureSession,
                                            request: CaptureRequest, failure: CaptureFailure) = done.countDown()
                                    }, handler)
                                }.onFailure { done.countDown() }
                            }

                            override fun onConfigured(session: CameraCaptureSession) {
                                if (!valid()) return done.countDown()
                                if (warmup == null) return takePhoto(session)
                                runCatching {
                                    // Keep auto exposure during warmup so a long shutter
                                    // does not delay lens positioning by several seconds.
                                    val start = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        configure(info, focus, focusMm, 0, 0, zoomPercent)
                                        addTarget(warmup.surface)
                                    }.build()
                                    settleFocus(session, start, focus, nearest, ::valid,
                                        { takePhoto(session) }, { done.countDown() })
                                }.onFailure { done.countDown() }
                            }
                        }, handler)
                    }.onFailure { done.countDown() }
                }
            }, handler)
            if (!done.await(5, TimeUnit.SECONDS) || jpeg == null) return null
            if (metadata.await(250, TimeUnit.MILLISECONDS)) {
                observedFocus[0] = position
                observedFocus[1] = distanceMm
            }
            return if (grant === access) jpeg else null
        } finally {
            done.countDown()
            val closed = CountDownLatch(1)
            handler.post {
                try {
                    opened?.close()
                    preview?.close()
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
