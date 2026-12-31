@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

fun little(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

fun RandomAccessFile.block(
    offset: Int,
    size: Int,
): ByteBuffer {
    require(offset >= 0 && size in 0..16_777_216 && offset.toLong() + size <= length())
    seek(offset.toLong())
    return little(size).also { readFully(it.array()) }
}

class Directory(private val io: RandomAccessFile, offset: Int) {
    private val entries = sortedMapOf<Int, ByteBuffer>()
    private val next: Int

    init {
        val count = if (offset == 0) 0 else io.block(offset, 2).short.toInt()
        require(count in 0..4096)
        repeat(count) {
            val entry = io.block(offset + 2 + it * 12, 12)
            entries[entry.getShort(0).toInt() and 65535] = entry
        }
        next = if (offset == 0) 0 else io.block(offset + 2 + count * 12, 4).int
    }

    fun value(tag: Int) = entries[tag]?.getInt(8)

    fun data(tag: Int): ByteBuffer? {
        val entry = entries[tag] ?: return null
        val unit =
            when (entry.getShort(2).toInt()) {
                1, 2, 7 -> 1
                3 -> 2
                4, 9, 11 -> 4
                5, 10, 12 -> 8
                else -> error("Unsupported TIFF type")
            }
        val size = Math.multiplyExact(entry.getInt(4), unit)
        require(size > 0)
        return if (size <= 4) {
            little(size).apply {
                put(entry.array(), 8, size)
                rewind()
            }
        } else {
            io.block(entry.getInt(8), size)
        }
    }

    fun field(
        tag: Int,
        type: Int,
        count: Int,
        bytes: ByteArray,
    ) {
        val entry = little(12).putShort(tag.toShort()).putShort(type.toShort()).putInt(count)
        if (bytes.size <= 4) {
            entry.put(bytes)
        } else {
            io.seek(io.length())
            if (io.length() % 2 != 0L) io.write(0)
            entry.putInt(Math.toIntExact(io.filePointer))
            io.write(bytes)
        }
        entries[tag] = entry
    }

    fun number(
        tag: Int,
        value: Int,
    ) = field(tag, 4, 1, little(4).putInt(value).array())

    fun ascii(
        tag: Int,
        value: String?,
    ) {
        if (value == null) return
        val bytes = (value + '\u0000').toByteArray(Charsets.US_ASCII)
        field(tag, 2, bytes.size, bytes)
    }

    fun rational(
        tag: Int,
        value: Double?,
        signed: Boolean = false,
    ) {
        if (value == null || !value.isFinite()) return
        val denominator = if (kotlin.math.abs(value) > 2000) 1000 else 1_000_000
        val data = little(8).putInt((value * denominator).roundToInt()).putInt(denominator)
        field(tag, if (signed) 10 else 5, 1, data.array())
    }

    fun append(): Int {
        io.seek(io.length())
        if (io.length() % 2 != 0L) io.write(0)
        val offset = Math.toIntExact(io.filePointer)
        io.write(little(2).putShort(entries.size.toShort()).array())
        entries.values.forEach { io.write(it.array()) }
        io.write(little(4).putInt(next).array())
        return offset
    }
}

