@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

internal object ThumbnailCache {
    private const val DISK_CACHE_MAX_EDGE = 512
    private const val DISK_CACHE_BUDGET_BYTES = 64L * 1024L * 1024L
    private const val TRIM_EVERY_N_WRITES = 20
    private const val MIN_MEM_BYTES = 16 * 1024 * 1024
    private const val MAX_MEM_BYTES = 48 * 1024 * 1024

    private val writeCounter = AtomicInteger(0)

    private val memory =
        object : LruCache<String, Bitmap>(
            (Runtime.getRuntime().maxMemory() / 8L).toInt().coerceIn(MIN_MEM_BYTES, MAX_MEM_BYTES),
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
        return "thumbv3_" + hash.joinToString("") { "%02x".format(it) }
    }

    fun peek(
        uri: Uri,
        edge: Int,
    ): Bitmap? = memory.get(key(uri.toString(), edge))

    fun trim(
        dir: File,
        budget: Long,
    ) {
        val files = dir.listFiles().orEmpty().filter { it.name.startsWith("thumbv3_") }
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
        val image = decodeFast(context, uri, edge)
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
            tmp.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 86, it)) }
            check(tmp.renameTo(target))
            if (writeCounter.incrementAndGet() % TRIM_EVERY_N_WRITES == 0) {
                trim(dir, DISK_CACHE_BUDGET_BYTES)
            }
        }
    }

    private fun decodeFast(
        context: Context,
        uri: Uri,
        edge: Int,
    ): Bitmap {
        if (edge <= DISK_CACHE_MAX_EDGE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.loadThumbnail(uri, Size(edge, edge), null)
            }.getOrNull()?.let { return it }
        }
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(
                ((maxOf(info.size.width, info.size.height) + edge - 1) / edge).coerceAtLeast(1),
            )
        }
    }
}
