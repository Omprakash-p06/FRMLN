@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import com.frmln.camera.ui.CameraMode
import com.frmln.camera.ui.CameraUiState
import com.frmln.camera.ui.formatEv
import com.frmln.camera.ui.shutterText
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure exposure-bracket math and single-flight AEB (`-1 / 0 / +1 EV`) state machine (SRS §10.7).
 */
object MultiFrameController {
    val BRACKET_OFFSETS_EV = listOf(-1, 0, 1)

    data class BracketStep(
        val offsetEv: Int,
        val suffix: String,
        val state: CameraUiState,
        val clamped: Boolean,
    )

    fun suffixForOffset(offsetEv: Int): String =
        when {
            offsetEv < 0 -> "_AEB$offsetEv"
            offsetEv > 0 -> "_AEB+$offsetEv"
            else -> "_AEB0"
        }

    /**
     * Computes the three sequential capture states (`-1`, `0`, `+1 EV`) from [base],
     * respecting hardware AE compensation, shutter speed, and ISO limits per mode.
     */
    fun planBracket(base: CameraUiState): List<BracketStep> =
        BRACKET_OFFSETS_EV.map { offset ->
            val (stepState, clamped) = applyOffset(base, offset)
            BracketStep(
                offsetEv = offset,
                suffix = suffixForOffset(offset),
                state = stepState,
                clamped = clamped,
            )
        }

    private fun applyOffset(
        base: CameraUiState,
        offsetEv: Int,
    ): Pair<CameraUiState, Boolean> {
        val caps = base.capabilities
        return when {
            offsetEv == 0 -> base to false
            caps == null -> base to true
            base.mode == CameraMode.P -> applyAutoEvOffset(base, caps, offsetEv)
            else -> applyManualOffset(base, caps, offsetEv)
        }
    }

    private fun applyAutoEvOffset(
        base: CameraUiState,
        caps: CameraCapabilities,
        offsetEv: Int,
    ): Pair<CameraUiState, Boolean> {
        val stepEv = caps.aeCompensationStep?.takeIf { it > 0f }
        val hwRange = caps.aeCompensationRange
        return if (stepEv == null || hwRange == null) {
            base to true
        } else {
            val deltaIdx = (offsetEv / stepEv).roundToInt()
            val desired = base.evIndex + deltaIdx
            val clampedIdx = desired.coerceIn(hwRange.first, hwRange.last)
            base.copy(evIndex = clampedIdx, evDisplay = formatEv(clampedIdx, stepEv)) to (clampedIdx != desired)
        }
    }

    private fun applyManualOffset(
        base: CameraUiState,
        caps: CameraCapabilities,
        offsetEv: Int,
    ): Pair<CameraUiState, Boolean> {
        val shutterRange = caps.exposureTimeRangeNs
        val isoRange = caps.sensitivityRange
        return if (shutterRange == null || isoRange == null) {
            base to true
        } else {
            val factor = 2.0.pow(offsetEv.toDouble())
            val targetNs = (base.shutter * factor).roundToLong()
            val clampedNs = targetNs.coerceIn(shutterRange.first, shutterRange.last)
            val residualFactor = if (clampedNs > 0L) (base.shutter * factor) / clampedNs.toDouble() else 1.0
            val targetIso = (base.sensitivity * residualFactor).roundToInt()
            val clampedIso = targetIso.coerceIn(isoRange.first, isoRange.last)
            val clamped = clampedNs != targetNs && clampedIso != targetIso
            base.copy(
                shutter = clampedNs,
                shutterDisplay = shutterText(clampedNs),
                sensitivity = clampedIso,
                isoDisplay = clampedIso.toString(),
            ) to clamped
        }
    }
}
