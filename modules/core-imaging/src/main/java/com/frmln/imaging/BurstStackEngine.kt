package com.frmln.imaging
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object BurstStackEngine {
    fun stack(
        files: List<File>,
        w: Int,
        h: Int,
        pattern: Int,
    ): File {
        require(files.size in 2..8)
        val frames =
            files.map { file ->
                RandomAccessFile(file, "r").use { io ->
                    require(io.length() == 2L * w * h)
                    io.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        0,
                        io.length(),
                    ).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                }
            }

        fun read(
            i: Int,
            x: Int,
            y: Int,
        ) = frames[i][y * w + x].toInt() and 65535
        val green = 1 xor (pattern and 1)

        fun align(
            index: Int,
            bx: Int,
            by: Int,
        ): Pair<Int, Int> {
            var dx = 0
            var dy = 0
            for (step in listOf(8, 4, 2)) {
                var best = Double.MAX_VALUE
                val cx = dx
                val cy = dy
                for (sy in cy - step..cy + step step step)for (sx in cx - step..cx + step step step) {
                    var sum = 0.0
                    var n = 0
                    for (y in by until min(h, by + 128) step 8)for (x in bx + green until min(w, bx + 128) step 8) {
                        if (x + sx in 0 until w && y + sy in 0 until h) {
                            sum += abs(read(0, x, y) - read(index, x + sx, y + sy))
                            n++
                        }
                    }
                    val cost = sum / max(n, 1) + .02 * (abs(sx) + abs(sy))
                    if (n > 0 && cost < best) {
                        dx = sx
                        dy = sy
                        best = cost
                    }
                }
            }
            return dx to dy
        }
        val output = File(files.first().parentFile, "stack.raw")
        val samples = IntArray(files.size)
        val deviations = IntArray(files.size)
        output.outputStream().buffered().use { out ->
            for (by in 0 until h step 128) {
                val blocks =
                    (0 until w step 128).map {
                            bx ->
                        frames.indices.map { if (it == 0)0 to 0 else align(it, bx, by) }
                    }
                for (y in by until min(by + 128, h))for (x in 0 until w) {
                    var count = 0
                    blocks[x / 128].forEachIndexed { i, shift ->
                        val u = x + shift.first
                        val v = y + shift.second
                        if (u in 0 until w && v in 0 until h)samples[count++] = read(i, u, v)
                    }
                    samples.sort(0, count)
                    val median = samples[(count - 1) / 2]
                    repeat(count) { deviations[it] = abs(samples[it] - median) }
                    deviations.sort(0, count)
                    val threshold = max(12, 4 * deviations[count / 2])
                    var sum = 0
                    var n = 0
                    repeat(count) {
                        if (abs(samples[it] - median) <= threshold) {
                            sum += samples[it]
                            n++
                        }
                    }
                    val value = (sum + n / 2) / n
                    out.write(value and 255)
                    out.write(value ushr 8)
                }
            }
        }
        return output
    }
}
