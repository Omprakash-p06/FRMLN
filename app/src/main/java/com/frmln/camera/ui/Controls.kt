@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

internal fun Modifier.vernier(
    vm: CameraViewModel,
    key: String,
    onTick: (boundary: Boolean) -> Unit = {},
) = pointerInput(vm, key) {
    detectTapGestures(
        onDoubleTap = {
            vm.adjust(key, 0)
            onTick(false)
        },
        onTap = {
            if (key == "LENS" || key == "FOCUS") {
                val clamped = vm.adjust(key, 1)
                onTick(clamped)
            }
        },
    )
}.pointerInput(vm, key) {
    var travel = 0f
    detectHorizontalDragGestures(onDragStart = { travel = 0f }) { change, x ->
        change.consume()
        travel += x / 18.dp.toPx()
        val ticks = travel.toInt()
        if (ticks != 0) {
            val clamped = vm.adjust(key, ticks)
            onTick(clamped)
            travel -= ticks
        }
    }
}

internal fun step(
    value: Double,
    base: Double,
    ticks: Int,
) = base * 2.0.pow((round(3 * log2(value / base)) + ticks) / 3)

internal fun shutterText(time: Long): String = ExposureLadders.formatDrumShutter(time)

internal fun formatEv(
    index: Int,
    unit: Float,
): String {
    val ev = index * unit
    return if (abs(ev) < 0.05f) "0" else String.format(Locale.US, "%+.1f", ev)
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
        "SS" -> {
            val stepped = ExposureLadders.stepShutter(shutter, ticks, caps.exposureTimeRangeNs)
            AdjustOutcome(
                state =
                    copy(
                        shutter = stepped.value,
                        shutterDisplay = shutterText(stepped.value),
                        mode = if (mode == CameraMode.P) CameraMode.S else mode,
                    ),
                clamped = stepped.clamped,
            )
        }
        "ISO" -> {
            val stepped = ExposureLadders.stepIso(sensitivity, ticks, caps.sensitivityRange)
            AdjustOutcome(
                state =
                    copy(
                        mode = CameraMode.M,
                        sensitivity = stepped.value,
                        isoDisplay = stepped.value.toString(),
                    ),
                clamped = stepped.clamped,
            )
        }
        "LENS" ->
            if (caps.hasVariableAperture) {
                AdjustOutcome(
                    state =
                        copy(
                            stop = Math.floorMod(stop + ticks, caps.availableApertures.size),
                            mode = if (mode == CameraMode.P) CameraMode.S else mode,
                        ),
                )
            } else {
                AdjustOutcome(this)
            }
        else -> AdjustOutcome(this)
    }
}

private fun CameraUiState.adjustEv(ticks: Int): AdjustOutcome {
    val caps = checkNotNull(capabilities)
    val unit = caps.aeCompensationStep?.takeIf { it > 0 } ?: return AdjustOutcome(this, clamped = true)
    val range = caps.aeCompensationRange ?: 0..0
    val desired = ((unit * evIndex + ticks / 3f).coerceIn(-3f, 3f) / unit).roundToInt()
    val index = desired.coerceIn(range)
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
        "SS" -> s.copy(mode = CameraMode.P)
        "ISO" -> if (s.mode == CameraMode.M) s.copy(mode = CameraMode.S) else s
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
            key == "EV" && s.mode != CameraMode.M -> s.adjustEv(ticks)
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
    val limit = minFocusDiopters?.takeIf { it > 0 } ?: return AdjustOutcome(s, clamped = true)
    val base = if (s.focus < 0f) 0f else s.focus
    val raw = base + ticks * limit / 24f
    val d = raw.coerceIn(0f, limit)
    val label =
        if (d < 0.1f) {
            "INF"
        } else {
            val meters = 1f / d
            if (meters >= 10f) {
                String.format(Locale.US, "%.0fM", meters)
            } else {
                String.format(Locale.US, "%.1fM", meters)
            }
        }
    return AdjustOutcome(
        state = s.copy(focus = d, focusDisplay = label),
        clamped = raw != d,
    )
}
