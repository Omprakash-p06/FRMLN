package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Test

class NoiseReductionTest {
    @Test
    fun respectsBaseIsoNoiseAndHighlights() {
        NoiseReduction.entries.forEach { assertEquals(0f, it.level(160), 0f) }
        assertEquals(0f, NoiseReduction.OFF.level(3200), 0f)
        assertEquals(0f, noiseStrength(0.75f, 0.00001f, 0.02f), 0f)
        assertEquals(0f, noiseStrength(0.75f, 0.001f, 0.5f), 0f)
        assertEquals(0.45f, noiseStrength(NoiseReduction.LOW.level(800), 0.001f, 0.02f), 0f)
        assertEquals(0.75f, noiseStrength(NoiseReduction.MED.level(800), 0.001f, 0.02f), 0f)
    }
}
