package com.frmln.camera.ui

import com.frmln.camera.camera.CameraCapabilities
import com.frmln.camera.gpu.GpuState

/**
 * Capture pipeline format toggle (docs/SRS.md §10.1).
 * When [RAW_ONLY] is selected, WebGPU JPEG development is bypassed completely.
 */
enum class CaptureFormat(val label: String) {
    RAW_JPG("RAW+JPG"),
    RAW_ONLY("RAW-ONLY"),
    ;

    fun toggled(): CaptureFormat =
        when (this) {
            RAW_JPG -> RAW_ONLY
            RAW_ONLY -> RAW_JPG
        }
}

enum class CameraMode(
    val label: String,
    val deckLabel: String,
) {
    P("P", "AUTO"),
    S("S", "S"),
    M("M", "M"),
    ;

    fun next(): CameraMode = entries[(ordinal + 1) % entries.size]
}

enum class VolumeUpFunction(val label: String) {
    SHUTTER("SHUTTER"),
    MODE("MODE"),
    FOCUS("FOCUS"),
    RATIO("RATIO"),
    LOOK("LOOK"),
}

@Suppress("MagicNumber")
enum class UiAccentTheme(
    val label: String,
    val colorArgb: Long,
) {
    ORANGE("FRMLN Orange", 0xFFFF5A1FL),
    BONE("Bone White", 0xFFF2F2F0L),
    AMBER("Tungsten Amber", 0xFFFF9500L),
    LIME("Optic Lime", 0xFFC8F542L),
    SIGNAL("Signal Green", 0xFF34C759L),
    COBALT("Cobalt", 0xFF2F8BFFL),
    ROSE("Quartz Rose", 0xFFF49AC2L),
}

enum class LookId(val label: String) {
    NEUT("NEUT"),
    CHRM("CHRM"),
    MONO("MONO"),
    ;

    fun next(): LookId = entries[(ordinal + 1) % entries.size]
}

/**
 * 6-step frameline crop ratio ladder (docs/UI_SPEC.md §5).
 */
enum class FramelineRatio(
    val label: String,
    val portraitBadgeLabel: String,
    val longSide: Int,
    val shortSide: Int,
) {
    FOUR_THREE("4:3", "3:4", longSide = 4, shortSide = 3),
    SEVEN_SIX("7:6", "6:7", longSide = 7, shortSide = 6),
    ONE_ONE("1:1", "1:1", longSide = 1, shortSide = 1),
    THREE_TWO("3:2", "2:3", longSide = 3, shortSide = 2),
    SIXTEEN_NINE("16:9", "9:16", longSide = 16, shortSide = 9),
    TWO_ONE("2:1", "1:2", longSide = 2, shortSide = 1),
    ;

    /**
     * Portrait viewport height divided by viewport width (e.g., 3:2 portrait is 1.5x tall).
     */
    val portraitHeightRatio: Float
        get() = longSide.toFloat() / shortSide.toFloat()

    fun step(delta: Int): FramelineRatio {
        val ladder = curtainOrder()
        val idx = ladder.indexOf(this).takeIf { it >= 0 } ?: ladder.lastIndex
        val nextIndex = ((idx + delta) % ladder.size + ladder.size) % ladder.size
        return ladder[nextIndex]
    }

    companion object {
        /**
         * Native RAW-compatible photographic ratios ordered from shortest (1:1) to tallest (2:3).
         */
        fun curtainOrder(): List<FramelineRatio> = listOf(ONE_ONE, SEVEN_SIX, FOUR_THREE, THREE_TWO)
    }
}

enum class C2paBadgeStatus(val label: String) {
    UNSIGNED("Unsigned"),
    KEYSTORE_LOCAL("KeyStore Local"),
    STRONGBOX_LOCAL("StrongBox Local"),
    VERIFIED("C2PA Verified"),
}

sealed interface PermissionState {
    data object Checking : PermissionState

    data object Granted : PermissionState

    data class Denied(val permanentlyDenied: Boolean) : PermissionState
}

/**
 * Immutable Milestone 0 UI & pipeline state contract.
 */
data class CameraUiState(
    val permissionState: PermissionState = PermissionState.Checking,
    val capabilities: CameraCapabilities? = null,
    val lenses: List<CameraCapabilities> = emptyList(),
    val rawUnsupportedMessage: String? = null,
    val gpuState: GpuState = GpuState.Unknown,
    val mode: CameraMode = CameraMode.P,
    val ratio: FramelineRatio = FramelineRatio.THREE_TWO,
    val look: LookId = LookId.NEUT,
    val captureFormat: CaptureFormat = CaptureFormat.RAW_JPG,
    val volumeUpFunction: VolumeUpFunction = VolumeUpFunction.SHUTTER,
    val accentTheme: UiAccentTheme = UiAccentTheme.ORANGE,
    val settingsOpen: Boolean = false,
    val busy: Boolean = false,
    val captureProgress: Float = 0f,
    val processingProgress: Float = 0f,
    val capturePulseId: Int = 0,
    val modeHintPulseId: Int = 0,
    val copyrightLabel: String = "",
    val notice: String = "",
    val evIndex: Int = 0,
    val focus: Float = -1f,
    val shutter: Long = 33_333_333L,
    val sensitivity: Int = 400,
    val stop: Int = 0,
    val evDisplay: String = "0",
    val shutterDisplay: String = "30",
    val isoDisplay: String = "400",
    val focusDisplay: String = "AUTO",
    val c2paStatus: C2paBadgeStatus = C2paBadgeStatus.UNSIGNED,
    val precisePermission: Boolean = false,
    val noiseReduction: com.frmln.camera.gpu.NoiseReduction = com.frmln.camera.gpu.NoiseReduction.LOW,
    val geo: Boolean = false,
    val gps: android.location.Location? = null,
    val cube: Cube? = null,
    val mix: Int = 100,
    val lutId: String = "",
    val recipe: Recipe? = null,
    val autoStop: Boolean = true,
    val fixedIso: Int? = null,
    val assists: Set<Tool> = emptySet(),
    val deck: List<Tool> = listOf(Tool.WB, Tool.GRID),
    val panel: String = "",
    val wb: Int = 1,
    val gridEnabled: Boolean = false,
    val aebEnabled: Boolean = false,
    val aebStatusLabel: String = "",
    val intervalSeconds: Int = 5,
    val intervalShots: Int = 10,
    val intervalRunning: Boolean = false,
    val intervalStatusLabel: String = "",
    val rollCount: Int = 0,
    val lastShutterTriggerCount: Int = 0,
) {
    /**
     * Convenience flag reflecting whether GPU grading and companion JPEG output are skipped.
     */
    val isRawOnly: Boolean get() = captureFormat == CaptureFormat.RAW_ONLY

    val isSpeedEditable: Boolean get() = mode == CameraMode.S || mode == CameraMode.M

    val isIsoEditable: Boolean get() = mode == CameraMode.M

    val isFocusEditable: Boolean get() = mode == CameraMode.S || mode == CameraMode.M

    val isEvEditable: Boolean get() = mode != CameraMode.M

    /**
     * Shutter stays enabled in RAW-Only even when the GPU pipeline is unavailable.
     */
    val isShutterEnabled: Boolean
        get() =
            !busy && permissionState == PermissionState.Granted &&
                capabilities?.supportsRawSensor == true &&
                rawUnsupportedMessage == null

    /**
     * Indicates that GPU development is skipped for the next capture (explicit or fallback).
     */
    val willSkipGpuGrade: Boolean
        get() = isRawOnly || gpuState is GpuState.Unavailable
}

/**
 * Pure state reducer for camera HUD intents (JVM unit-testable).
 */
@Suppress("TooManyFunctions")
object CameraUiReducer {
    fun toggleCaptureFormat(state: CameraUiState): CameraUiState =
        state.copy(captureFormat = state.captureFormat.toggled())

    fun setCaptureFormat(
        state: CameraUiState,
        format: CaptureFormat,
    ): CameraUiState = state.copy(captureFormat = format)

    fun cycleMode(state: CameraUiState): CameraUiState =
        state.copy(
            mode = state.mode.next(),
            autoStop = true,
            fixedIso = null,
        )

    fun cycleLook(state: CameraUiState): CameraUiState = state.copy(recipe = null, look = state.look.next())

    fun setLook(
        state: CameraUiState,
        look: LookId,
    ): CameraUiState = state.copy(recipe = null, look = look)

    fun setRatio(
        state: CameraUiState,
        ratio: FramelineRatio,
    ): CameraUiState = state.copy(recipe = null, ratio = ratio)

    fun setSettingsOpen(
        state: CameraUiState,
        open: Boolean,
    ): CameraUiState = state.copy(settingsOpen = open)

    fun setVolumeUpFunction(
        state: CameraUiState,
        function: VolumeUpFunction,
    ): CameraUiState = state.copy(volumeUpFunction = function)

    fun setAccentTheme(
        state: CameraUiState,
        theme: UiAccentTheme,
    ): CameraUiState = state.copy(accentTheme = theme)

    fun stepRatio(
        state: CameraUiState,
        delta: Int = 1,
    ): CameraUiState = state.copy(recipe = null, ratio = state.ratio.step(delta))

    fun toggleGrid(state: CameraUiState): CameraUiState = state.copy(gridEnabled = !state.gridEnabled)

    fun onShutterPressed(state: CameraUiState): CameraUiState =
        if (state.isShutterEnabled) {
            state.copy(lastShutterTriggerCount = state.lastShutterTriggerCount + 1)
        } else {
            state
        }
}
