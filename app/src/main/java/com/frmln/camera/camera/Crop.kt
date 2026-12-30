package com.frmln.camera.camera

import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.min

data class Crop(val x: Int, val y: Int, val width: Int, val height: Int)

fun crop(
    w: Int,
    h: Int,
    a: Int,
    b: Int,
): Crop {
    require(w > 0 && h > 0 && a > 0 && b > 0)
    val unit = min(w / a, h / b) and 1.inv()
    require(unit > 0)
    return Crop((w - a * unit) / 2 and 1.inv(), (h - b * unit) / 2 and 1.inv(), a * unit, b * unit)
}

fun spool(
    data: ByteBuffer,
    w: Int,
    h: Int,
    stride: Int,
    file: File,
) {
    val bytes = Math.multiplyExact(w, 2)
    require(w > 0 && h > 0 && stride >= bytes && data.remaining() >= (h - 1L) * stride + bytes)
    val digest = MessageDigest.getInstance("SHA-256")
    val row = ByteArray(bytes)
    val origin = data.position()
    file.outputStream().buffered().use { out ->
        repeat(h) { y ->
            data.position(origin + y * stride)
            data.get(row)
            digest.update(row)
            out.write(row)
        }
    }
    check(file.length() == bytes.toLong() * h)
    val expected = digest.digest()
    file.inputStream().buffered().use { input ->
        repeat(h) {
            check(input.read(row) == bytes)
            digest.update(row)
        }
    }
    check(expected.contentEquals(digest.digest()))
}

// Commit the new root only once all nested directories are complete.
@Suppress("MagicNumber")
internal fun patchCrop(
    file: File,
    state: com.frmln.camera.ui.CameraUiState,
    metadata: CaptureMetadata,
    thumbnail: android.graphics.Bitmap?,
) {
    java.io.RandomAccessFile(file, "rw").use { io ->
        val head = io.block(0, 8)
        require(head.int == 0x002a4949)
        val root = Directory(io, head.int)
        root.identity(io, metadata, state.gps)
        val a = state.ratio.longSide
        val b = state.ratio.shortSide
        val child = root.value(330)?.let { Directory(io, it) }
        val raw = if (root.value(262) == 32803) root else requireNotNull(child)
        val bounds = requireNotNull(raw.data(50829))
        val region = crop(bounds.getInt(12) - bounds.getInt(4), bounds.getInt(8) - bounds.getInt(0), a, b)
        raw.field(50719, 4, 2, little(8).putInt(region.x).putInt(region.y).array())
        raw.field(50720, 4, 2, little(8).putInt(region.width).putInt(region.height).array())
        if (child != null) {
            val preview = if (raw === root) child else root
            if (thumbnail != null) preview.preview(io, thumbnail)
            root.number(330, child.append())
        }
        val ptr = root.append()
        io.seek(4)
        io.write(little(4).putInt(ptr).array())
    }
}
