package com.frmln.camera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExposureLaddersTest {
    @Test
    fun filtersStandardShuttersAndIsosWithinHardwareRanges() {
        val shutters = ExposureLadders.availableShutters(1_000_000L..1_000_000_000L)
        assertTrue(shutters.all { it in 1_000_000L..1_000_000_000L })
        assertTrue(shutters.contains(33_333_333L))
        assertTrue(shutters.contains(16_666_667L))

        val isos = ExposureLadders.availableIsos(100..3200)
        assertEquals(100, isos.first())
        assertEquals(3200, isos.last())
        assertTrue(isos.contains(1600))
        assertTrue(isos.contains(2000))
        assertTrue(isos.contains(2500))
    }

    @Test
    fun stepsShutterAndIsoWithBoundaryClamping() {
        val isoRange = 100..400
        val up = ExposureLadders.stepIso(currentIso = 200, delta = 1, range = isoRange)
        assertEquals(250, up.value)
        assertFalse(up.clamped)

        val clampTop = ExposureLadders.stepIso(currentIso = 400, delta = 1, range = isoRange)
        assertEquals(400, clampTop.value)
        assertTrue(clampTop.clamped)

        val shutterRange = 1_000_000L..66_666_667L
        val faster = ExposureLadders.stepShutter(currentNs = 33_333_333L, delta = 1, range = shutterRange)
        assertEquals(16_666_667L, faster.value)
        assertFalse(faster.clamped)

        val clampSlow = ExposureLadders.stepShutter(currentNs = 66_666_667L, delta = -1, range = shutterRange)
        assertEquals(66_666_667L, clampSlow.value)
        assertTrue(clampSlow.clamped)
    }

    @Test
    fun formatsDrumShutterLabelsCompactly() {
        assertEquals("30", ExposureLadders.formatDrumShutter(33_333_333L))
        assertEquals("60", ExposureLadders.formatDrumShutter(16_666_667L))
        assertEquals("1000", ExposureLadders.formatDrumShutter(1_000_000L))
        assertEquals("1\"", ExposureLadders.formatDrumShutter(1_000_000_000L))
        assertEquals("2\"", ExposureLadders.formatDrumShutter(2_000_000_000L))
    }

    @Test
    fun curtainOrderIncreasesMonotonicallyInPortraitHeight() {
        val order = FramelineRatio.curtainOrder()
        assertEquals(FramelineRatio.entries.size, order.size)
        for (i in 1 until order.size) {
            assertTrue(order[i].portraitHeightRatio > order[i - 1].portraitHeightRatio)
        }
        assertEquals(FramelineRatio.ONE_ONE, order.first())
        assertEquals(FramelineRatio.TWO_ONE, order.last())
    }
}
