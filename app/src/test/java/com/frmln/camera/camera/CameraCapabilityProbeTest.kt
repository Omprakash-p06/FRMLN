package com.frmln.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCapabilityProbeTest {
    private fun baseSnapshot(id: String = "0") =
        CharacteristicsSnapshot(
            cameraId = id,
            lensFacing = CameraCapabilityProbe.FACING_BACK,
            capabilities =
                listOf(
                    CameraCapabilityProbe.CAPABILITY_RAW,
                    CameraCapabilityProbe.CAPABILITY_MANUAL_SENSOR,
                    CameraCapabilityProbe.CAPABILITY_MANUAL_POST_PROCESSING,
                ),
            preCorrectionActiveArray = SensorRect(0, 0, 4096, 3072),
            activeArray = SensorRect(0, 0, 4080, 3056),
            rawOutputSizes = listOf(4096 to 3072),
            physicalWidthMm = 7.68f,
            physicalHeightMm = 5.76f,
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
            minFocusDistanceDiopters = 10f,
            hyperfocalDistanceDiopters = 0.5f,
            focusDistanceCalibration = 1,
            maxAfRegions = 1,
            maxAeRegions = 1,
            availableOisModes = listOf(CameraCapabilityProbe.OIS_MODE_ON),
            availableHotPixelMapModes = listOf(false, true),
        )

    @Test
    fun selectsLargestRearRawCameraAndReadsAllKeys() {
        val smaller =
            baseSnapshot(id = "2").copy(
                preCorrectionActiveArray = SensorRect(0, 0, 3280, 2464),
                rawOutputSizes = listOf(3280 to 2464),
            )
        val larger =
            baseSnapshot(id = "0").copy(
                availableApertures = listOf(1.4f, 2.0f, 4.0f),
            )
        val result = CameraCapabilityProbe.probeSnapshots(listOf(smaller, larger))
        assertTrue(result is CameraProbeResult.Ready)
        val caps = (result as CameraProbeResult.Ready).capabilities
        assertEquals("0", caps.cameraId)
        assertTrue(caps.supportsRawSensor)
        assertTrue(caps.hasVariableAperture)
        assertEquals(SensorRect(0, 0, 4096, 3072), caps.preCorrectionActiveArray)
        assertEquals(1023, caps.whiteLevel)
        assertEquals(100..400, caps.postRawSensitivityBoostRange)
        assertEquals(24, caps.equivalent35mmFocalLength)
    }

    @Test
    fun reportsRawUnsupportedWhenNoRearCameraHasRaw() {
        val nonRaw = baseSnapshot(id = "0").copy(capabilities = emptyList())
        val result = CameraCapabilityProbe.probeSnapshots(listOf(nonRaw))
        assertTrue(result is CameraProbeResult.RawUnsupported)
        val diag = (result as CameraProbeResult.RawUnsupported).diagnostics
        assertEquals("RAW_UNSUPPORTED", diag.first().code)
    }

    @Test
    fun emitsDiagnosticsForMissingLevelsAndFixedAperture() {
        val snap =
            baseSnapshot().copy(
                blackLevelPattern = null,
                whiteLevel = null,
                availableApertures = listOf(1.8f),
            )
        val caps = CameraCapabilityProbe.evaluateSnapshot(snap)
        val codes = caps.diagnostics.map { it.code }.toSet()
        assertFalse(caps.hasVariableAperture)
        assertTrue(codes.contains("LEVEL_KEYS_INCOMPLETE"))
        assertTrue(codes.contains("FIXED_APERTURE"))
    }

    @Test
    fun discoversAllDistinctRearRawLensesAndDeduplicatesLogicalWrapper() {
        val main =
            baseSnapshot(id = "0").copy(
                availableFocalLengthsMm = listOf(5.56f),
                physicalWidthMm = 8.16f,
                physicalHeightMm = 6.144f,
            )
        val ultrawide =
            baseSnapshot(id = "2").copy(
                availableFocalLengthsMm = listOf(1.64f),
                physicalWidthMm = 3.6736f,
                physicalHeightMm = 2.7597f,
            )
        val tele =
            baseSnapshot(id = "3").copy(
                availableFocalLengthsMm = listOf(7.10f),
                physicalWidthMm = 5.2634f,
                physicalHeightMm = 3.9526f,
            )
        val logicalDuplicate =
            main.copy(
                cameraId = "4",
                capabilities = main.capabilities + CameraCapabilityProbe.CAPABILITY_LOGICAL_MULTI_CAMERA,
            )

        val result = CameraCapabilityProbe.probeSnapshots(listOf(logicalDuplicate, tele, ultrawide, main))
        assertTrue(result is CameraProbeResult.Ready)
        val ready = result as CameraProbeResult.Ready
        assertEquals("0", ready.capabilities.cameraId)
        assertEquals(listOf("2", "0", "3"), ready.availableLenses.map { it.cameraId })
        assertEquals(listOf(15, 24, 47), ready.availableLenses.map { it.equivalent35mmFocalLength })
    }
}
