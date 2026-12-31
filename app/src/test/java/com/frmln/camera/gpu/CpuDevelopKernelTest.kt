@file:Suppress("MagicNumber", "NestedBlockDepth")

package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.min

class CpuDevelopKernelTest {
    private val width = 64
    private val height = 64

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

    private fun reflectedLoader(
        raw: IntArray,
        w: Int,
        h: Int,
    ): RawStripLoader =
        RawStripLoader { top, rows, out ->
            for (i in 0 until rows + 32) {
                val line = abs(top + i - 16)
                val reflected = min(line, 2 * h - 2 - line)
                System.arraycopy(raw, reflected * w, out, i * w, w)
            }
        }

    @Test fun grayAndCfaPatternsMatchGpuReference() {
        val strip = IntArray(width * CpuDevelopKernel.BAND_ROWS)
        for (pattern in 0 until 4) {
            val raw =
                IntArray(width * height) { index ->
                    val x = index % width
                    val y = index / width
                    val site = (x and 1) + 2 * (y and 1)
                    if (x >= width / 2 && site == pattern) 350 else 180
                }
            val loader = reflectedLoader(raw, width, height)
            val p = verifyParams()
            p[3] = pattern.toFloat()
            val kernel = CpuDevelopKernel(width, height, p, loader)
            kernel.prepareAnchors()
            var top = 0
            while (top < height) {
                val rows = min(CpuDevelopKernel.BAND_ROWS, height - top)
                kernel.renderStrip(top, rows, strip)
                for (t in 0 until rows) {
                    val y = top + t
                    for (x in 0 until width) {
                        val pixel = strip[t * width + x]
                        assertEquals(255, pixel ushr 24)
                        val r = (pixel ushr 16) and 255
                        val g = (pixel ushr 8) and 255
                        val b = pixel and 255
                        if (x < width / 2 - 10) {
                            assertTrue("gray $r/$g/$b CFA$pattern", r in 114..122 && g in 114..122 && b in 114..122)
                        }
                        if (x >= width / 2 + 8 && (x and 1) == (pattern and 1) && (y and 1) == (pattern shr 1)) {
                            assertTrue("CFA $r/$g/$b pattern $pattern", r > b && r > g)
                        }
                    }
                }
                top += rows
            }
        }
    }

    @Test fun anchorsAndDerivedParamsArePopulated() {
        val raw = IntArray(width * height) { 180 }
        val p = verifyParams()
        val kernel = CpuDevelopKernel(width, height, p, reflectedLoader(raw, width, height))
        kernel.prepareAnchors()
        assertEquals(2f, p[37])
        assertEquals(height.toFloat(), p[38])
        assertEquals(0f, p[39])
        assertEquals(log2(0.01f), p[34], 1e-4f)
        assertEquals(log2(0.18f), p[35], 1e-4f)
        assertEquals(log2(0.9f), p[36], 1e-4f)
    }

    @Test fun overlappingStripBoundariesMatchWholeFrame() {
        val raw =
            IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                120 + ((x * 7 + y * 13) % 400)
            }
        val loader = reflectedLoader(raw, width, height)
        val p = verifyParams()
        val anchors = CpuDevelopKernel(width, height, p, loader)
        anchors.prepareAnchors()
        val params = p.copyOf()

        val banded = IntArray(width * height)
        val kernel = CpuDevelopKernel(width, height, params, loader)
        val strip = IntArray(width * CpuDevelopKernel.BAND_ROWS)
        for (top in 0 until height step CpuDevelopKernel.BAND_ROWS) {
            kernel.renderStrip(top, CpuDevelopKernel.BAND_ROWS, strip)
            System.arraycopy(strip, 0, banded, top * width, width * CpuDevelopKernel.BAND_ROWS)
        }

        val shifted = IntArray(width * CpuDevelopKernel.BAND_ROWS)
        val shiftKernel = CpuDevelopKernel(width, height, params.copyOf(), loader)
        shiftKernel.renderStrip(16, CpuDevelopKernel.BAND_ROWS, shifted)
        for (row in 0 until 32) {
            val dst = (16 + row) * width
            val src = row * width
            for (x in 0 until width) {
                assertEquals("row ${16 + row} x $x", banded[dst + x], shifted[src + x])
            }
        }
    }
}
