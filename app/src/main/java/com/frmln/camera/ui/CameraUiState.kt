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

enum class CameraMode(val label: String) {
    P("P"),
    S("S"),
    M("M"),
    ;

    fun next(): CameraMode = entries[(ordinal + 1) % entries.size]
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
    val longSide: Int,
    val shortSide: Int,
) {
    FOUR_THREE("4:3", longSide = 4, shortSide = 3),
    SEVEN_SIX("7:6", longSide = 7, shortSide = 6),
    ONE_ONE("1:1", longSide = 1, shortSide = 1),
    THREE_TWO("3:2", longSide = 3, shortSide = 2),
    SIXTEEN_NINE("16:9", longSide = 16, shortSide = 9),
    TWO_ONE("2:1", longSide = 2, shortSide = 1),
    ;

    fun step(delta: Int): FramelineRatio {
        val count = entries.size
        val nextIndex = ((ordinal + delta) % count + count) % count
        return entries[nextIndex]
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
    val rawUnsupportedMessage: String? = null,
    val gpuState: GpuState = GpuState.Unknown,
    val mode: CameraMode = CameraMode.P,
    val ratio: FramelineRatio = FramelineRatio.FOUR_THREE,
    val look: LookId = LookId.NEUT,
    val captureFormat: CaptureFormat = CaptureFormat.RAW_JPG,
    val busy: Boolean = false,
    val captureProgress: Float = 0f,
    val processingProgress: Float = 0f,
    val capturePulseId: Int = 0,
    val copyrightLabel: String = "",
    val notice: String = "",
    val evIndex: Int = 0,
    val focus: Float = -1f,
    val shutter: Long = 10_000_000L,
    val sensitivity: Int = 100,
    val stop: Int = 0,
    val evDisplay: String = "+0.0",
    val shutterDisplay: String = "AUTO",
    val isoDisplay: String = "AUTO",
    val focusDisplay: String = "AF-S",
    val c2paStatus: C2paBadgeStatus = C2paBadgeStatus.UNSIGNED,
    val gridEnabled: Boolean = false,
    val rollCount: Int = 0,
    val lastShutterTriggerCount: Int = 0,
) {
    /**
     * Convenience flag reflecting whether GPU grading and companion JPEG output are skipped.
     */
    val isRawOnly: Boolean get() = captureFormat == CaptureFormat.RAW_ONLY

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
 * Pure state reducer for Milestone 0 intents (JVM unit-testable).
 */
object CameraUiReducer {
    fun toggleCaptureFormat(state: CameraUiState): CameraUiState =
        state.copy(captureFormat = state.captureFormat.toggled())

    fun setCaptureFormat(
        state: CameraUiState,
        format: CaptureFormat,
    ): CameraUiState = state.copy(captureFormat = format)

    fun cycleMode(state: CameraUiState): CameraUiState = state.copy(mode = state.mode.next())

    fun cycleLook(state: CameraUiState): CameraUiState = state.copy(look = state.look.next())

    fun stepRatio(
        state: CameraUiState,
        delta: Int = 1,
    ): CameraUiState = state.copy(ratio = state.ratio.step(delta))

    fun toggleGrid(state: CameraUiState): CameraUiState = state.copy(gridEnabled = !state.gridEnabled)

    fun onShutterPressed(state: CameraUiState): CameraUiState =
        if (state.isShutterEnabled) {
            state.copy(lastShutterTriggerCount = state.lastShutterTriggerCount + 1)
        } else {
            state
        }
}
