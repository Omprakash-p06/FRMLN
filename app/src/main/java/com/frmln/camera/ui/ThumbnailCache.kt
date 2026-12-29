@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

internal object ThumbnailCache {
    private const val CACHE_PREFIX = "thumbv4_"
    private const val DISK_CACHE_MAX_EDGE = 600
    private const val DISK_CACHE_BUDGET_BYTES = 96L * 1024L * 1024L
    private const val TRIM_EVERY_N_WRITES = 20
    private const val MIN_MEM_BYTES = 24 * 1024 * 1024
    private const val MAX_MEM_BYTES = 64 * 1024 * 1024

    private val writeCounter = AtomicInteger(0)

    private val memory =
        object : LruCache<String, Bitmap>(
            (Runtime.getRuntime().maxMemory() / 6L).toInt().coerceIn(MIN_MEM_BYTES, MAX_MEM_BYTES),
        ) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ) = value.allocationByteCount
        }

    private val locks = Array(8) { Any() }

    fun key(
        uri: String,
        edge: Int,
    ): String {
        val hash = MessageDigest.getInstance("SHA-256").digest("$uri:$edge".toByteArray())
        return CACHE_PREFIX + hash.joinToString("") { "%02x".format(it) }
    }

    fun peek(
        uri: Uri,
        edge: Int,
    ): Bitmap? = memory.get(key(uri.toString(), edge))

    fun trim(
        dir: File,
        budget: Long,
    ) {
        val files = dir.listFiles().orEmpty().filter { it.name.startsWith("thumbv") }
        var bytes = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (bytes <= budget) break
            val length = file.length()
            if (file.delete()) bytes -= length
        }
    }

    fun read(
        context: Context,
        uri: Uri,
        edge: Int,
    ): Bitmap {
        val id = key(uri.toString(), edge)
        memory.get(id)?.let { return it }
        val dir = File(context.cacheDir, "thumbs")
        return synchronized(locks[Math.floorMod(id.hashCode(), locks.size)]) {
            memory.get(id) ?: load(context, dir, uri, edge, id).also { memory.put(id, it) }
        }
    }

    private fun load(
        context: Context,
        dir: File,
        uri: Uri,
        edge: Int,
        id: String,
    ): Bitmap {
        val target = File(dir, id)
        if (edge <= DISK_CACHE_MAX_EDGE && target.exists()) {
            BitmapFactory.decodeFile(target.path)?.let {
                target.setLastModified(System.currentTimeMillis())
                return it
            }
        }
        val image = decodeHighQuality(context, uri, edge)
        if (edge <= DISK_CACHE_MAX_EDGE) {
            persistToDisk(dir, target, id, image)
        }
        return image
    }

    private fun persistToDisk(
        dir: File,
        target: File,
        id: String,
        image: Bitmap,
    ) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "pending-$id")
            tmp.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            check(tmp.renameTo(target))
            if (writeCounter.incrementAndGet() % TRIM_EVERY_N_WRITES == 0) {
                trim(dir, DISK_CACHE_BUDGET_BYTES)
            }
        }
    }

    /**
     * Decodes JPEG or 16-bit RAW DNG directly via ImageDecoder with exact aspect-preserving
     * target sizing (never MediaStore low-res micro-thumbnails or coarse integer subsampling).
     */
    private fun decodeHighQuality(
        context: Context,
        uri: Uri,
        edge: Int,
    ): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val srcW = info.size.width
            val srcH = info.size.height
            val longest = maxOf(srcW, srcH)
            if (edge > 0 && longest > edge) {
                val scale = edge.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    (srcW * scale).roundToInt().coerceAtLeast(1),
                    (srcH * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
    }
}
