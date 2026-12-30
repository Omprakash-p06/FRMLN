@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.graphics.Bitmap
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.pow
import kotlin.math.roundToInt

/** Average each Bayer site independently. Only complete 2x2 cells participate. */
internal class MosaicBins(private val width: Int, private val height: Int, edge: Int) {
    val step = if (edge == 0) 1 else (maxOf(width, height) / edge).coerceIn(1, 16)
    val columns = width / (2 * step)
    val rows = height / (2 * step)

    fun reduce(
        read: (ByteArray) -> Unit,
        emit: (Int, IntArray) -> Unit,
    ) {
        val input = ByteArray(width * 2)
        val line = IntArray(columns * 4)
        repeat(rows) { y ->
            line.fill(0)
            repeat(2 * step) { j ->
                read(input)
                var offset = 0
                for (x in 0 until columns) {
                    val dest = x * 4 + 2 * (j and 1)
                    repeat(step) {
                        line[dest] += (input[offset].toInt() and 255) + ((input[offset + 1].toInt() and 255) shl 8)
                        line[dest + 1] +=
                            (input[offset + 2].toInt() and 255) + ((input[offset + 3].toInt() and 255) shl 8)
                        offset += 4
                    }
                }
            }
            for (i in line.indices) line[i] = (line[i] + step * step / 2) / (step * step)
            emit(y, line)
        }
    }

    fun scale(
        p: FloatArray,
        region: Crop,
    ): Crop {
        for (i in 14..17) p[i] /= step.toFloat()
        val x = region.x / step
        val y = region.y / step
        return Crop(x, y, minOf(region.width / step, 2 * columns - x), minOf(region.height / step, 2 * rows - y))
    }
}

internal fun neutralThumbnail(
    raw: File,
    dimensions: Pair<Int, Int>,
    p: FloatArray,
): Bitmap {
    val bins = MosaicBins(dimensions.first, dimensions.second, 2048)
    val bitmap = Bitmap.createBitmap(bins.columns, bins.rows, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(bins.columns)
    val pattern = p[3].toInt()
    val rgb = FloatArray(4)
    val gains = FloatArray(4)
    val gridWidth = p[12].toInt()
    val gridHeight = p[13].toInt()
    raw.inputStream().buffered().use { input ->
        bins.reduce({ row -> check(input.read(row) == row.size) }) { y, samples ->
            val gy = y.toFloat() / bins.rows * (gridHeight - 1)
            for (x in pixels.indices) {
                val gx = x.toFloat() / bins.columns * (gridWidth - 1)
                interpolateGrid(p, gx, gy, gains)
                for (site in 0..3) {
                    val color = site xor pattern
                    val channel = if (color in 1..2) 1 + site / 2 else color
                    val black = p[4 + site]
                    rgb[color] = (samples[4 * x + site] - black) / (p[8] - black) * gains[channel]
                }
                pixels[x] = displayPixel(p, rgb[0], (rgb[1] + rgb[2]) / 2, rgb[3])
            }
            bitmap.setPixels(pixels, 0, bins.columns, 0, y, bins.columns, 1)
        }
    }
    return if (maxOf(bitmap.width, bitmap.height) <= 1024) bitmap else bitmap.fit(1024).also { bitmap.recycle() }
}

private fun interpolateGrid(
    p: FloatArray,
    x: Float,
    y: Float,
    out: FloatArray,
) {
    val cols = p[12].toInt()
    val top = 40 + 4 * (x.toInt() + cols * y.toInt())
    val right = if (x.toInt() + 1 < cols) 4 else 0
    val down = if (y.toInt() + 1 < p[13].toInt()) cols * 4 else 0
    val fx = x - x.toInt()
    val fy = y - y.toInt()
    for (i in 0..3) {
        val a = top + i
        val b = a + down
        val upper = p[a] + fx * (p[a + right] - p[a])
        val lower = p[b] + fx * (p[b + right] - p[b])
        out[i] = upper + fy * (lower - upper)
    }
}

private val codes =
    IntArray(4097) {
        val linear = it / 4096.0
        val encoded = if (linear <= 0.0031308) linear * 12.92 else 1.055 * linear.pow(1.0 / 2.4) - 0.055
        (encoded * 255).roundToInt()
    }

private fun displayPixel(
    p: FloatArray,
    r: Float,
    g: Float,
    b: Float,
): Int {
    val x = p[18] * r + p[19] * g + p[20] * b
    val y = p[21] * r + p[22] * g + p[23] * b
    val z = p[24] * r + p[25] * g + p[26] * b

    fun code(v: Float) = codes[(v * 4096).roundToInt().coerceIn(0, 4096)]
    val red = code(2.034076f * x - 0.727334f * y - 0.306742f * z)
    val green = code(-0.228813f * x + 1.23173f * y - 0.002917f * z)
    val blue = code(-0.00857f * x - 0.153287f * y + 1.161856f * z)
    return (255 shl 24) or (red shl 16) or (green shl 8) or blue
}

internal fun Bitmap.fit(edge: Int): Bitmap {
    val factor = edge.toFloat() / maxOf(width, height)
    return Bitmap.createScaledBitmap(this, (width * factor).roundToInt(), (height * factor).roundToInt(), true)
}

// Replace the small RGB preview only. The original RAW directory and its offsets stay intact.
internal fun Directory.preview(
    io: RandomAccessFile,
    bitmap: Bitmap,
) {
    require(value(262) == 2 && value(259) == 1 && value(277) == 3)
    val width = bitmap.width
    val height = bitmap.height
    val row = IntArray(width)
    val bytes = ByteArray(width * 3)
    io.seek(io.length())
    val offset = Math.toIntExact(io.filePointer)
    for (y in 0 until height) {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        for (x in row.indices) {
            bytes[3 * x] = (row[x] ushr 16).toByte()
            bytes[3 * x + 1] = (row[x] ushr 8).toByte()
            bytes[3 * x + 2] = row[x].toByte()
        }
        io.write(bytes)
    }
    number(256, width)
    number(257, height)
    number(273, offset)
    number(278, height)
    number(279, height * width * 3)
}
