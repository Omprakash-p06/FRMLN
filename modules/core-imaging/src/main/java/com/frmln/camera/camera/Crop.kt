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

fun kelvin(id: Int?) =
    when (id) {
        3, 17 -> 2856.0
        1, 4, 9, 20 -> 5500.0
        2 -> 4000.0
        11, 22 -> 7500.0
        23 -> 5003.0
        else -> 6500.0
    }

