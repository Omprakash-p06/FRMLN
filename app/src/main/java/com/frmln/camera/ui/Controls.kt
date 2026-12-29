@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun Modifier.vernier(
    vm: CameraViewModel,
    key: String,
) = pointerInput(vm, key) {
    detectTapGestures(onDoubleTap = { vm.adjust(key, 0) }, onTap = { if (key == "LENS") vm.adjust(key, 1) })
}.pointerInput(vm, key) {
    var travel = 0f
    detectHorizontalDragGestures(onDragStart = { travel = 0f }) { change, x ->
        change.consume()
        travel += x / 18.dp.toPx()
        val ticks = travel.toInt()
        if (ticks != 0) {
            vm.adjust(key, ticks)
            travel -= ticks
        }
    }
}

internal fun step(
    value: Double,
    base: Double,
    ticks: Int,
) = base * 2.0.pow((round(3 * log2(value / base)) + ticks) / 3)

internal fun shutterText(time: Long): String =
    if (time < 1_000_000_000L) {
        "1/" + (1e9 / time).roundToInt()
    } else {
        String.format(Locale.US, "%.1fs", time / 1e9)
    }

private fun CameraUiState.manual(
    key: String,
    ticks: Int,
): CameraUiState {
    val caps = checkNotNull(capabilities)
    return when (key) {
        "SS" -> {
            val time =
                step(
                    shutter.toDouble(),
                    1e9,
                    ticks,
                ).roundToLong().coerceIn(caps.exposureTimeRangeNs ?: shutter..shutter)
            copy(
                shutter = time,
                shutterDisplay = shutterText(time),
                mode = if (mode == CameraMode.P) CameraMode.S else mode,
            )
        }
        "ISO" -> {
            val iso =
                step(
                    sensitivity.toDouble(),
                    100.0,
                    ticks,
                ).roundToInt().coerceIn(caps.sensitivityRange ?: return this)
            copy(mode = CameraMode.M, sensitivity = iso, isoDisplay = iso.toString())
        }
        "LENS" ->
            if (caps.hasVariableAperture) {
                copy(
                    stop = Math.floorMod(stop + ticks, caps.availableApertures.size),
                    mode = if (mode == CameraMode.P) CameraMode.S else mode,
                )
            } else {
                this
            }
        else -> this
    }
}

private fun CameraUiState.adjustEv(ticks: Int): CameraUiState {
    val caps = checkNotNull(capabilities)
    val unit = caps.aeCompensationStep?.takeIf { it > 0 } ?: return this
    val index =
        ((unit * evIndex + ticks / 3f).coerceIn(-3f, 3f) / unit).roundToInt()
            .coerceIn(caps.aeCompensationRange ?: 0..0)
    return copy(evIndex = index, evDisplay = String.format(Locale.US, "%+.1f", index * unit))
}

private fun reset(
    s: CameraUiState,
    key: String,
): CameraUiState =
    when (key) {
        "FOCUS" -> s.copy(focus = -1f, focusDisplay = "AF-S")
        "SS" -> s.copy(mode = CameraMode.P)
        "ISO" -> if (s.mode == CameraMode.M) s.copy(mode = CameraMode.S) else s
        "EV" -> s.copy(evIndex = 0, evDisplay = "+0.0")
        else -> s
    }

internal fun CameraViewModel.adjust(
    key: String,
    ticks: Int,
) {
    val s = uiState.value
    val caps = s.capabilities?.takeUnless { s.busy } ?: return
    val next =
        when {
            ticks == 0 ->
                reset(s, key)
            key == "FOCUS" -> {
                val limit = caps.minFocusDistanceDiopters?.takeIf { it > 0 } ?: return
                val d = (s.focus.coerceAtLeast(0f) + ticks * limit / 40).coerceIn(0f, limit)
                s.copy(focus = d, focusDisplay = if (d < .1f)"INF" else String.format(Locale.US, "%.2gm", 1 / d))
            }
            key == "EV" && s.mode != CameraMode.M -> s.adjustEv(ticks)
            caps.supportsManualSensor -> s.manual(key, ticks)
            else -> s
        }
    controls(next)
}
