@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.frmln.camera.audio.HapticFeedbackController
import com.frmln.camera.audio.MechanicalCue
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val EV_STEP_DP = 12f
private const val FOCUS_STEP_DP = 10f

internal fun Modifier.focusControlModifier(
    vm: CameraViewModel,
    editable: Boolean,
    view: View,
): Modifier =
    clickable {
        if (editable) {
            vm.toggleFocusMode()
            HapticFeedbackController.moduleClick(view)
        } else {
            HapticFeedbackController.lockedReject(view)
            vm.signalModeLocked("FOCUS")
        }
    }.pointerInput(vm, editable) {
        var travel = 0f
        var alerted = false
        detectHorizontalDragGestures(
            onDragStart = {
                travel = 0f
                alerted = false
            },
        ) { change, dx ->
            change.consume()
            if (!editable) {
                if (!alerted) {
                    alerted = true
                    HapticFeedbackController.lockedReject(view)
                    vm.signalModeLocked("FOCUS")
                }
            } else {
                travel += dx / FOCUS_STEP_DP.dp.toPx()
                val steps = travel.toInt()
                if (steps != 0) {
                    val clamped = vm.adjust("FOCUS", steps)
                    vm.playCue(MechanicalCue.DIAL_TICK, clamped)
                    HapticFeedbackController.dialTick(view, clamped)
                    travel -= steps
                }
            }
        }
    }

internal fun Modifier.evControlModifier(
    vm: CameraViewModel,
    evUnit: Float,
    view: View,
    onSubStep: (Float) -> Unit,
): Modifier =
    pointerInput(vm) {
        detectTapGestures(
            onDoubleTap = {
                vm.adjust("EV", 0)
                vm.playCue(MechanicalCue.MODULE_CLICK)
                HapticFeedbackController.moduleClick(view)
            },
        )
    }.pointerInput(vm, evUnit) {
        var travel = 0f
        detectHorizontalDragGestures(
            onDragStart = { travel = 0f },
            onDragEnd = { onSubStep(0f) },
            onDragCancel = { onSubStep(0f) },
        ) { change, dx ->
            change.consume()
            travel += dx / EV_STEP_DP.dp.toPx()
            val ticks = travel.toInt()
            if (ticks != 0) {
                val clamped = vm.adjust("EV", ticks)
                vm.playCue(MechanicalCue.DIAL_TICK, clamped)
                HapticFeedbackController.dialTick(view, clamped)
                travel -= ticks
            }
            onSubStep((travel * evUnit).coerceIn(-evUnit, evUnit))
        }
    }

internal fun shutterText(time: Long): String = ExposureLadders.formatDrumShutter(time)

internal fun formatEv(
    index: Int,
    unit: Float,
): String {
    val ev = index * unit
    return if (abs(ev) < 0.05f) "0" else String.format(Locale.US, "%+.1f", ev)
}

internal fun formatFocusMeters(diopters: Float): String {
    if (diopters < 0.1f) return "INF"
    val meters = 1f / diopters
    return if (meters >= 10f) {
        String.format(Locale.US, "%.0fM", meters)
    } else {
        String.format(Locale.US, "%.1fM", meters)
    }
}

internal data class AdjustOutcome(
    val state: CameraUiState,
    val clamped: Boolean = false,
)

private fun CameraUiState.manual(
    key: String,
    ticks: Int,
): AdjustOutcome {
    val caps = checkNotNull(capabilities)
    return when (key) {
        "SS" ->
            if (!isSpeedEditable) {
                AdjustOutcome(this, clamped = true)
            } else {
                val stepped = ExposureLadders.stepShutter(shutter, ticks, caps.exposureTimeRangeNs)
                AdjustOutcome(
                    state = copy(shutter = stepped.value, shutterDisplay = shutterText(stepped.value)),
                    clamped = stepped.clamped,
                )
            }
        "ISO" ->
            if (!isIsoEditable) {
                AdjustOutcome(this, clamped = true)
            } else {
                val stepped = ExposureLadders.stepIso(sensitivity, ticks, caps.sensitivityRange)
                AdjustOutcome(
                    state = copy(sensitivity = stepped.value, isoDisplay = stepped.value.toString()),
                    clamped = stepped.clamped,
                )
            }
        "LENS" ->
            if (caps.hasVariableAperture) {
                AdjustOutcome(
                    state = copy(stop = Math.floorMod(stop + ticks, caps.availableApertures.size)),
                )
            } else {
                AdjustOutcome(this)
            }
        else -> AdjustOutcome(this)
    }
}

private fun CameraUiState.adjustEv(ticks: Int): AdjustOutcome {
    val caps = checkNotNull(capabilities)
    val unit = caps.aeCompensationStep?.takeIf { it > 0f } ?: return AdjustOutcome(this, clamped = true)
    val hwRange = caps.aeCompensationRange ?: 0..0
    val maxIdx = (3f / unit).roundToInt().coerceAtLeast(1)
    val effectiveMin = maxOf(hwRange.first, -maxIdx)
    val effectiveMax = minOf(hwRange.last, maxIdx)
    val index = (evIndex + ticks).coerceIn(effectiveMin, effectiveMax)
    val clamped = index == evIndex && ticks != 0
    return AdjustOutcome(
        state = copy(evIndex = index, evDisplay = formatEv(index, unit)),
        clamped = clamped,
    )
}

private fun reset(
    s: CameraUiState,
    key: String,
): CameraUiState =
    when (key) {
        "FOCUS" -> s.copy(focus = -1f, focusDisplay = "AUTO")
        "EV" -> s.copy(evIndex = 0, evDisplay = "0")
        else -> s
    }

internal fun CameraViewModel.adjust(
    key: String,
    ticks: Int,
): Boolean {
    val s = uiState.value
    val caps = s.capabilities?.takeUnless { s.busy } ?: return false
    val outcome =
        when {
            ticks == 0 -> AdjustOutcome(reset(s, key))
            key == "FOCUS" -> adjustFocus(s, caps.minFocusDistanceDiopters, ticks)
            key == "EV" && s.isEvEditable -> s.adjustEv(ticks)
            caps.supportsManualSensor -> s.manual(key, ticks)
            else -> AdjustOutcome(s)
        }
    controls(outcome.state)
    return outcome.clamped
}

private fun adjustFocus(
    s: CameraUiState,
    minFocusDiopters: Float?,
    ticks: Int,
): AdjustOutcome {
    val limit = minFocusDiopters?.takeIf { it > 0f }
    return if (!s.isFocusEditable || limit == null) {
        AdjustOutcome(s, clamped = true)
    } else {
        val current = if (s.focus < 0f) 0f else s.focus.coerceIn(0f, limit)
        val norm = (current / limit).toDouble().coerceIn(0.0, 1.0).pow(1.0 / 1.6)
        val nextNorm = (norm + ticks / 32.0).coerceIn(0.0, 1.0)
        val nextDiopters = (limit * nextNorm.pow(1.6)).toFloat().coerceIn(0f, limit)
        AdjustOutcome(
            state = s.copy(focus = nextDiopters, focusDisplay = formatFocusMeters(nextDiopters)),
            clamped = (nextNorm == 0.0 && ticks < 0) || (nextNorm == 1.0 && ticks > 0),
        )
    }
}
