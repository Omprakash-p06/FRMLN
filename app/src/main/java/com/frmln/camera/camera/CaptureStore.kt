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
import com.frmln.camera.queue.DevelopQueueCoordinator
import com.frmln.camera.ui.CameraUiState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal class CaptureStore(private val context: Context) {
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

    data class Shot(
        val state: CameraUiState,
        val characteristics: CameraCharacteristics,
        val orientation: Int,
        val dimensions: Pair<Int, Int>,
        val manager: GpuResourceManager?,
        val baseTimestamp: String? = null,
        val aebOffset: Int? = null,
        val captured: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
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

    @Suppress("MagicNumber", "TooGenericExceptionCaught")
    private suspend fun writePair(
        raw: File,
        r: CaptureResult,
        shot: Shot,
        onProgress: (Float) -> Unit,
    ): String {
        val (state, c) = shot
        val metadata = captureMetadata(shot, r, shot.captured)
        val dimensions = shot.dimensions
        val manager = shot.manager
        val (width, height) = dimensions
        val ratio = state.ratio
        val format = java.time.format.DateTimeFormatter.ofPattern("yyMMdd_HHmmss_SSS", Locale.US)
        val stamp = shot.baseTimestamp ?: shot.captured.format(format)
        val aebSuffix = shot.aebOffset?.let(MultiFrameController::suffixForOffset).orEmpty()
        val name = "FRMLN_${stamp}_${state.look.label}$aebSuffix"
        val dng = File(context.cacheDir, "$name.dng")
        val jpg = File(context.cacheDir, "$name.jpg")
        try {
            onProgress(0.08f)
            prepareNegative(shot, r, dng, raw, metadata)
            onProgress(if (manager == null) 0.65f else 0.22f)
            if (manager == null) {
                sign(dng, state, metadata, shot.aebOffset)
                context.publishPhoto(dng, "$name.dng", "image/x-adobe-dng")
                onProgress(1f)
                return "DNG saved"
            }
            return try {
                val params = parameters(c, r, state.look.ordinal, dimensions)
                val area = requireNotNull(c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE))
                val region = crop(area.width(), area.height(), ratio.longSide, ratio.shortSide)
                val active = region.copy(x = region.x + params[14].toInt(), y = region.y + params[15].toInt())
                require(active.x + active.width <= width && active.y + active.height <= height)
                enqueue(shot, metadata, dng, raw, active, gradeSettings(params, r, state))
                onProgress(1f)
                "RAW saved · JPG queued"
            } catch (failure: Exception) {
                android.util.Log.e("FRMLN", "Queue unavailable", failure)
                if (!dng.exists()) throw failure
                runCatching { sign(dng, state, metadata, shot.aebOffset) }
                context.publishPhoto(dng, dng.name, "image/x-adobe-dng")
                "DNG saved - JPEG failed"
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

    @Suppress("LongParameterList")
    private fun enqueue(
        shot: Shot,
        metadata: CaptureMetadata,
        dng: File,
        raw: File,
        area: Crop,
        packed: FloatArray,
    ) {
        val name = dng.nameWithoutExtension
        val store = DevelopQueueCoordinator.store(context)
        val dir = File(store.root, name)
        check(dir.mkdirs())
        val state = shot.state

        fun claim(ext: String) =
            C2paManifestBuilder.buildJson(
                C2paManifestBuilder.fromState(
                    "$name.$ext",
                    ext == "jpg",
                    state,
                    shot.aebOffset,
                ).copy(exif = metadata.assertion()),
            )
        val job =
            JSONObject().put("status", "PENDING").put("captureEpochMs", shot.captured.toInstant().toEpochMilli())
                .put("tags", JSONObject(metadata.tags)).put("dngClaim", claim("dng")).put("jpgClaim", claim("jpg"))
                .put("width", shot.dimensions.first).put("height", shot.dimensions.second)
                .put("x", area.x).put("y", area.y).put("w", area.width).put("h", area.height)
        state.gps?.let { g ->
            val snapshot =
                JSONObject().put(
                    "lat",
                    g.latitude,
                ).put("lon", g.longitude).put("time", g.time).put("provider", g.provider ?: "gps")
            if (g.hasAltitude())snapshot.put("alt", g.altitude)
            g.extras?.let {
                if (it.containsKey("magnetic"))snapshot.put("magnetic", it.getFloat("magnetic").toDouble())
                if (it.containsKey("hdop"))snapshot.put("hdop", it.getDouble("hdop"))
            }
            job.put("gps", snapshot)
        }
        java.io.DataOutputStream(File(dir, "settings").outputStream().buffered()).use {
                out ->
            out.writeInt(packed.size)
            packed.forEach { out.writeFloat(it) }
        }
        check(raw.renameTo(File(dir, "sensor")))
        check(dng.renameTo(File(dir, dng.name)))
        store.save(dir, job)
        DevelopQueueCoordinator.refresh(context)
        DevelopQueueCoordinator.start(context)
    }

    @Suppress("MagicNumber")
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
            if (thumb != null) {
                runCatching {
                    val folder = File(context.cacheDir, "queue_thumbs").apply { mkdirs() }
                    File(folder, dng.nameWithoutExtension + ".jpg").outputStream().use {
                        thumb.fit(512).compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it)
                    }
                }
            }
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

internal fun Context.publishPhoto(
    file: File,
    name: String,
    mime: String,
) {
    val resolver = contentResolver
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
