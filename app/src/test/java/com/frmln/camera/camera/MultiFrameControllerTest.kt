package com.frmln.camera.camera

import com.frmln.camera.ui.CameraMode
import com.frmln.camera.ui.CameraUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiFrameControllerTest {
    private fun testCaps(
        aeRange: IntRange = -12..12,
        shutterRange: LongRange = 1_000_000L..1_000_000_000L,
        isoRange: IntRange = 50..6400,
    ) = CameraCapabilities(
        cameraId = "0",
        supportsRawSensor = true,
        supportsManualSensor = true,
        supportsManualPostProcessing = true,
        preCorrectionActiveArray = SensorRect(0, 0, 4080, 3072),
        activeArray = SensorRect(0, 0, 4080, 3072),
        largestRawSize = 4080 to 3072,
        sensorOrientationDeg = 90,
        cfaArrangement = 0,
        blackLevelPattern = listOf(64, 64, 64, 64),
        whiteLevel = 1023,
        hasColorTransform1 = true,
        hasColorTransform2 = true,
        hasCalibrationTransform1 = true,
        hasCalibrationTransform2 = true,
        hasForwardMatrix1 = true,
        hasForwardMatrix2 = true,
        referenceIlluminant1 = 21,
        referenceIlluminant2 = 17,
        exposureTimeRangeNs = shutterRange,
        sensitivityRange = isoRange,
        maxFrameDurationNs = 1_000_000_000L,
        aeCompensationRange = aeRange,
        aeCompensationStep = 1f / 3f,
        postRawSensitivityBoostRange = 100..400,
        availableApertures = listOf(1.88f),
        availableFocalLengthsMm = listOf(5.56f),
        equivalent35mmFocalLength = 24,
        minFocusDistanceDiopters = 10f,
        hyperfocalDistanceDiopters = 0.5f,
        focusDistanceCalibration = 1,
        maxAfRegions = 1,
        maxAeRegions = 1,
        supportsOpticalStabilization = true,
        supportsHotPixelMap = true,
        diagnostics = emptyList(),
    )

    @Test
    fun autoModeBracketsThreeStepsWithSuffixesAndEvIndices() {
        val base = CameraUiState(mode = CameraMode.P, evIndex = 0, capabilities = testCaps())
        val plan = MultiFrameController.planBracket(base)
        assertEquals(listOf(-1, 0, 1), plan.map { it.offsetEv })
        assertEquals(listOf("_AEB-1", "_AEB0", "_AEB+1"), plan.map { it.suffix })
        assertEquals(listOf(-3, 0, 3), plan.map { it.state.evIndex })
        assertTrue(plan.none { it.clamped })
    }

    @Test
    fun autoModeClampsAtHardwareAeLimit() {
        val base = CameraUiState(mode = CameraMode.P, evIndex = 11, capabilities = testCaps(aeRange = -12..12))
        val plan = MultiFrameController.planBracket(base)
        assertEquals(12, plan.last().state.evIndex)
        assertTrue(plan.last().clamped)
    }

    @Test
    fun manualModeScalesShutterAndSpillsResidualToIsoWhenClamped() {
        val base =
            CameraUiState(
                mode = CameraMode.M,
                shutter = 1_000_000_000L,
                sensitivity = 400,
                capabilities = testCaps(shutterRange = 1_000_000L..1_000_000_000L, isoRange = 50..6400),
            )
        val plan = MultiFrameController.planBracket(base)
        assertEquals(500_000_000L, plan[0].state.shutter)
        assertEquals(400, plan[0].state.sensitivity)
        assertEquals(1_000_000_000L, plan[2].state.shutter)
        assertEquals(800, plan[2].state.sensitivity)
        assertFalse(plan[2].clamped)
    }
}
