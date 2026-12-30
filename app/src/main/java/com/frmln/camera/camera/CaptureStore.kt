package com.frmln.camera.camera

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import com.frmln.camera.gpu.GpuResourceManager
import com.frmln.camera.ui.CameraUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class CaptureStore(private val context: Context, private val gpu: CoroutineDispatcher) {
    @Volatile var status = com.frmln.camera.ui.C2paBadgeStatus.UNSIGNED

    private fun sign(
        file: File,
        state: CameraUiState,
        metadata: CaptureMetadata,
        aebOffset: Int? = null,
    ) {
        status =
            runCatching { PhotoCredentials.sign(file, state, aebOffset, exif = metadata.assertion()) }.onFailure {
                android.util.Log.w("FRMLN", "Signing failed for " + file.extension, it)
            }.getOrDefault(com.frmln.camera.ui.C2paBadgeStatus.UNSIGNED)
        android.util.Log.i("FRMLN", file.extension + " " + status.label)
    }

    private val writer = Mutex()

    private fun publish(
        file: File,
        name: String,
        mime: String,
    ) {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/FRMLN")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        runCatching {
            checkNotNull(resolver.openOutputStream(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) == 1)
            }
        }.onFailure { resolver.delete(uri, null, null) }.getOrThrow()
    }

    data class Shot(
        val state: CameraUiState,
        val characteristics: CameraCharacteristics,
        val orientation: Int,
        val dimensions: Pair<Int, Int>,
        val manager: GpuResourceManager?,
        val baseTimestamp: String? = null,
        val aebOffset: Int? = null,
    )

    private fun writeDng(
        shot: Shot,
        r: CaptureResult,
        dng: File,
        raw: File,
        thumbnail: android.graphics.Bitmap?,
    ) {
        val c = shot.characteristics
        val orientation = shot.orientation
        val (width, height) = shot.dimensions
        DngCreator(c, r).use { creator ->
            creator.setOrientation(orientation)
            thumbnail?.let { creator.attachThumbnail(it) }
            shot.state.gps?.let { creator.setLocation(it) }
            dng.outputStream().buffered().use { out ->
                raw.inputStream().buffered().use { creator.writeInputStream(out, Size(width, height), it, 0) }
            }
        }
    }

    suspend fun save(
        raw: File,
        r: CaptureResult,
        shot: Shot,
        onProgress: (Float) -> Unit = {},
    ): String = writer.withLock { writePair(raw, r, shot, onProgress) }

    @Suppress("MagicNumber")
    private suspend fun writePair(
        raw: File,
        r: CaptureResult,
        shot: Shot,
        onProgress: (Float) -> Unit,
    ): String {
        val (state, c) = shot
        val metadata = captureMetadata(shot, r)
        val dimensions = shot.dimensions
        val manager = shot.manager
        val (width, height) = dimensions
        val ratio = state.ratio
        val stamp = shot.baseTimestamp ?: SimpleDateFormat("yyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val aebSuffix = shot.aebOffset?.let(MultiFrameController::suffixForOffset).orEmpty()
        val name = "FRMLN_${stamp}_${state.look.label}$aebSuffix"
        val dng = File(context.cacheDir, "$name.dng")
        val jpg = File(context.cacheDir, "$name.jpg")
        try {
            onProgress(0.08f)
            prepareNegative(shot, r, dng, raw, metadata)
            onProgress(if (manager == null) 0.65f else 0.22f)
            sign(dng, state, metadata, shot.aebOffset)
            publish(dng, "$name.dng", "image/x-adobe-dng")
            if (manager == null) {
                onProgress(1f)
                return "DNG saved"
            }
            onProgress(0.28f)
            return runCatching {
                val params = parameters(c, r, state.look.ordinal, dimensions)
                val area = requireNotNull(c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE))
                val region = crop(area.width(), area.height(), ratio.longSide, ratio.shortSide)
                val active = region.copy(x = region.x + params[14].toInt(), y = region.y + params[15].toInt())
                require(active.x + active.width <= width && active.y + active.height <= height)
                val tier =
                    withContext(gpu) {
                        val packed = gradeSettings(params, r, state)
                        manager.develop(raw, dimensions, active, packed, jpg) { bandFraction ->
                            onProgress(0.28f + bandFraction * 0.56f)
                        }
                    }
                android.util.Log.i("FRMLN", "developed tier=" + tier.name)
                onProgress(0.90f)
                metadata.write(jpg, state)
                sign(jpg, state, metadata, shot.aebOffset)
                publish(jpg, "$name.jpg", "image/jpeg")
                onProgress(1f)
                "${state.look.label} · DNG + JPG saved"
            }.getOrElse {
                android.util.Log.e("FRMLN", "Develop failed", it)
                onProgress(1f)
                "DNG saved · JPEG failed"
            }
        } finally {
            dng.delete()
            jpg.delete()
        }
    }

    @Suppress("MagicNumber")
    private fun gradeSettings(
        params: FloatArray,
        r: CaptureResult,
        state: CameraUiState,
    ): FloatArray {
        val built = com.frmln.camera.ui.Directions.load(context, state.look)
        val iso = r.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
        val header = FloatArray(6)
        header[0] = state.noiseReduction.level(iso)
        val config = params + header + built.data
        return state.cube?.pack(config, state.mix) ?: config
    }

    private fun prepareNegative(
        shot: Shot,
        result: CaptureResult,
        dng: File,
        raw: File,
        metadata: CaptureMetadata,
    ) {
        val thumb =
            runCatching {
                val p = parameters(shot.characteristics, result, 0, shot.dimensions)
                neutralThumbnail(raw, shot.dimensions, p)
            }.onFailure { android.util.Log.w("FRMLN", "Preview skipped", it) }.getOrNull()
        try {
            try {
                writeDng(shot, result, dng, raw, thumb)
            } catch (failure: IllegalArgumentException) {
                if (thumb == null) throw failure
                writeDng(shot, result, dng, raw, null)
            }
            runCatching { patchCrop(dng, shot.state, metadata, thumb) }.onFailure {
                android.util.Log.w("FRMLN", "Optional DNG metadata skipped", it)
            }
        } finally {
            thumb?.recycle()
        }
    }

    private fun DngCreator.attachThumbnail(image: android.graphics.Bitmap) {
        val small = image.fit(DngCreator.MAX_THUMBNAIL_DIMENSION)
        try {
            setThumbnail(small)
        } finally {
            if (small !== image) small.recycle()
        }
    }
}
