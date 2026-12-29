package com.frmln.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RawJpgCombinerTest {
    private fun rgb(
        r: Int,
        g: Int,
        b: Int,
    ): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun neutralGrayIsPreservedWithoutChromaShift() {
        val w = 8
        val h = 8
        val jpg = IntArray(w * h) { rgb(128, 128, 128) }
        val dng = IntArray(w * h) { idx -> if (idx % 2 == 0) rgb(140, 140, 140) else rgb(116, 116, 116) }

        val out = RawJpgCombiner.fuseLuminanceDetail(jpg, dng, w, h)
        out.forEach { px ->
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            assertEquals("Neutral pixel must keep R==G", r, g)
            assertEquals("Neutral pixel must keep G==B", g, b)
        }
    }

    @Test
    fun edgeAcutanceImprovesFromHighFrequencyRawDetail() {
        val w = 16
        val h = 16
        // Soft blurred JPG step edge vs crisp 16-bit DNG step edge
        val jpg =
            IntArray(w * h) { idx ->
                val x = idx % w
                val v =
                    when {
                        x < 7 -> 90
                        x == 7 -> 115
                        x == 8 -> 135
                        else -> 160
                    }
                rgb(v, v, v)
            }
        val dng =
            IntArray(w * h) { idx ->
                val x = idx % w
                val v = if (x < 8) 90 else 160
                rgb(v, v, v)
            }

        val out = RawJpgCombiner.fuseLuminanceDetail(jpg, dng, w, h)
        val row = 8
        val beforeGradient = abs(((jpg[row * w + 8] shr 16) and 0xFF) - ((jpg[row * w + 7] shr 16) and 0xFF))
        val afterGradient = abs(((out[row * w + 8] shr 16) and 0xFF) - ((out[row * w + 7] shr 16) and 0xFF))
        assertTrue(
            "Expected sharper edge gradient after RAW+JPG fusion (before=$beforeGradient, after=$afterGradient)",
            afterGradient > beforeGradient,
        )
    }

    @Test
    fun highlightRecoveryPullsClippedJpgHighlightsUsingRawLatitude() {
        val w = 8
        val h = 8
        val jpg = IntArray(w * h) { rgb(252, 252, 252) }
        val dng = IntArray(w * h) { rgb(210, 210, 210) }

        var lastProgress = 0f
        val out =
            RawJpgCombiner.fuseLuminanceDetail(jpg, dng, w, h) { p ->
                assertTrue("Progress must be monotonic", p >= lastProgress)
                lastProgress = p
            }
        assertEquals(1f, lastProgress, 0.001f)
        val centerLuma = (out[4 * w + 4] shr 16) and 0xFF
        assertTrue("Expected highlight pull below 252 (got $centerLuma)", centerLuma < 248)
        assertTrue("Expected highlight to stay bright above 210 (got $centerLuma)", centerLuma > 215)
    }

    @Test
    fun colorDifferenceChannelsRemainIntactOnGradedLook() {
        val w = 8
        val h = 8
        // Graded CHRM-like warm midtone pixel
        val jpg = IntArray(w * h) { rgb(180, 140, 110) }
        val dng =
            IntArray(w * h) { idx ->
                val bright = (idx / w + idx % w) % 2 == 0
                if (bright) rgb(150, 150, 150) else rgb(130, 130, 130)
            }

        val out = RawJpgCombiner.fuseLuminanceDetail(jpg, dng, w, h)
        val center = out[4 * w + 4]
        val r = (center shr 16) and 0xFF
        val g = (center shr 8) and 0xFF
        val b = center and 0xFF
        assertEquals("R-G chroma offset must be preserved", 40, r - g)
        assertEquals("G-B chroma offset must be preserved", 30, g - b)
    }
}
