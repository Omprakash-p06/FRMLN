package com.frmln.camera.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class MosaicBinsTest {
    @Test
    fun preservesBayerPhaseWhileAveraging() {
        val bins = MosaicBins(8, 4, 4)
        var row = 0
        bins.reduce({ data ->
            for (x in 0..7) data[x * 2] = (row * 10 + x).toByte()
            row++
        }) { _, values -> assertArrayEquals(intArrayOf(11, 12, 21, 22, 15, 16, 25, 26), values) }
    }
}
