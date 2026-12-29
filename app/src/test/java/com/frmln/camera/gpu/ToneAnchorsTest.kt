package com.frmln.camera.gpu

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import kotlin.math.log2

class ToneAnchorsTest {
    @Test fun ranks() {
        assertArrayEquals(FloatArray(3), ToneAnchors.calculate(List(1000) { 1f }), 0f)
        assertArrayEquals(
            floatArrayOf(log2(50f), log2(500f), log2(995f)),
            ToneAnchors.calculate(List(1000) { 1000f - it }),
            0f,
        )
    }
}
