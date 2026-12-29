package com.frmln.camera.camera

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

// Append a replacement IFD0 without moving strips, MakerNotes or nested IFDs.
@Suppress("MagicNumber")
fun patchCrop(
    file: File,
    a: Int,
    b: Int,
) {
    java.io.RandomAccessFile(file, "rw").use { io ->
        fun read(
            offset: Long,
            n: Int,
        ): ByteBuffer {
            require(offset >= 0 && offset + n <= io.length())
            io.seek(offset)
            return ByteBuffer.wrap(ByteArray(n).also(io::readFully)).order(ByteOrder.LITTLE_ENDIAN)
        }
        val head = read(0, 8)
        require(head.int == 0x002a4949)
        val start = head.int.toLong()
        val count = read(start, 2).short.toInt()
        require(count in 1..4096)
        val entries = sortedMapOf<Int, ByteArray>()
        repeat(count) { i ->
            val entry = read(start + 2 + 12L * i, 12)
            entries[entry.short.toInt() and 65535] = entry.array()
        }
        val next = read(start + 2 + 12L * count, 4).int
        val active = ByteBuffer.wrap(requireNotNull(entries[50829])).order(ByteOrder.LITTLE_ENDIAN)
        require(active.getShort(2).toInt() == 4 && active.getInt(4) == 4)
        val bounds = read(active.getInt(8).toLong(), 16)
        val region = crop(bounds.getInt(12) - bounds.getInt(4), bounds.getInt(8) - bounds.getInt(0), a, b)
        io.seek(io.length())
        if (io.length() % 2L != 0L) io.write(0)

        fun put(
            tag: Int,
            x: Int,
            y: Int,
        ) {
            val offset = Math.toIntExact(io.filePointer)
            io.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(x).putInt(y).array())
            entries[tag] =
                ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(tag.toShort()).putShort(4).putInt(2).putInt(offset).array()
        }
        put(50719, region.x, region.y)
        put(50720, region.width, region.height)
        val ptr = Math.toIntExact(io.filePointer)
        io.writeShort(java.lang.Short.reverseBytes(entries.size.toShort()).toInt())
        entries.values.forEach(io::write)
        io.writeInt(Integer.reverseBytes(next))
        io.seek(4)
        io.writeInt(Integer.reverseBytes(ptr))
        check(read(4, 4).int == ptr)
    }
}
