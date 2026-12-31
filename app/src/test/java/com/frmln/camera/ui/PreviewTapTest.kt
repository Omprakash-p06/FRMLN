package com.frmln.camera.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewTapTest {
    @Test
    fun mapsDisplayedSquareToMiddleOfPortraitBuffer() {
        val scale = 4f / 3f
        assertEquals(.125f, uncropTap(0f, scale), 1e-6f)
        assertEquals(.5f, uncropTap(.5f, scale), 1e-6f)
        assertEquals(.875f, uncropTap(1f, scale), 1e-6f)
        assertEquals(.1f, uncropTap(.1f, 1f), 1e-6f)
    }
}
