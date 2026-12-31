@file:Suppress("MagicNumber", "NestedBlockDepth", "LongParameterList")

package com.frmln.camera.gpu

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import com.frmln.camera.camera.Crop
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.min

/**
 * Bounded CPU fallback renderer. Processes 32-row strips with a fixed workspace and the same
 * calibration, demosaic, spatial, grade, LUT and JPEG pipeline as the GPU backends.
 */
private const val CPU_BAND_YIELD_MS = 1L

class CpuDevelopBackend : RenderBackend {
    override val portable: Boolean = true
    override val capabilities: GpuCapabilityProfiler.Capabilities =
        GpuCapabilityProfiler.Capabilities(0, 0, 0)
    override val adapter: GpuCapabilityProfiler.AdapterIdentity =
        GpuCapabilityProfiler.AdapterIdentity("", "", "", "")
    override val deviceLost: Boolean = false

    override fun verify() {
        val width = VERIFY_SIZE
        val height = VERIFY_SIZE
        for (pattern in 0 until 4) {
            val raw =
                IntArray(width * height) { index ->
                    val x = index % width
                    val y = index / width
                    val site = (x and 1) + 2 * (y and 1)
                    if (x >= width / 2 && site == pattern) 350 else 180
                }
            val p = verifyParams()
            p[3] = pattern.toFloat()
            val loader =
                RawStripLoader { top, rows, out ->
                    fillReflected(raw, width, height, top, rows, out)
                }
            val kernel = CpuDevelopKernel(width, height, p, loader)
            kernel.prepareAnchors()
            check(kotlin.math.abs(p[35] - log2(0.18f)) < 0.001f) { "CPU tone anchor ${p[35]}" }
            check(p[38] == height.toFloat()) { "CPU anchor height" }
            val strip = IntArray(width * CpuDevelopKernel.BAND_ROWS)
            var top = 0
            while (top < height) {
                val rows = min(CpuDevelopKernel.BAND_ROWS, height - top)
                kernel.renderStrip(top, rows, strip)
                for (t in 0 until rows) {
                    val y = top + t
                    for (x in 0 until width) {
                        val pixel = strip[t * width + x]
                        val r = (pixel ushr 16) and 255
                        val g = (pixel ushr 8) and 255
                        val b = pixel and 255
                        check(pixel ushr 24 == 255) { "CPU alpha mismatch" }
                        if (x < width / 2 - 10) {
                            check(r in 114..122 && g in 114..122 && b in 114..122) {
                                "CPU gray $r/$g/$b CFA$pattern at $x,$y"
                            }
                        }
                        if (x >= width / 2 + 8 &&
                            (x and 1) == (pattern and 1) &&
                            (y and 1) == (pattern shr 1)
                        ) {
                            check(r > b && r > g) { "CPU CFA mismatch $r/$g/$b CFA$pattern" }
                        }
                    }
                }
                top += rows
            }
        }
        verifyStripBoundaries()
    }

    private fun verifyStripBoundaries() {
        val width = VERIFY_SIZE
        val height = VERIFY_SIZE
        val raw =
            IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                val site = (x and 1) + 2 * (y and 1)
                if (x >= width / 2 && site == 0) 350 else 180 + (y / 8) * 10
            }
        val loader =
            RawStripLoader { top, rows, out ->
                fillReflected(raw, width, height, top, rows, out)
            }
        val base = verifyParams()
        base[3] = 0f
        base[37] = 2f
        base[38] = height.toFloat()
        val banded = IntArray(width * height)
        val strip = IntArray(width * CpuDevelopKernel.BAND_ROWS)
        val bandKernel = CpuDevelopKernel(width, height, base.copyOf(), loader)
        for (top in 0 until height step CpuDevelopKernel.BAND_ROWS) {
            bandKernel.renderStrip(top, CpuDevelopKernel.BAND_ROWS, strip)
            System.arraycopy(strip, 0, banded, top * width, width * CpuDevelopKernel.BAND_ROWS)
        }
        val shifted = IntArray(width * CpuDevelopKernel.BAND_ROWS)
        val shiftKernel = CpuDevelopKernel(width, height, base.copyOf(), loader)
        shiftKernel.renderStrip(16, CpuDevelopKernel.BAND_ROWS, shifted)
        for (row in 16 until 48) {
            for (x in 0 until width) {
                check(shifted[(row - 16) * width + x] == banded[row * width + x]) {
                    "CPU strip boundary mismatch at $x,$row"
                }
            }
        }
    }

    @Suppress("LongParameterList")
    override fun render(
        file: File,
        dimensions: Pair<Int, Int>,
        crop: Crop,
        params: FloatArray,
        target: File,
        bandRows: Int,
        onBandProgress: (Float) -> Unit,
    ) {
        val (width, height) = dimensions
        val working = params.copyOf()
        val started = SystemClock.elapsedRealtime()
        val bitmap = createBitmap(crop.width, crop.height)
        try {
            RandomAccessFile(file, "r").use { io ->
                val rowBytes = ByteArray(width * 2)
                val loader =
                    RawStripLoader { top, rows, out ->
                        loadRows(io, width, height, top, rows, rowBytes, out)
                    }
                val kernel = CpuDevelopKernel(width, height, working, loader)
                kernel.prepareAnchors()
                val colors = IntArray(crop.width * CpuDevelopKernel.BAND_ROWS)
                val strip = IntArray(width * CpuDevelopKernel.BAND_ROWS)
                var top = 0
                while (top < crop.height) {
                    val count = min(CpuDevelopKernel.BAND_ROWS, crop.height - top)
                    kernel.renderStrip(crop.y + top, count, strip)
                    for (j in 0 until count) {
                        System.arraycopy(strip, j * width + crop.x, colors, j * crop.width, crop.width)
                    }
                    bitmap.setPixels(colors, 0, crop.width, 0, top, crop.width, count)
                    onBandProgress(((top + count).toFloat() / crop.height).coerceIn(0f, 1f))
                    top += count
                    if (top < crop.height) SystemClock.sleep(CPU_BAND_YIELD_MS)
                }
            }
            val ready = SystemClock.elapsedRealtime()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, DEVELOP_JPEG_QUALITY, it)) }
            val encoded = SystemClock.elapsedRealtime()
            android.util.Log.i("FRMLN", "cpu develop ms=${ready - started} encode ms=${encoded - ready}")
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() = Unit

    fun linear(
        file: File,
        width: Int,
        height: Int,
        params: FloatArray,
        accept: (Int, Float, Float, Float) -> Unit,
    ) {
        RandomAccessFile(file, "r").use { io ->
            val rowBytes = ByteArray(width * 2)
            val kernel =
                CpuDevelopKernel(
                    width,
                    height,
                    params,
                    RawStripLoader {
                            top,
                            rows,
                            out,
                        ->
                        loadRows(io, width, height, top, rows, rowBytes, out)
                    },
                )
            kernel.prepareAnchors()
            kernel.linearSink = accept
            val strip = IntArray(width * CpuDevelopKernel.BAND_ROWS)
            for (top in 0 until height step CpuDevelopKernel.BAND_ROWS) {
                kernel.renderStrip(top, min(height - top, CpuDevelopKernel.BAND_ROWS), strip)
                if (top + CpuDevelopKernel.BAND_ROWS < height) SystemClock.sleep(CPU_BAND_YIELD_MS)
            }
        }
    }

    private fun loadRows(
        io: RandomAccessFile,
        width: Int,
        height: Int,
        top: Int,
        rows: Int,
        rowBytes: ByteArray,
        out: IntArray,
    ) {
        var index = 0
        for (i in 0 until rows + RAW_HALO) {
            val line = abs(top + i - 16)
            val reflected = min(line, 2 * height - 2 - line)
            io.seek(reflected.toLong() * width * 2L)
            io.readFully(rowBytes)
            for (x in 0 until width) {
                out[index++] =
                    (rowBytes[x * 2].toInt() and 255) or
                    ((rowBytes[x * 2 + 1].toInt() and 255) shl 8)
            }
        }
    }

    private fun fillReflected(
        raw: IntArray,
        width: Int,
        height: Int,
        top: Int,
        rows: Int,
        out: IntArray,
    ) {
        for (i in 0 until rows + RAW_HALO) {
            val line = abs(top + i - 16)
            val reflected = min(line, 2 * height - 2 - line)
            System.arraycopy(raw, reflected * width, out, i * width, width)
        }
    }

    private fun verifyParams(): FloatArray {
        val p = FloatArray(44)
        for (i in listOf(8, 9, 10, 11, 12, 13, 16, 17, 18, 22, 26, 28, 40, 41, 42, 43)) {
            p[i] = 1f
        }
        p[8] = 1000f
        p[33] = 0.00001f
        p[35] = log2(0.18f)
        return p
    }

    private companion object {
        const val VERIFY_SIZE = 64
        const val RAW_HALO = 32
    }
}
