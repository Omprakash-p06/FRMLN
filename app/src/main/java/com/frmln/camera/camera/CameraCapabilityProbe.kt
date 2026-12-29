package com.frmln.camera.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val FULL_FRAME_DIAGONAL_MM = 43.2666f
private const val BLACK_LEVEL_CHANNEL_COUNT = 4
private const val UNSIGNED_BYTE_MASK = 0xFF
private const val FOCAL_DEDUP_TOLERANCE_MM = 2
private const val MAIN_LENS_MIN_MM = 20
private const val MAIN_LENS_MAX_MM = 30
private const val MAIN_LENS_TARGET_MM = 24
private val AUX_VENDOR_IDS = listOf("0", "1", "2", "3", "4", "5")
private val SAMSUNG_EXTRA_IDS = listOf("52", "54", "56", "58")

enum class DiagnosticSeverity { INFO, WARNING, ERROR }

data class CapabilityDiagnostic(
    val code: String,
    val message: String,
    val severity: DiagnosticSeverity,
)

data class SensorRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height.toLong()
}

data class CameraCapabilities(
    val cameraId: String,
    val supportsRawSensor: Boolean,
    val supportsManualSensor: Boolean,
    val supportsManualPostProcessing: Boolean,
    val preCorrectionActiveArray: SensorRect?,
    val activeArray: SensorRect?,
    val largestRawSize: Pair<Int, Int>?,
    val sensorOrientationDeg: Int,
    val cfaArrangement: Int?,
    val blackLevelPattern: List<Int>?,
    val whiteLevel: Int?,
    val hasColorTransform1: Boolean,
    val hasColorTransform2: Boolean,
    val hasCalibrationTransform1: Boolean,
    val hasCalibrationTransform2: Boolean,
    val hasForwardMatrix1: Boolean,
    val hasForwardMatrix2: Boolean,
    val referenceIlluminant1: Int?,
    val referenceIlluminant2: Int?,
    val exposureTimeRangeNs: LongRange?,
    val sensitivityRange: IntRange?,
    val maxFrameDurationNs: Long?,
    val aeCompensationRange: IntRange?,
    val aeCompensationStep: Float?,
    val postRawSensitivityBoostRange: IntRange?,
    val availableApertures: List<Float>,
    val availableFocalLengthsMm: List<Float>,
    val equivalent35mmFocalLength: Int?,
    val minFocusDistanceDiopters: Float?,
    val hyperfocalDistanceDiopters: Float?,
    val focusDistanceCalibration: Int?,
    val maxAfRegions: Int,
    val maxAeRegions: Int,
    val supportsOpticalStabilization: Boolean,
    val supportsHotPixelMap: Boolean,
    val diagnostics: List<CapabilityDiagnostic>,
) {
    val hasVariableAperture: Boolean get() = availableApertures.size > 1
    val primaryAperture: Float? get() = availableApertures.firstOrNull()
    val primaryFocalLengthMm: Float? get() = availableFocalLengthsMm.firstOrNull()
    val focalLengthLabel: String
        get() {
            val rawFocal = primaryFocalLengthMm
            return when {
                equivalent35mmFocalLength != null -> "${equivalent35mmFocalLength}mm"
                rawFocal != null -> "${rawFocal.roundToInt()}mm"
                else -> "--mm"
            }
        }
}

/**
 * Pure JVM-testable snapshot of CameraCharacteristics fields read by [CameraCapabilityProbe].
 */
data class CharacteristicsSnapshot(
    val cameraId: String,
    val lensFacing: Int?,
    val capabilities: List<Int>,
    val preCorrectionActiveArray: SensorRect?,
    val activeArray: SensorRect?,
    val rawOutputSizes: List<Pair<Int, Int>>,
    val physicalWidthMm: Float?,
    val physicalHeightMm: Float?,
    val sensorOrientationDeg: Int,
    val cfaArrangement: Int?,
    val blackLevelPattern: List<Int>?,
    val whiteLevel: Int?,
    val hasColorTransform1: Boolean,
    val hasColorTransform2: Boolean,
    val hasCalibrationTransform1: Boolean,
    val hasCalibrationTransform2: Boolean,
    val hasForwardMatrix1: Boolean,
    val hasForwardMatrix2: Boolean,
    val referenceIlluminant1: Int?,
    val referenceIlluminant2: Int?,
    val exposureTimeRangeNs: LongRange?,
    val sensitivityRange: IntRange?,
    val maxFrameDurationNs: Long?,
    val aeCompensationRange: IntRange?,
    val aeCompensationStep: Float?,
    val postRawSensitivityBoostRange: IntRange?,
    val availableApertures: List<Float>,
    val availableFocalLengthsMm: List<Float>,
    val minFocusDistanceDiopters: Float?,
    val hyperfocalDistanceDiopters: Float?,
    val focusDistanceCalibration: Int?,
    val maxAfRegions: Int,
    val maxAeRegions: Int,
    val availableOisModes: List<Int>,
    val availableHotPixelMapModes: List<Boolean>,
)

sealed interface CameraProbeResult {
    data class Ready(
        val capabilities: CameraCapabilities,
        val availableLenses: List<CameraCapabilities> = listOf(capabilities),
    ) : CameraProbeResult

    data class RawUnsupported(val diagnostics: List<CapabilityDiagnostic>) : CameraProbeResult

    data class ProbeError(val message: String) : CameraProbeResult
}

/**
 * Enumerates rear cameras and probes RAW_SENSOR, calibration, aperture, and boost keys.
 */
object CameraCapabilityProbe {
    const val CAPABILITY_RAW = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
    const val CAPABILITY_MANUAL_SENSOR = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
    const val CAPABILITY_MANUAL_POST_PROCESSING =
        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING
    const val CAPABILITY_LOGICAL_MULTI_CAMERA =
        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
    const val FACING_BACK = CameraCharacteristics.LENS_FACING_BACK
    const val OIS_MODE_ON = CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON

    fun probe(cameraManager: CameraManager): CameraProbeResult =
        try {
            val candidateIds = discoverCandidateIds(cameraManager)
            val snapshots =
                candidateIds.mapNotNull { id ->
                    runCatching {
                        snapshotFromCharacteristics(id, cameraManager.getCameraCharacteristics(id))
                    }.getOrNull()
                }
            probeSnapshots(snapshots)
        } catch (e: CameraAccessException) {
            CameraProbeResult.ProbeError("Camera access error (${e.reason}): ${e.message ?: "unavailable"}")
        } catch (e: SecurityException) {
            CameraProbeResult.ProbeError("Camera permission denied: ${e.message ?: "missing permission"}")
        }

    private fun discoverCandidateIds(cameraManager: CameraManager): List<String> {
        val ids = LinkedHashSet<String>()
        val listed = cameraManager.cameraIdList.toList()
        ids.addAll(listed)

        val manufacturer = Build.MANUFACTURER.orEmpty()
        if (!manufacturer.equals("nothing", ignoreCase = true)) {
            listed.forEach { logicalId ->
                runCatching {
                    cameraManager.getCameraCharacteristics(logicalId).physicalCameraIds
                }.getOrDefault(emptySet()).forEach { physId -> ids.add(physId) }
            }
        }
        if (!manufacturer.equals("google", ignoreCase = true)) {
            val extraIds =
                if (manufacturer.equals("samsung", ignoreCase = true)) {
                    AUX_VENDOR_IDS + SAMSUNG_EXTRA_IDS
                } else {
                    AUX_VENDOR_IDS
                }
            extraIds.forEach { id ->
                if (id !in ids) {
                    runCatching { cameraManager.getCameraCharacteristics(id) }.onSuccess { ids.add(id) }
                }
            }
        }
        return ids.toList()
    }

    /**
     * Pure selection, multi-lens deduplication, and diagnostic evaluation over snapshots (JVM unit-testable).
     */
    fun probeSnapshots(snapshots: List<CharacteristicsSnapshot>): CameraProbeResult {
        val rearCandidates = snapshots.filter { it.lensFacing == FACING_BACK }
        val evaluatedPairs =
            rearCandidates
                .map { snap -> snap to evaluateSnapshot(snap) }
                .filter { (_, cap) -> cap.supportsRawSensor && cap.largestRawSize != null }

        if (evaluatedPairs.isNotEmpty()) {
            val distinctLenses = deduplicateLenses(evaluatedPairs)
            val primary = selectPrimaryLens(distinctLenses)
            return CameraProbeResult.Ready(capabilities = primary, availableLenses = distinctLenses)
        }

        val reason =
            if (rearCandidates.isEmpty()) {
                "No rear-facing camera detected"
            } else {
                "No rear camera advertises RAW_SENSOR capture capability"
            }
        return CameraProbeResult.RawUnsupported(
            diagnostics = listOf(CapabilityDiagnostic("RAW_UNSUPPORTED", reason, DiagnosticSeverity.ERROR)),
        )
    }

    private fun deduplicateLenses(
        evaluated: List<Pair<CharacteristicsSnapshot, CameraCapabilities>>,
    ): List<CameraCapabilities> {
        // Prefer standalone physical cameras over logical multi-camera wrappers, then larger sensor area.
        val ranked =
            evaluated.sortedWith(
                compareBy<Pair<CharacteristicsSnapshot, CameraCapabilities>> { (snap, _) ->
                    if (snap.capabilities.contains(CAPABILITY_LOGICAL_MULTI_CAMERA)) 1 else 0
                }.thenByDescending { (_, cap) -> sensorArea(cap) },
            )
        val unique = mutableListOf<CameraCapabilities>()
        for ((_, cap) in ranked) {
            val eq = cap.equivalent35mmFocalLength
            val duplicate =
                unique.any { existing ->
                    val otherEq = existing.equivalent35mmFocalLength
                    eq != null && otherEq != null && abs(eq - otherEq) <= FOCAL_DEDUP_TOLERANCE_MM
                }
            if (!duplicate) {
                unique.add(cap)
            }
        }
        return unique.sortedBy { it.equivalent35mmFocalLength ?: Int.MAX_VALUE }
    }

    private fun selectPrimaryLens(lenses: List<CameraCapabilities>): CameraCapabilities {
        val wideBand = lenses.filter { (it.equivalent35mmFocalLength ?: 0) in MAIN_LENS_MIN_MM..MAIN_LENS_MAX_MM }
        if (wideBand.isNotEmpty()) {
            return wideBand.maxWith(
                compareBy<CameraCapabilities> { sensorArea(it) }
                    .thenBy { -abs((it.equivalent35mmFocalLength ?: MAIN_LENS_TARGET_MM) - MAIN_LENS_TARGET_MM) },
            )
        }
        return lenses.maxBy { sensorArea(it) }
    }

    private fun sensorArea(cap: CameraCapabilities): Long =
        cap.preCorrectionActiveArray?.area
            ?: cap.activeArray?.area
            ?: cap.largestRawSize?.let { (w, h) -> w.toLong() * h.toLong() }
            ?: 0L

    fun evaluateSnapshot(snapshot: CharacteristicsSnapshot): CameraCapabilities {
        val supportsRaw = snapshot.capabilities.contains(CAPABILITY_RAW)
        val largestRaw = snapshot.rawOutputSizes.maxByOrNull { (w, h) -> w.toLong() * h.toLong() }
        val diagnostics = collectDiagnostics(snapshot, supportsRaw, largestRaw)
        val eq35mm =
            compute35mmEquivalent(
                focalLengthMm = snapshot.availableFocalLengthsMm.firstOrNull(),
                physicalWidthMm = snapshot.physicalWidthMm,
                physicalHeightMm = snapshot.physicalHeightMm,
            )

        return CameraCapabilities(
            cameraId = snapshot.cameraId,
            supportsRawSensor = supportsRaw,
            supportsManualSensor = snapshot.capabilities.contains(CAPABILITY_MANUAL_SENSOR),
            supportsManualPostProcessing = snapshot.capabilities.contains(CAPABILITY_MANUAL_POST_PROCESSING),
            preCorrectionActiveArray = snapshot.preCorrectionActiveArray,
            activeArray = snapshot.activeArray,
            largestRawSize = largestRaw,
            sensorOrientationDeg = snapshot.sensorOrientationDeg,
            cfaArrangement = snapshot.cfaArrangement,
            blackLevelPattern = snapshot.blackLevelPattern,
            whiteLevel = snapshot.whiteLevel,
            hasColorTransform1 = snapshot.hasColorTransform1,
            hasColorTransform2 = snapshot.hasColorTransform2,
            hasCalibrationTransform1 = snapshot.hasCalibrationTransform1,
            hasCalibrationTransform2 = snapshot.hasCalibrationTransform2,
            hasForwardMatrix1 = snapshot.hasForwardMatrix1,
            hasForwardMatrix2 = snapshot.hasForwardMatrix2,
            referenceIlluminant1 = snapshot.referenceIlluminant1,
            referenceIlluminant2 = snapshot.referenceIlluminant2,
            exposureTimeRangeNs = snapshot.exposureTimeRangeNs,
            sensitivityRange = snapshot.sensitivityRange,
            maxFrameDurationNs = snapshot.maxFrameDurationNs,
            aeCompensationRange = snapshot.aeCompensationRange,
            aeCompensationStep = snapshot.aeCompensationStep,
            postRawSensitivityBoostRange = snapshot.postRawSensitivityBoostRange,
            availableApertures = snapshot.availableApertures,
            availableFocalLengthsMm = snapshot.availableFocalLengthsMm,
            equivalent35mmFocalLength = eq35mm,
            minFocusDistanceDiopters = snapshot.minFocusDistanceDiopters,
            hyperfocalDistanceDiopters = snapshot.hyperfocalDistanceDiopters,
            focusDistanceCalibration = snapshot.focusDistanceCalibration,
            maxAfRegions = snapshot.maxAfRegions,
            maxAeRegions = snapshot.maxAeRegions,
            supportsOpticalStabilization = snapshot.availableOisModes.contains(OIS_MODE_ON),
            supportsHotPixelMap = snapshot.availableHotPixelMapModes.contains(true),
            diagnostics = diagnostics,
        )
    }

    private fun collectDiagnostics(
        snapshot: CharacteristicsSnapshot,
        supportsRaw: Boolean,
        largestRaw: Pair<Int, Int>?,
    ): List<CapabilityDiagnostic> =
        buildList {
            if (supportsRaw && largestRaw == null) {
                add(
                    CapabilityDiagnostic(
                        code = "RAW_STREAM_MISSING",
                        message = "Camera advertises RAW capability without RAW_SENSOR output sizes",
                        severity = DiagnosticSeverity.ERROR,
                    ),
                )
            }
            if (snapshot.preCorrectionActiveArray == null) {
                add(
                    CapabilityDiagnostic(
                        code = "PRE_CORRECTION_ARRAY_MISSING",
                        message = "Missing pre-correction active array; falling back to active array",
                        severity = DiagnosticSeverity.WARNING,
                    ),
                )
            }
            if (snapshot.blackLevelPattern == null || snapshot.whiteLevel == null) {
                add(
                    CapabilityDiagnostic(
                        code = "LEVEL_KEYS_INCOMPLETE",
                        message = "Static black or white level key missing; per-frame dynamic keys required",
                        severity = DiagnosticSeverity.WARNING,
                    ),
                )
            }
            if (!snapshot.hasColorTransform1) {
                add(
                    CapabilityDiagnostic(
                        code = "COLOR_MATRIX_MISSING",
                        message = "Missing SENSOR_COLOR_TRANSFORM1; color solver may mark frame uncalibrated",
                        severity = DiagnosticSeverity.WARNING,
                    ),
                )
            }
            if (!snapshot.hasForwardMatrix1) {
                add(
                    CapabilityDiagnostic(
                        code = "FORWARD_MATRIX_MISSING",
                        message = "No ForwardMatrix1; solver will use ColorMatrix + Bradford adaptation",
                        severity = DiagnosticSeverity.INFO,
                    ),
                )
            }
            if (snapshot.availableApertures.size <= 1) {
                add(
                    CapabilityDiagnostic(
                        code = "FIXED_APERTURE",
                        message = "Fixed-aperture optics detected; aperture assist controls stay hidden",
                        severity = DiagnosticSeverity.INFO,
                    ),
                )
            }
        }

    internal fun compute35mmEquivalent(
        focalLengthMm: Float?,
        physicalWidthMm: Float?,
        physicalHeightMm: Float?,
    ): Int? {
        val valid =
            focalLengthMm != null && physicalWidthMm != null && physicalHeightMm != null &&
                focalLengthMm > 0f && physicalWidthMm > 0f && physicalHeightMm > 0f
        if (!valid) return null
        val diagonalMm = hypot(physicalWidthMm.toDouble(), physicalHeightMm.toDouble()).toFloat()
        return if (diagonalMm > 0f) (focalLengthMm * FULL_FRAME_DIAGONAL_MM / diagonalMm).roundToInt() else null
    }

    private fun snapshotFromCharacteristics(
        id: String,
        chars: CameraCharacteristics,
    ): CharacteristicsSnapshot {
        val physicalSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        return CharacteristicsSnapshot(
            cameraId = id,
            lensFacing = chars.get(CameraCharacteristics.LENS_FACING),
            capabilities = chars.intList(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),
            preCorrectionActiveArray =
                chars.sensorRect(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE),
            activeArray = chars.sensorRect(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE),
            rawOutputSizes = chars.rawSizes(),
            physicalWidthMm = physicalSize?.width,
            physicalHeightMm = physicalSize?.height,
            sensorOrientationDeg = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
            cfaArrangement = chars.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT),
            blackLevelPattern = chars.blackLevels(),
            whiteLevel = chars.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL),
            hasColorTransform1 = chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1) != null,
            hasColorTransform2 = chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2) != null,
            hasCalibrationTransform1 = chars.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1) != null,
            hasCalibrationTransform2 = chars.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2) != null,
            hasForwardMatrix1 = chars.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1) != null,
            hasForwardMatrix2 = chars.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2) != null,
            referenceIlluminant1 = chars.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1),
            referenceIlluminant2 =
                chars.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)
                    ?.toInt()
                    ?.and(UNSIGNED_BYTE_MASK),
            exposureTimeRangeNs = chars.longRange(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
            sensitivityRange = chars.intRange(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
            maxFrameDurationNs = chars.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION),
            aeCompensationRange = chars.intRange(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE),
            aeCompensationStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat(),
            postRawSensitivityBoostRange =
                chars.intRange(CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE),
            availableApertures = chars.floatList(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES),
            availableFocalLengthsMm = chars.floatList(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS),
            minFocusDistanceDiopters = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            hyperfocalDistanceDiopters = chars.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE),
            focusDistanceCalibration = chars.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION),
            maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0,
            maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0,
            availableOisModes = chars.intList(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION),
            availableHotPixelMapModes =
                chars.booleanList(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES),
        )
    }
}

private fun CameraCharacteristics.rawSizes(): List<Pair<Int, Int>> =
    get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        ?.getOutputSizes(ImageFormat.RAW_SENSOR)
        ?.map { size: Size -> size.width to size.height }
        .orEmpty()

private fun CameraCharacteristics.blackLevels(): List<Int>? =
    get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { pattern ->
        IntArray(BLACK_LEVEL_CHANNEL_COUNT).also { out -> pattern.copyTo(out, 0) }.toList()
    }

private fun CameraCharacteristics.sensorRect(key: CameraCharacteristics.Key<android.graphics.Rect>): SensorRect? =
    get(key)?.let { SensorRect(it.left, it.top, it.right, it.bottom) }

private fun CameraCharacteristics.intRange(key: CameraCharacteristics.Key<android.util.Range<Int>>): IntRange? =
    get(key)?.let { it.lower..it.upper }

private fun CameraCharacteristics.longRange(key: CameraCharacteristics.Key<android.util.Range<Long>>): LongRange? =
    get(key)?.let { it.lower..it.upper }

private fun CameraCharacteristics.intList(key: CameraCharacteristics.Key<IntArray>): List<Int> =
    get(key)?.toList().orEmpty()

private fun CameraCharacteristics.floatList(key: CameraCharacteristics.Key<FloatArray>): List<Float> =
    get(key)?.toList().orEmpty()

private fun CameraCharacteristics.booleanList(key: CameraCharacteristics.Key<BooleanArray>): List<Boolean> =
    get(key)?.toList().orEmpty()
