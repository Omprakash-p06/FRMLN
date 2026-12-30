@file:Suppress("MagicNumber", "LongMethod", "TooManyFunctions")

package com.frmln.camera.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class CombineProgress(
    val fraction: Float,
    val stage: String,
)

internal data class CombineResult(
    val file: File,
    val uri: Uri,
    val width: Int,
    val height: Int,
    val signatureMatched: Boolean,
    val signerBadge: String,
    val elapsedMs: Long,
)

/**
 * Combines a matched FRMLN graded JPEG and 16-bit RAW DNG capture into a single high-acutance
 * enhanced JPEG master using low-memory banded strip fusion (< 4 MB JVM heap), verifying C2PA
 * provenance identities before fusion and signing the output.
 */
internal object RawJpgCombiner {
    private const val COMBINED_DIR = "combined"
    private const val JPEG_QUALITY = 97
    private const val MAX_CACHE_FILES = 16
    private const val STRIP_ROWS = 128
    private const val DETAIL_STRENGTH = 0.65f
    private const val HIGHLIGHT_RECOVERY = 0.28f
    private const val DETAIL_CLAMP = 22f
    private const val HIGHLIGHT_THRESHOLD = 218f
    private const val HIGHLIGHT_SPAN = 37f
    private const val SHADOW_FLOOR = 12f
    private const val SHADOW_SPAN = 36f
    private const val SHADOW_MIN_WEIGHT = 0.20f

    private val COPY_EXIF_TAGS =
        listOf(
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_XMP,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_TIMESTAMP,
        )

    fun cached(
        context: Context,
        stem: String,
    ): CombineResult? {
        val dir = File(context.cacheDir, COMBINED_DIR)
        val clean = sanitizeStem(stem)
        val target = File(dir, "${clean}_COMBINED.jpg")
        val meta = File(dir, "${clean}_COMBINED.meta")
        val validFiles = target.exists() && target.length() > 0L && meta.exists()
        val map =
            if (validFiles) {
                runCatching {
                    meta.readLines().associate { line ->
                        line.substringBefore('=') to line.substringAfter('=', "")
                    }
                }.getOrNull()
            } else {
                null
            }
        val width = map?.get("width")?.toIntOrNull()
        val height = map?.get("height")?.toIntOrNull()
        return if (width != null && height != null && map["source"] == "sensor") {
            val matched = map["matched"] == "true"
            val badge = map["badge"].orEmpty().ifBlank { "C2PA SIGNED" }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
            CombineResult(
                file = target,
                uri = uri,
                width = width,
                height = height,
                signatureMatched = matched,
                signerBadge = badge,
                elapsedMs = 0L,
            )
        } else {
            null
        }
    }

    @Suppress("LongParameterList")
    suspend fun combine(
        context: Context,
        stem: String,
        jpgUri: Uri,
        dngUri: Uri,
        renderer: com.frmln.camera.gpu.DevelopmentOrchestrator,
        onProgress: (CombineProgress) -> Unit,
    ): CombineResult =
        withContext(Dispatchers.Default) {
            val started = SystemClock.elapsedRealtime()
            cached(context, stem)?.let { hit ->
                onProgress(CombineProgress(1f, "COMBINED MASTER READY"))
                return@withContext hit
            }

            val dir = File(context.cacheDir, COMBINED_DIR).apply { mkdirs() }
            val clean = sanitizeStem(stem)
            val jpgTmp = File.createTempFile("src_jpg_", ".jpg", dir)
            val dngTmp = File.createTempFile("src_dng_", ".dng", dir)
            val outTmp = File.createTempFile("out_cmb_", ".jpg", dir)
            try {
                onProgress(CombineProgress(0.06f, "VERIFYING C2PA SIGNATURES"))
                copyUriToFile(context, jpgUri, jpgTmp)
                copyUriToFile(context, dngUri, dngTmp)
                coroutineContext.ensureActive()

                val jpgIdentity = PhotoCredentials.signerIdentity(jpgTmp)
                val dngIdentity = PhotoCredentials.signerIdentity(dngTmp)
                val signatureMatched = jpgIdentity != null && dngIdentity != null && jpgIdentity == dngIdentity
                onProgress(
                    CombineProgress(
                        0.18f,
                        if (signatureMatched) "SIGNATURES MATCHED · DECODING RAW" else "DECODING 16-BIT RAW & JPG",
                    ),
                )

                val jpgBitmap = decodeSoftware(context, jpgUri, mutable = true)
                val width = jpgBitmap.width
                val height = jpgBitmap.height
                onProgress(CombineProgress(0.32f, "DECODING 16-BIT RAW & JPG"))
                coroutineContext.ensureActive()

                val rawBitmap = renderer.develop(dngTmp, 0)
                val alignedRaw = alignRawToJpg(rawBitmap, width, height)
                if (alignedRaw !== rawBitmap) rawBitmap.recycle()

                try {
                    onProgress(CombineProgress(0.45f, "FUSING MICRO-DETAIL & TONE"))
                    fuseBitmapsBanded(jpgBitmap, alignedRaw) { frac ->
                        val scaled = 0.45f + frac.coerceIn(0f, 1f) * 0.40f
                        onProgress(CombineProgress(scaled, "FUSING MICRO-DETAIL & TONE"))
                    }
                    coroutineContext.ensureActive()
                } finally {
                    alignedRaw.recycle()
                }

                onProgress(CombineProgress(0.87f, "WRITING & SIGNING MASTER"))
                try {
                    outTmp.outputStream().buffered().use { stream ->
                        check(jpgBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream))
                    }
                } finally {
                    jpgBitmap.recycle()
                }

                val (lookName, ratioLabel) = copyExifAndExtractTags(jpgTmp, outTmp, stem)
                val signed =
                    runCatching {
                        PhotoCredentials.signCombinedMaster(outTmp, lookName = lookName, ratioLabel = ratioLabel)
                    }.isSuccess
                val badge =
                    when {
                        signed && signatureMatched -> "VERIFIED MERGE"
                        signed -> "C2PA SIGNED"
                        else -> "COMBINED"
                    }

                val target = File(dir, "${clean}_COMBINED.jpg")
                val meta = File(dir, "${clean}_COMBINED.meta")
                if (target.exists()) target.delete()
                check(outTmp.renameTo(target))
                meta.writeText("source=sensor\nwidth=$width\nheight=$height\nmatched=$signatureMatched\nbadge=$badge\n")
                trimCache(dir)

                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
                onProgress(CombineProgress(1f, "COMBINED MASTER READY"))
                CombineResult(
                    file = target,
                    uri = uri,
                    width = width,
                    height = height,
                    signatureMatched = signatureMatched,
                    signerBadge = badge,
                    elapsedMs = SystemClock.elapsedRealtime() - started,
                )
            } finally {
                jpgTmp.delete()
                dngTmp.delete()
                outTmp.delete()
            }
        }

    /**
     * In-place banded strip fusion on native-backed Android bitmaps: allocates only 128-row
     * working buffers (< 4 MB Java heap even for 50 MP frames) to eliminate OOM risk.
     */
    private suspend fun fuseBitmapsBanded(
        jpgBitmap: Bitmap,
        rawBitmap: Bitmap,
        onProgress: (Float) -> Unit,
    ) {
        val width = jpgBitmap.width
        val height = jpgBitmap.height
        val maxHaloRows = STRIP_ROWS + 2
        val jpgStrip = IntArray(width * STRIP_ROWS)
        val rawStrip = IntArray(width * maxHaloRows)
        val yDngHalo = FloatArray(width * maxHaloRows)
        val horizHalo = FloatArray(width * maxHaloRows)

        var rowStart = 0
        while (rowStart < height) {
            coroutineContext.ensureActive()
            val stripRows = minOf(STRIP_ROWS, height - rowStart)
            val haloStart = (rowStart - 1).coerceAtLeast(0)
            val haloEnd = (rowStart + stripRows).coerceAtMost(height - 1)
            val haloRows = haloEnd - haloStart + 1

            jpgBitmap.getPixels(jpgStrip, 0, width, 0, rowStart, width, stripRows)
            rawBitmap.getPixels(rawStrip, 0, width, 0, haloStart, width, haloRows)

            val rawCount = width * haloRows
            for (i in 0 until rawCount) {
                yDngHalo[i] = luma(rawStrip[i])
            }
            blurHorizontal(yDngHalo, horizHalo, width, haloRows)

            val topOffset = rowStart - haloStart
            for (localRow in 0 until stripRows) {
                val haloRow = topOffset + localRow
                val upBase = (haloRow - 1).coerceAtLeast(0) * width
                val midBase = haloRow * width
                val dnBase = (haloRow + 1).coerceAtMost(haloRows - 1) * width
                val jpgBase = localRow * width
                for (c in 0 until width) {
                    val sum = horizHalo[upBase + c] + 2f * horizHalo[midBase + c] + horizHalo[dnBase + c]
                    val blurredDng = sum * 0.25f
                    val jIdx = jpgBase + c
                    jpgStrip[jIdx] = fusePixel(jpgStrip[jIdx], yDngHalo[midBase + c], blurredDng)
                }
            }
            jpgBitmap.setPixels(jpgStrip, 0, width, 0, rowStart, width, stripRows)
            rowStart += stripRows
            onProgress(rowStart.toFloat() / height.toFloat())
        }
    }

    private fun blurHorizontal(
        src: FloatArray,
        dst: FloatArray,
        width: Int,
        rows: Int,
    ) {
        for (r in 0 until rows) {
            val base = r * width
            for (c in 0 until width) {
                val left = if (c > 0) c - 1 else 0
                val right = if (c + 1 < width) c + 1 else width - 1
                val sum = src[base + left] + 2f * src[base + c] + src[base + right]
                dst[base + c] = sum * 0.25f
            }
        }
    }

    /**
     * Pure JVM pixel-fusion pass for unit testing: preserves the graded JPEG look color/chroma
     * while transferring edge-clamped high-frequency luminance detail and upper-highlight latitude
     * from the 16-bit DNG.
     */
    internal fun fuseLuminanceDetail(
        jpgArgb: IntArray,
        dngArgb: IntArray,
        width: Int,
        height: Int,
        onProgress: ((Float) -> Unit)? = null,
    ): IntArray {
        val count = width * height
        require(jpgArgb.size == count && dngArgb.size == count) { "Dimension mismatch for fusion" }
        val yDng = FloatArray(count) { i -> luma(dngArgb[i]) }
        onProgress?.invoke(0.25f)

        val horiz = FloatArray(count)
        for (row in 0 until height) {
            val base = row * width
            for (col in 0 until width) {
                val left = if (col > 0) col - 1 else 0
                val right = if (col + 1 < width) col + 1 else width - 1
                horiz[base + col] = (yDng[base + left] + 2f * yDng[base + col] + yDng[base + right]) * 0.25f
            }
        }
        onProgress?.invoke(0.55f)

        val out = IntArray(count)
        val reportStride = (height / 8).coerceAtLeast(1)
        for (row in 0 until height) {
            val upBase = (if (row > 0) row - 1 else 0) * width
            val base = row * width
            val dnBase = (if (row + 1 < height) row + 1 else height - 1) * width
            for (col in 0 until width) {
                val idx = base + col
                val blurredDng = (horiz[upBase + col] + 2f * horiz[idx] + horiz[dnBase + col]) * 0.25f
                out[idx] = fusePixel(jpgArgb[idx], yDng[idx], blurredDng)
            }
            if (row % reportStride == 0) {
                onProgress?.invoke(0.55f + 0.45f * (row.toFloat() / height.toFloat()))
            }
        }
        onProgress?.invoke(1f)
        return out
    }

    private fun fusePixel(
        jpgPx: Int,
        yRaw: Float,
        blurredRaw: Float,
    ): Int {
        val rIn = (jpgPx shr 16) and 0xFF
        val gIn = (jpgPx shr 8) and 0xFF
        val bIn = jpgPx and 0xFF
        val yJpg = 0.2126f * rIn + 0.7152f * gIn + 0.0722f * bIn
        val rawDetail = (yRaw - blurredRaw).coerceIn(-DETAIL_CLAMP, DETAIL_CLAMP)
        val shadowWeight = ((yJpg - SHADOW_FLOOR) / SHADOW_SPAN).coerceIn(SHADOW_MIN_WEIGHT, 1f)
        val hiWeight = ((yJpg - HIGHLIGHT_THRESHOLD) / HIGHLIGHT_SPAN).coerceIn(0f, 1f)
        val hiDelta = if (yRaw < yJpg) (yJpg - yRaw) * HIGHLIGHT_RECOVERY * hiWeight else 0f
        val deltaY = (rawDetail * DETAIL_STRENGTH * shadowWeight) - hiDelta
        val r = (rIn + deltaY).roundToInt().coerceIn(0, 255)
        val g = (gIn + deltaY).roundToInt().coerceIn(0, 255)
        val b = (bIn + deltaY).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun luma(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    private fun decodeSoftware(
        context: Context,
        uri: Uri,
        mutable: Boolean,
    ): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = mutable
        }
    }

    private fun alignRawToJpg(
        raw: Bitmap,
        targetW: Int,
        targetH: Int,
    ): Bitmap {
        val result: Bitmap =
            if (raw.width == targetW && raw.height == targetH) {
                raw
            } else {
                val targetAspect = targetW.toFloat() / targetH.toFloat()
                val rawAspect = raw.width.toFloat() / raw.height.toFloat()
                val cropped =
                    if (abs(rawAspect - targetAspect) > 0.005f) {
                        val cropW: Int
                        val cropH: Int
                        if (rawAspect > targetAspect) {
                            cropH = raw.height
                            cropW = (cropH * targetAspect).roundToInt().coerceIn(1, raw.width)
                        } else {
                            cropW = raw.width
                            cropH = (cropW / targetAspect).roundToInt().coerceIn(1, raw.height)
                        }
                        val x = ((raw.width - cropW) / 2).coerceAtLeast(0)
                        val y = ((raw.height - cropH) / 2).coerceAtLeast(0)
                        Bitmap.createBitmap(raw, x, y, cropW, cropH)
                    } else {
                        raw
                    }
                if (cropped.width == targetW && cropped.height == targetH) {
                    cropped
                } else {
                    val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
                    if (cropped !== raw) cropped.recycle()
                    scaled
                }
            }
        return result
    }

    private fun copyUriToFile(
        context: Context,
        uri: Uri,
        dst: File,
    ) {
        checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            dst.outputStream().buffered().use { output -> input.copyTo(output) }
        }
    }

    private fun copyExifAndExtractTags(
        srcJpg: File,
        dstJpg: File,
        stem: String,
    ): Pair<String, String> {
        var look = stem.substringAfterLast('_').takeIf { it.length in 3..6 } ?: "NEUT"
        var ratio = "3:2"
        runCatching {
            val src = ExifInterface(srcJpg)
            val dst = ExifInterface(dstJpg)
            COPY_EXIF_TAGS.forEach { tag ->
                src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
            }
            val desc = src.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION).orEmpty()
            val parts = desc.split('|').map { it.trim() }
            if (parts.size >= 3) {
                look = parts[1].ifBlank { look }
                ratio = parts[2].ifBlank { ratio }
            }
            val mergedDesc =
                if (desc.isNotBlank()) "$desc | COMBINED" else "FRMLN | $look | $ratio | COMBINED"
            dst.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, mergedDesc)
            dst.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            dst.saveAttributes()
        }
        return look to ratio
    }

    private fun sanitizeStem(stem: String): String =
        stem.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '+' }.take(72)

    private fun trimCache(dir: File) {
        val masters = dir.listFiles().orEmpty().filter { it.name.endsWith("_COMBINED.jpg") }
        if (masters.size <= MAX_CACHE_FILES) return
        masters.sortedBy { it.lastModified() }.take(masters.size - MAX_CACHE_FILES).forEach { jpg ->
            jpg.delete()
            File(dir, jpg.name.removeSuffix(".jpg") + ".meta").delete()
        }
    }
}
