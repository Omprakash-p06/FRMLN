package com.frmln.camera.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.security.MessageDigest

@Suppress("MagicNumber")
internal object ThumbnailCache {
    fun key(
        uri: String,
        edge: Int,
    ): String {
        val hash = MessageDigest.getInstance("SHA-256").digest("$uri:$edge".toByteArray())
        return "thumbv3_" + hash.joinToString("") { "%02x".format(it) }
    }

    fun trim(
        dir: File,
        budget: Long,
    ) {
        val files = dir.listFiles().orEmpty().filter { it.name.startsWith("thumbv3_") }
        var bytes = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (bytes <= budget)break
            val length = file.length()
            if (file.delete())bytes -= length
        }
    }

    private val memory =
        object : android.util.LruCache<String, Bitmap>(16 * 1024 * 1024) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ) = value.allocationByteCount
        }
    private val locks = Array(3) { Any() }

    fun read(
        context: Context,
        uri: Uri,
        edge: Int,
    ): Bitmap {
        val dir = File(context.cacheDir, "thumbs")
        val id = key(uri.toString(), edge)
        if (edge > 512)return decode(context, uri, edge)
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
        if (edge <= 512 && target.exists()) {
            BitmapFactory.decodeFile(target.path)?.let {
                target.setLastModified(System.currentTimeMillis())
                return it
            }
        }
        val image = decode(context, uri, edge)
        if (edge <= 512) {
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, "pending-$id")
                tmp.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
                check(tmp.renameTo(target))
                trim(dir, 64L * 1024 * 1024)
            }
        }
        return image
    }

    private fun decode(
        context: Context,
        uri: Uri,
        edge: Int,
    ): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val image =
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(
                    ((maxOf(info.size.width, info.size.height) + edge - 1) / edge).coerceAtLeast(1),
                )
            }
        return image
    }
}
