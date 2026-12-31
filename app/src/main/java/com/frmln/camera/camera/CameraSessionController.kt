@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.OrientationEventListener
import android.view.Surface
import com.frmln.camera.queue.DevelopQueueCoordinator
import com.frmln.camera.ui.CameraMode
import com.frmln.camera.ui.CameraUiState
import com.frmln.camera.ui.advise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executor
import kotlin.math.abs

@Suppress("TooManyFunctions")
internal class CameraSessionController(
    private val context: Context,
    private val initial: CameraUiState,
    private val store: CaptureStore,
    private val scope: CoroutineScope,
    private val onProgress: (capture: Float, processing: Float) -> Unit = { _, _ -> },
    private val notify: (String, Boolean, Boolean) -> Unit,
) : AutoCloseable {
    private val thread = HandlerThread("frmln-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val manager = checkNotNull(context.getSystemService(CameraManager::class.java))
    private val caps = checkNotNull(initial.capabilities)
    private val c = manager.getCameraCharacteristics(caps.cameraId)
    private val dimensions = checkNotNull(caps.largestRawSize)
    private var state = initial
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private lateinit var preview: Surface

    @Volatile private var closed = false
    private var attempts = 0
    private var degrees = 0
    private val orientation =
        object : OrientationEventListener(context) {
            override fun onOrientationChanged(angle: Int) {
                if (angle >= 0 && abs((angle - degrees + 540) % 360 - 180) > 55) {
                    degrees = ((angle + 45) / 90 * 90) % 360
                }
            }
        }
    private var meter: MeteringRectangle? = null
    private var shot: CaptureStore.Shot? = null
    private var result: TotalCaptureResult? = null
    private var raw: File? = null
    private var stamp = 0L
    private var fired = false
    private var exposure = 10_000_000L
    private var iso = 100

    @Volatile var reading: Pair<Long, Int>? = null
    private var started = 0L
    private var queued: CaptureStore.Shot? = null
    private var writing = 0
    private var triggerFrame = Long.MAX_VALUE

    @Volatile private var previewSize: Pair<Int, Int>? = null

    fun currentPreviewSize(): Pair<Int, Int>? = previewSize

    fun start(texture: SurfaceTexture) {
        val sizes =
            checkNotNull(c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP))
                .getOutputSizes(SurfaceTexture::class.java)
        val sensorW = dimensions.first.toFloat()
        val sensorH = dimensions.second.toFloat()
        val sensorRatio = sensorW / sensorH
        // Camera2 SurfaceTexture sizes are landscape (width >= height); pick full-HD+ matching sensor aspect
        // up to 2048x1536 so portrait 1080p viewfinders render at 1:1+ native pixel sharpness.
        val candidates =
            sizes.filter { it.width <= 2048 && it.height <= 1536 }
                .ifEmpty { sizes.toList() }
        val size =
            candidates.minByOrNull { s ->
                val aspectDiff = abs(s.width.toFloat() / s.height.toFloat() - sensorRatio)
                val aspectBucket = if (aspectDiff < 0.03f) 0 else (aspectDiff * 1000).toInt()
                aspectBucket * 100_000 - s.width * s.height
            } ?: sizes.first()
        previewSize = size.width to size.height
        android.util.Log.i(
            "FRMLN",
            "Camera id=${caps.cameraId} (${caps.focalLengthLabel}) OIS=${caps.supportsOpticalStabilization} " +
                "Preview ${size.width}x${size.height} RAW ${dimensions.first}x${dimensions.second}",
        )
        texture.setDefaultBufferSize(size.width, size.height)
        preview = Surface(texture)
        orientation.enable()
        handler.post { open() }
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        if (closed) return
        runCatching {
            manager.openCamera(
                caps.cameraId,
                executor,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (closed) {
                            camera.close()
                            return
                        }
                        device = camera
                        runCatching { configure(camera) }.onFailure { retry(it) }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        retry(null)
                    }

                    override fun onError(
                        camera: CameraDevice,
                        error: Int,
                    ) {
                        camera.close()
                        retry(null)
                    }
                },
            )
        }.onFailure { retry(it) }
    }

    private fun configure(camera: CameraDevice) {
        val source = ImageReader.newInstance(dimensions.first, dimensions.second, ImageFormat.RAW_SENSOR, 2)
        reader = source
        source.setOnImageAvailableListener({ receive(it) }, handler)
        val outputs = listOf(preview, source.surface).map { OutputConfiguration(it) }
        val callback =
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(active: CameraCaptureSession) {
                    if (closed || device != camera) {
                        active.close()
                        return
                    }
                    session = active
                    attempts = 0
                    notify("", false, false)
                    repeatPreview()
                }

                override fun onConfigureFailed(active: CameraCaptureSession) {
                    retry(null)
                }
            }
        camera.createCaptureSession(
            SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback),
        )
    }

    private fun retry(error: Throwable?) {
        if (closed) return
        android.util.Log.w("FRMLN", "Session lost", error)
        release()
        notify("Camera unavailable", false, false)
        if (attempts < 4) handler.postDelayed({ open() }, 1000L shl attempts++)
    }

    private fun request(still: Boolean = false): CaptureRequest.Builder {
        val type = if (still) CameraDevice.TEMPLATE_STILL_CAPTURE else CameraDevice.TEMPLATE_PREVIEW
        return checkNotNull(device).createCaptureRequest(type).apply {
            addTarget(if (still) checkNotNull(reader).surface else preview)
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, 1)
            applyStabilization()
            val controls = shot?.state ?: state
            val manual = controls.focus >= 0
            set(
                CaptureRequest.CONTROL_AF_MODE,
                when {
                    manual -> 0
                    meter != null -> 1
                    else -> 4
                },
            )
            if (manual) set(CaptureRequest.LENS_FOCUS_DISTANCE, controls.focus)
            meter?.let {
                if (caps.maxAfRegions > 0) set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(it))
                if (caps.maxAeRegions > 0) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it))
            }
            if (c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.contains(controls.wb) == true) {
                set(CaptureRequest.CONTROL_AWB_MODE, controls.wb)
            }
            expose(controls)
        }
    }

    private fun CaptureRequest.Builder.applyStabilization() {
        val oisModes = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        if (oisModes?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) {
            set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
        val eisModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        if (eisModes?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF) == true) {
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }
        val antiBanding = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)
        if (antiBanding?.contains(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO) == true) {
            set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)
        }
    }

    private fun gain(index: Int) = Math.pow(2.0, (index - baseIndex) * (caps.aeCompensationStep ?: 0f).toDouble())

    private var meterStop: Float? = null

    @Volatile var clipped = false

    @Volatile var currentStop: Float? = null
    private var baseIndex = 0

    private fun CaptureRequest.Builder.expose(controls: CameraUiState) {
        if (controls.mode == CameraMode.P || !caps.supportsManualSensor) {
            set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, controls.evIndex)
        } else {
            val time = controls.shutter
            val stops = caps.availableApertures
            val wide = stops.minOrNull() ?: 1f
            val scale = wide / (meterStop ?: wide)
            val auto =
                advise(
                    stops,
                    iso * exposure.toDouble() / time * gain(controls.evIndex) * scale * scale,
                    checkNotNull(caps.sensitivityRange),
                    stops.getOrNull(controls.stop)?.takeUnless {
                        controls.autoStop && controls.mode == CameraMode.S
                    },
                )
            clipped = controls.mode == CameraMode.S && auto.clipped
            set(CaptureRequest.CONTROL_AE_MODE, 0)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
            set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(time, 33_333_333L))
            set(
                CaptureRequest.SENSOR_SENSITIVITY,
                if (controls.mode == CameraMode.S) controls.fixedIso ?: auto.iso else controls.sensitivity,
            )
            if (caps.hasVariableAperture) {
                set(
                    CaptureRequest.LENS_APERTURE,
                    auto.stop,
                )
            }
        }
    }

    private val feedback =
        object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                s: CameraCaptureSession,
                q: CaptureRequest,
                r: TotalCaptureResult,
            ) {
                if (s != session) return
                currentStop = r.get(CaptureResult.LENS_APERTURE)
                if (q.get(CaptureRequest.CONTROL_AE_MODE) != 0) {
                    meterStop = currentStop
                    baseIndex = q.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION) ?: 0
                    exposure = r.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: exposure
                    iso = r.get(CaptureResult.SENSOR_SENSITIVITY) ?: iso
                }
                val time = r.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                val sensitivity = r.get(CaptureResult.SENSOR_SENSITIVITY)
                if (time != null && sensitivity != null) reading = time to sensitivity
                if (q.tag === shot && shot != null) triggerFrame = r.frameNumber
                val ready = !fired && r.frameNumber >= triggerFrame
                if (ready && r.get(CaptureResult.CONTROL_AE_STATE) !in listOf(1, 5) &&
                    r.get(CaptureResult.CONTROL_AF_STATE) !in listOf(1, 3)
                ) {
                    fire()
                }
            }
        }

    private fun repeatPreview() {
        runCatching { session?.setRepeatingRequest(request().build(), feedback, handler) }.onFailure { retry(it) }
    }

    @Volatile private var pendingUpdate: CameraUiState? = null
    private val applyPendingUpdate =
        Runnable {
            val latest = pendingUpdate ?: return@Runnable
            state = latest
            if (session != null && shot == null) repeatPreview()
        }

    fun update(value: CameraUiState) {
        pendingUpdate = value
        handler.removeCallbacks(applyPendingUpdate)
        handler.post(applyPendingUpdate)
    }

    private val resumeContinuousFocus =
        Runnable {
            if (closed || session == null) return@Runnable
            if (meter != null && shot == null) {
                runCatching {
                    if (state.focus < 0) {
                        val cancel = request().apply { set(CaptureRequest.CONTROL_AF_TRIGGER, 2) }
                        session?.capture(cancel.build(), feedback, handler)
                    }
                    meter = null
                    repeatPreview()
                }.onFailure { retry(it) }
            }
        }

    fun focus(
        u: Float,
        v: Float,
    ) {
        handler.post {
            val a = caps.activeArray ?: return@post
            if (session == null || shot != null) return@post
            val side = minOf(a.width, a.height) / 12
            val (x, y) =
                when (caps.sensorOrientationDeg) {
                    90 -> v to 1 - u
                    180 -> 1 - u to 1 - v
                    270 -> 1 - v to u
                    else -> u to v
                }
            meter =
                MeteringRectangle(
                    a.left + (x * a.width - side / 2).toInt().coerceIn(0, a.width - side),
                    a.top + (y * a.height - side / 2).toInt().coerceIn(0, a.height - side),
                    side,
                    side,
                    1000,
                )
            runCatching {
                repeatPreview()
                handler.removeCallbacks(resumeContinuousFocus)
                handler.postDelayed(resumeContinuousFocus, 3000L)
                if (state.focus < 0) {
                    val q = request().apply { set(CaptureRequest.CONTROL_AF_TRIGGER, 1) }
                    session?.capture(q.build(), feedback, handler)
                }
            }.onFailure { retry(it) }
        }
    }

    fun shoot(
        value: CameraUiState,
        gpu: com.frmln.camera.gpu.GpuResourceManager?,
        baseTimestamp: String? = null,
        aebOffset: Int? = null,
    ) {
        val rotation = (degrees + caps.sensorOrientationDeg) % 360
        val tag = listOf(1, 6, 3, 8)[rotation / 90]
        val pressed = android.os.SystemClock.elapsedRealtime()
        handler.post {
            val manager = gpu.takeIf { !value.isRawOnly }
            val pending = CaptureStore.Shot(value, c, tag, dimensions, manager, baseTimestamp, aebOffset)
            when {
                !com.frmln.camera.queue.enoughSpace(
                    android.os.StatFs(context.filesDir.path).availableBytes,
                ) -> notify("Free 500 MB to shoot", false, false)
                session == null -> notify("Camera unavailable", false, false)
                shot == null && writing < 2 -> {
                    begin(pending)
                    val delay = android.os.SystemClock.elapsedRealtime() - pressed
                    android.util.Log.i("FRMLN", "request submitted ms=$delay")
                }
                queued == null && writing == 0 -> {
                    queued = pending
                    notify("Queued", false, true)
                }
                else -> notify("Camera busy", false, true)
            }
        }
    }

    private fun begin(pending: CaptureStore.Shot) {
        val value = pending.state
        started = android.os.SystemClock.elapsedRealtime()
        DevelopQueueCoordinator.cadence.started()
        shot = pending
        triggerFrame = Long.MAX_VALUE
        runCatching {
            val q = request()
            q.setTag(pending)
            if (value.mode == CameraMode.P) q.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, 1)
            if (value.focus < 0) q.set(CaptureRequest.CONTROL_AF_TRIGGER, 1)
            session?.capture(q.build(), feedback, handler)
            onProgress(0.32f, 0f)
            notify("Capturing", false, writing > 0)
            handler.postDelayed({ if (shot === pending && !fired) fire() }, 1500)
            handler.postDelayed({ if (shot === pending) fail(null) }, 5000 + value.shutter / 1000000)
        }.onFailure { fail(it) }
    }

    private fun fire() {
        val pending = shot ?: return
        fired = true
        onProgress(0.68f, 0f)
        runCatching {
            session?.capture(
                request(true).build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        s: CameraCaptureSession,
                        q: CaptureRequest,
                        r: TotalCaptureResult,
                    ) {
                        if (shot === pending) {
                            result = r
                            joinFrame()
                        }
                    }

                    override fun onCaptureFailed(
                        s: CameraCaptureSession,
                        q: CaptureRequest,
                        f: CaptureFailure,
                    ) {
                        if (shot === pending) fail(null)
                    }
                },
                handler,
            )
        }.onFailure { fail(it) }
    }

    private fun receive(source: ImageReader) {
        if (reader !== source) return
        runCatching {
            source.acquireNextImage()?.use { image ->
                if (!fired) return@use
                val plane = image.planes.single()
                require(image.format == ImageFormat.RAW_SENSOR && plane.pixelStride == 2)
                val file = File.createTempFile("frame", ".bin", context.cacheDir)
                raw = file
                stamp = image.timestamp
                spool(plane.buffer, image.width, image.height, plane.rowStride, file)
            }
            joinFrame()
        }.onFailure { fail(it) }
    }

    @Suppress("ReturnCount")
    private fun joinFrame() {
        val frame = raw ?: return
        val metadata = result ?: return
        val pending = shot ?: return
        if (metadata.get(CaptureResult.SENSOR_TIMESTAMP) != stamp) {
            fail(null)
            return
        }
        raw = null
        shot = null
        reset()
        writing++
        val handoff = android.os.SystemClock.elapsedRealtime() - started
        android.util.Log.i("FRMLN", "handoff ms=$handoff")
        onProgress(1f, 0.05f)
        val next = queued
        queued = null
        if (next == null) notify("Saving", false, writing >= 2) else begin(next)
        scope.launch {
            val message =
                runCatching {
                    store.save(frame, metadata, pending) { proc ->
                        onProgress(1f, proc)
                    }
                }.getOrElse {
                    android.util.Log.e("FRMLN", "Write failed", it)
                    "Save failed"
                }
            flushed()
            frame.delete()
            handler.post {
                writing--
                if (queued == null && shot == null) {
                    onProgress(1f, 1f)
                }
                notify(message, message != "Save failed", queued != null)
            }
        }
    }

    private fun flushed() =
        DevelopQueueCoordinator.cadence.flushed(
            android.os.SystemClock.elapsedRealtime(),
            DevelopQueueCoordinator.mode(context),
        )

    private fun reset() {
        if (shot != null)flushed()
        result = null
        shot = null
        triggerFrame = Long.MAX_VALUE
        fired = false
        raw?.delete()
        raw = null
        handler.removeCallbacks(resumeContinuousFocus)
        meter = null
        if (session != null) {
            runCatching {
                val cancel = request().apply { set(CaptureRequest.CONTROL_AF_TRIGGER, 2) }
                session?.capture(cancel.build(), feedback, handler)
                repeatPreview()
            }.onFailure { retry(it) }
        }
    }

    private fun fail(error: Throwable?) {
        queued = null
        android.util.Log.e("FRMLN", "Capture failed", error)
        onProgress(0f, 0f)
        reset()
        notify("Capture failed", false, false)
    }

    private fun release() {
        queued = null
        session?.close()
        session = null
        device?.close()
        device = null
        reader?.close()
        reader = null
        reset()
    }

    fun closeAsync(onClosed: () -> Unit) {
        orientation.disable()
        closed = true
        handler.post {
            release()
            if (::preview.isInitialized) preview.release()
            thread.quitSafely()
            Handler(android.os.Looper.getMainLooper()).post(onClosed)
        }
    }

    override fun close() {
        orientation.disable()
        closed = true
        handler.post {
            release()
            if (::preview.isInitialized) preview.release()
            thread.quitSafely()
        }
    }
}
