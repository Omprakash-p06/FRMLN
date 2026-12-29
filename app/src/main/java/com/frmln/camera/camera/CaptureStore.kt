package com.frmln.camera.camera

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.frmln.camera.gpu.BandedDevelopEngine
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

    private fun metadata(
        jpg: File,
        r: CaptureResult,
        orientation: Int,
    ) {
        val exif = ExifInterface(jpg)
        exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "FRMLN")
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        exif.setAttribute(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date()),
        )
        r.get(CaptureResult.SENSOR_SENSITIVITY)?.let {
            exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString())
        }
        r.get(
            CaptureResult.SENSOR_EXPOSURE_TIME,
        )?.let { exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, "$it/1000000000") }
        r.get(CaptureResult.LENS_APERTURE)?.let { exif.setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
        r.get(CaptureResult.LENS_FOCAL_LENGTH)?.let { exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, it.toString()) }
        exif.saveAttributes()
        ExifApp1Guard.verify(jpg)
    }

    data class Shot(
        val state: CameraUiState,
        val characteristics: CameraCharacteristics,
        val orientation: Int,
        val dimensions: Pair<Int, Int>,
        val engine: BandedDevelopEngine?,
    )

    private fun writeDng(
        shot: Shot,
        r: CaptureResult,
        dng: File,
        raw: File,
    ) {
        val c = shot.characteristics
        val orientation = shot.orientation
        val (width, height) = shot.dimensions
        DngCreator(c, r).use { creator ->
            creator.setOrientation(orientation)
            dng.outputStream().buffered().use { out ->
                raw.inputStream().buffered().use { creator.writeInputStream(out, Size(width, height), it, 0) }
            }
        }
    }

    suspend fun save(
        raw: File,
        r: CaptureResult,
        shot: Shot,
    ): String = writer.withLock { writePair(raw, r, shot) }

    private suspend fun writePair(
        raw: File,
        r: CaptureResult,
        shot: Shot,
    ): String {
        val (state, c, orientation) = shot
        val dimensions = shot.dimensions
        val engine = shot.engine
        val (width, height) = dimensions
        val ratio = state.ratio
        val name = "FRMLN_" + SimpleDateFormat("yyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val dng = File(context.cacheDir, "$name.dng")
        val jpg = File(context.cacheDir, "$name.jpg")
        try {
            writeDng(shot, r, dng, raw)
            val original = dng.length()
            runCatching { patchCrop(dng, ratio.longSide, ratio.shortSide) }.onFailure {
                android.util.Log.w("FRMLN", "No crop hint at $original bytes", it)
            }
            publish(dng, "$name.dng", "image/x-adobe-dng")
            if (engine == null) return "DNG saved"
            return runCatching {
                val params = parameters(c, r, state.look.ordinal, dimensions)
                val area = requireNotNull(c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE))
                val region = crop(area.width(), area.height(), ratio.longSide, ratio.shortSide)
                val active = region.copy(x = region.x + params[14].toInt(), y = region.y + params[15].toInt())
                require(active.x + active.width <= width && active.y + active.height <= height)
                withContext(gpu) { engine.render(raw, dimensions, active, params, jpg) }
                metadata(jpg, r, orientation)
                publish(jpg, "$name.jpg", "image/jpeg")
                "DNG + JPG saved"
            }.getOrElse {
                android.util.Log.e("FRMLN", "Develop failed", it)
                "DNG saved · JPEG failed"
            }
        } finally {
            dng.delete()
            jpg.delete()
        }
    }
}
