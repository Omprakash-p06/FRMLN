@file:Suppress("MagicNumber")

package com.frmln.camera.gpu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import com.frmln.camera.camera.SensorNegative
import com.frmln.camera.ui.ThumbnailCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

internal class DevelopmentOrchestrator(
    private val context: Context,
    private val manager: GpuResourceManager,
    private val gpu: CoroutineDispatcher,
) {
    private val lock = Mutex()

    suspend fun preview(
        uri: Uri,
        edge: Int,
    ): Bitmap =
        lock.withLock {
            val size = edge.coerceAtLeast(0)
            val dir = File(context.cacheDir, "dng_previews").apply { mkdirs() }
            val file = File(dir, ThumbnailCache.key("neutral-v3:$uri", size) + ".jpg")
            val cached = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
            if (cached != null) {
                file.setLastModified(System.currentTimeMillis())
                return@withLock cached
            }
            val negative = File.createTempFile("source", ".dng", dir)
            val pending = File.createTempFile("pending", ".jpg", dir)
            try {
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    negative.outputStream().use { input.copyTo(it) }
                }
                val result = develop(negative, size)
                if (size == 0) return@withLock result
                pending.outputStream().use { check(result.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                if (pending.renameTo(file)) ThumbnailCache.trim(dir, 128L * 1024 * 1024)
                result
            } finally {
                negative.delete()
                pending.delete()
            }
        }

    suspend fun develop(
        file: File,
        edge: Int,
    ): Bitmap {
        val raw = File.createTempFile("preview", ".raw", context.cacheDir)
        val jpg = File.createTempFile("linear", ".jpg", context.cacheDir)
        try {
            val orientation =
                RandomAccessFile(file, "r").use { io ->
                    val negative = SensorNegative(io)
                    val bins = com.frmln.camera.camera.MosaicBins(negative.width, negative.height, edge)
                    negative.extract(raw, bins)
                    val parameters = negative.parameters()
                    val crop = bins.scale(parameters, negative.region())
                    val dimensions = bins.columns * 2 to bins.rows * 2
                    withContext(gpu) { manager.develop(raw, dimensions, crop, parameters, jpg) }
                    negative.orientation
                }
            val image = requireNotNull(BitmapFactory.decodeFile(jpg.path))
            return transform(image, edge, orientation)
        } finally {
            raw.delete()
            jpg.delete()
        }
    }

    private fun transform(
        image: Bitmap,
        edge: Int,
        orientation: Int,
    ): Bitmap {
        val angle =
            when (orientation) {
                3 -> 180f
                6 -> 90f
                8 -> 270f
                else -> 0f
            }
        val scale = if (edge == 0) 1f else minOf(1f, edge.toFloat() / maxOf(image.width, image.height))
        val matrix =
            Matrix().apply {
                setScale(scale, scale)
                postRotate(angle)
            }
        val bitmap = Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true)
        if (bitmap !== image) image.recycle()
        return bitmap
    }
}
