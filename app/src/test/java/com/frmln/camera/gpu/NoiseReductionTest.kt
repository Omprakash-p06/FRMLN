package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Test

class NoiseReductionTest {
    @Test
    fun respectsBaseIsoNoiseAndHighlights() {
        assertEquals(0.75f * 0.55f, NoiseReduction.MED.level(160), 0f)
        assertEquals(0f, NoiseReduction.OFF.level(3200), 0f)
        assertEquals(0.75f * 0.65f, noiseStrength(0.75f, 0.00001f, 0.02f), 0f)
        assertEquals(0.75f * 0.35f, noiseStrength(0.75f, 0.001f, 0.9f), 1e-6f)
        assertEquals(0.45f, noiseStrength(NoiseReduction.LOW.level(800), 0.001f, 0.02f), 0f)
        assertEquals(0.75f, noiseStrength(NoiseReduction.MED.level(800), 0.001f, 0.02f), 0f)
    }
}
