@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import com.frmln.camera.color.Profile
import com.frmln.camera.color.solve
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import kotlin.math.pow

/** Reads uncompressed, little-endian RAW16 strips written by the capture pipeline. */
internal class SensorNegative(private val io: RandomAccessFile) {
    private val root = Directory(io, io.block(0, 8).also { require(it.int == 0x002a4949) }.int)
    private val raw = if (root.value(262) == 32803) root else Directory(io, requireNotNull(root.value(330)))
    val width = requireNotNull(raw.value(256))
    val height = requireNotNull(raw.value(257))
    val orientation = root.value(274) ?: 1
    private val area = requireNotNull(raw.data(50829))
    private val top = area.getInt(0)
    private val left = area.getInt(4)
    private val activeWidth = area.getInt(12) - left
    private val activeHeight = area.getInt(8) - top

    init {
        require(width in 32..16384 && height in 32..16384 && width.toLong() * height <= 100_000_000)
        require(raw.value(259) == 1 && raw.value(258) == 16 && raw.value(262) == 32803)
        require(left >= 0 && top >= 0 && activeWidth in 1..width - left && activeHeight in 1..height - top)
    }

    fun region(): Crop {
        val origin = raw.data(50719)
        val size = raw.data(50720)
        val x = origin?.getInt(0) ?: 0
        val y = origin?.getInt(4) ?: 0
        val w = size?.getInt(0) ?: activeWidth
        val h = size?.getInt(4) ?: activeHeight
        val validX = x >= 0 && w in 1..activeWidth - x
        return if (validX && y >= 0 && h in 1..activeHeight - y) {
            Crop(left + x, top + y, w, h)
        } else {
            Crop(left, top, activeWidth, activeHeight)
        }
    }

    fun extract(
        target: File,
        bins: MosaicBins,
    ) {
        val offsets = requireNotNull(raw.data(273))
        val lengths = requireNotNull(raw.data(279))
        val rows = requireNotNull(raw.value(278))
        require(rows in 1..height)
        var line = 0

        fun readRow(row: ByteArray) {
            if (line % rows == 0) {
                require(lengths.int == minOf(rows, height - line) * row.size)
                io.seek(offsets.int.toLong())
            }
            io.readFully(row)
            line++
        }
        target.outputStream().buffered().use { output ->
            if (bins.step == 1) {
                val row = ByteArray(width * 2)
                repeat(height) {
                    readRow(row)
                    output.write(row)
                }
            } else {
                val pair = little(8 * bins.columns)
                bins.reduce(::readRow) { _, cells ->
                    pair.clear()
                    for (i in 0..1) {
                        for (x in 0 until bins.columns) {
                            val j = 4 * x + i * 2
                            pair.putShort(cells[j].toShort()).putShort(cells[j + 1].toShort())
                        }
                    }
                    output.write(pair.array())
                }
            }
        }
    }

    private fun numbers(tag: Int): DoubleArray? {
        val buf = root.data(tag) ?: raw.data(tag) ?: return null
        return DoubleArray(buf.remaining() / 8) {
            (buf.int.toDouble() / buf.int).also { require(it.isFinite()) }
        }
    }

    private fun matrix(tag: Int) = numbers(tag)?.let { v -> Array(3) { i -> DoubleArray(3) { v[i * 3 + it] } } }

    private fun profile(i: Int): Profile? {
        val color = matrix(50721 + i) ?: return null
        val kelvin = kelvin(root.value(50778 + i))
        val calibration = matrix(50723 + i)
        val forward = matrix(50964 + i)
        return if (calibration == null) {
            Profile(kelvin, color, forward = forward)
        } else {
            Profile(kelvin, color, calibration, forward)
        }
    }

    fun parameters(): FloatArray {
        val pattern = requireNotNull(raw.data(33422)).array().indexOf(0.toByte())
        require(pattern in 0..3)
        val p = shading(pattern)
        p[3] = pattern.toFloat()
        val black = requireNotNull(numbers(50714))
        p[8] = requireNotNull(raw.value(50717)).toFloat()
        repeat(4) { p[4 + it] = black[it % black.size].toFloat().also { b -> require(b in 0f..<p[8]) } }
        val n = requireNotNull(numbers(50728))
        val neutral = DoubleArray(3) { n[it] / n.max() }
        repeat(3) { p[9 + it] = neutral[it].toFloat() }
        p[14] = left.toFloat()
        p[15] = top.toFloat()
        p[16] = (activeWidth - 1).toFloat()
        p[17] = (activeHeight - 1).toFloat()
        val first = requireNotNull(profile(0))
        val transform = solve(neutral, first, profile(1) ?: first)
        repeat(9) { p[18 + it] = transform[it / 3][it % 3].toFloat() }
        p[27] = -1f
        p[28] = 2.0.pow(numbers(50730)?.firstOrNull() ?: 0.0).toFloat()
        val noise = raw.data(51041) ?: root.data(51041)
        val pairs = (noise?.remaining() ?: 0) / 16
        repeat(pairs) {
            p[32] += requireNotNull(noise).double.toFloat() / pairs
            p[33] += noise.double.toFloat() / pairs
        }
        if (pairs == 0) {
            p[32] = 0.0001f
            p[33] = 0.00001f
        }
        require(p.all { it.isFinite() })
        return p
    }

    private fun shading(pattern: Int): FloatArray {
        val data = raw.data(51009)?.order(ByteOrder.BIG_ENDIAN)
        var p = FloatArray(44) { if (it >= 40 || it == 12 || it == 13) 1f else 0f }
        if (data == null) return p
        repeat(data.int.also { require(it in 0..128) }) {
            val opcode = data.int
            data.position(data.position() + 8)
            val bytes = data.int
            require(bytes in 0..data.remaining())
            val start = data.position()
            if (opcode == 9) {
                val site = (data.getInt(start) and 1) * 2 + (data.getInt(start + 4) and 1)
                val color = site xor pattern
                val channel = if (color in 1..2) 1 + site / 2 else color
                val h = data.getInt(start + 32)
                val w = data.getInt(start + 36)
                require(w in 1..256 && h in 1..256 && bytes == 76 + 4 * w * h)
                if (p.size != 40 + 4 * w * h) p = FloatArray(40 + 4 * w * h) { if (it >= 40) 1f else 0f }
                p[12] = w.toFloat()
                p[13] = h.toFloat()
                repeat(w * h) { i -> p[40 + 4 * i + channel] = data.getFloat(start + 76 + i * 4) }
            }
            data.position(start + bytes)
        }
        return p
    }
}
