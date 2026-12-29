package com.frmln.camera.ui

import com.frmln.camera.camera.CameraCapabilities
import com.frmln.camera.camera.SensorRect
import com.frmln.camera.gpu.GpuState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraUiStateTest {
    private fun rawReadyCapabilities() =
        CameraCapabilities(
            cameraId = "0",
            supportsRawSensor = true,
            supportsManualSensor = true,
            supportsManualPostProcessing = true,
            preCorrectionActiveArray = SensorRect(0, 0, 4096, 3072),
            activeArray = SensorRect(0, 0, 4080, 3056),
            largestRawSize = 4096 to 3072,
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
            exposureTimeRangeNs = 100_000L..1_000_000_000L,
            sensitivityRange = 50..6400,
            maxFrameDurationNs = 1_000_000_000L,
            aeCompensationRange = -12..12,
            aeCompensationStep = 1f / 3f,
            postRawSensitivityBoostRange = 100..400,
            availableApertures = listOf(1.8f),
            availableFocalLengthsMm = listOf(5.4f),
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
    fun rawOnlyToggleUpdatesSkipGpuFlagAndPersistsShutterAccess() {
        val base =
            CameraUiState(
                permissionState = PermissionState.Granted,
                capabilities = rawReadyCapabilities(),
                gpuState = GpuState.Ready(selfTestElapsedMs = 5L, detail = "ok"),
            )
        assertFalse(base.isRawOnly)
        assertFalse(base.willSkipGpuGrade)
        assertTrue(base.isShutterEnabled)

        val rawOnly = CameraUiReducer.toggleCaptureFormat(base)
        assertEquals(CaptureFormat.RAW_ONLY, rawOnly.captureFormat)
        assertTrue(rawOnly.isRawOnly)
        assertTrue(rawOnly.willSkipGpuGrade)
        assertTrue(rawOnly.isShutterEnabled)

        val gpuDown = rawOnly.copy(gpuState = GpuState.Unavailable("driver failed"))
        assertTrue(gpuDown.isShutterEnabled)
        assertTrue(gpuDown.willSkipGpuGrade)
    }

    @Test
    fun framelineRatioStepsAndWrapsInBothDirections() {
        var state = CameraUiState(ratio = FramelineRatio.ONE_ONE)
        state = CameraUiReducer.stepRatio(state, -1)
        assertEquals(FramelineRatio.THREE_TWO, state.ratio)
        state = CameraUiReducer.stepRatio(state, 1)
        assertEquals(FramelineRatio.ONE_ONE, state.ratio)
        assertFalse(FramelineRatio.SIXTEEN_NINE in FramelineRatio.curtainOrder())
    }

    @Test
    fun modeAndLookCycleCleanly() {
        val start = CameraUiState()
        assertEquals(CameraMode.S, CameraUiReducer.cycleMode(start).mode)
        assertEquals(LookId.CHRM, CameraUiReducer.cycleLook(start).look)
    }

    @Test
    fun settingsAccentAndVolumeUpTransitionsArePure() {
        val start = CameraUiState()
        assertEquals(UiAccentTheme.ORANGE, start.accentTheme)
        assertEquals(VolumeUpFunction.SHUTTER, start.volumeUpFunction)

        val opened = CameraUiReducer.setSettingsOpen(start, true)
        assertTrue(opened.settingsOpen)

        val configured =
            CameraUiReducer.setAccentTheme(
                CameraUiReducer.setVolumeUpFunction(opened, VolumeUpFunction.MODE),
                UiAccentTheme.LIME,
            )
        assertEquals(VolumeUpFunction.MODE, configured.volumeUpFunction)
        assertEquals(UiAccentTheme.LIME, configured.accentTheme)
    }

    @Test
    fun autoModeLocksSpeedIsoAndFocusWhileManualUnlocksThem() {
        val auto = CameraUiState(mode = CameraMode.P)
        assertFalse(auto.isSpeedEditable)
        assertFalse(auto.isIsoEditable)
        assertFalse(auto.isFocusEditable)
        assertTrue(auto.isEvEditable)

        val shutterPriority = CameraUiState(mode = CameraMode.S)
        assertTrue(shutterPriority.isSpeedEditable)
        assertFalse(shutterPriority.isIsoEditable)
        assertTrue(shutterPriority.isFocusEditable)
        assertTrue(shutterPriority.isEvEditable)

        val manual = CameraUiState(mode = CameraMode.M)
        assertTrue(manual.isSpeedEditable)
        assertTrue(manual.isIsoEditable)
        assertTrue(manual.isFocusEditable)
        assertFalse(manual.isEvEditable)
    }

    @Test
    fun utilityRailSharesExactFourTrackDeckColumnWeights() {
        assertEquals(listOf(1f, 2f, 1f, 1f), DECK_COLUMN_WEIGHTS)
        assertEquals(5f, DECK_COLUMN_WEIGHTS.sum())
    }
}
