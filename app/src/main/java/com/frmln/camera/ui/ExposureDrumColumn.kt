@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frmln.camera.audio.HapticFeedbackController
import com.frmln.camera.audio.MechanicalCue
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.SansFamily
import com.frmln.camera.ui.theme.TABULAR_NUMERALS

private const val DRUM_DRAG_STEP_DP = 26f

internal data class ExposureDrumSpec(
    val label: String,
    val prevText: String,
    val currentText: String,
    val nextText: String,
    val isLocked: Boolean,
    val accent: Color,
    val enabled: Boolean,
    val onStep: (Int) -> Boolean,
    val onReset: () -> Unit,
    val onFeedback: (Boolean) -> Unit,
)

@Composable
internal fun SpeedDrumColumn(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    val range = ctx.state.capabilities?.exposureTimeRangeNs
    val values = remember(range) { ExposureLadders.availableShutters(range) }
    val activeIdx =
        remember(values, ctx.state.shutter) {
            ExposureLadders.closestShutterIndex(values, ctx.state.shutter)
        }
    val currText =
        values.getOrNull(activeIdx)?.let(ExposureLadders::formatDrumShutter)
            ?: ctx.state.shutterDisplay
    val vm = ctx.actions.vm

    ExposureDrumColumn(
        spec =
            ExposureDrumSpec(
                label = "SPEED",
                prevText = values.getOrNull(activeIdx - 1)?.let(ExposureLadders::formatDrumShutter).orEmpty(),
                currentText = currText,
                nextText = values.getOrNull(activeIdx + 1)?.let(ExposureLadders::formatDrumShutter).orEmpty(),
                isLocked = ctx.state.mode != CameraMode.P,
                accent = ctx.accent,
                enabled = ctx.enabled,
                onStep = { delta -> vm.adjust("SS", delta) },
                onReset = { vm.adjust("SS", 0) },
                onFeedback = { boundary -> vm.playCue(MechanicalCue.DIAL_TICK, boundary) },
            ),
        modifier = modifier,
    )
}

@Composable
internal fun IsoDrumColumn(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    val range = ctx.state.capabilities?.sensitivityRange
    val values = remember(range) { ExposureLadders.availableIsos(range) }
    val activeIdx =
        remember(values, ctx.state.sensitivity) {
            ExposureLadders.closestIsoIndex(values, ctx.state.sensitivity)
        }
    val vm = ctx.actions.vm

    ExposureDrumColumn(
        spec =
            ExposureDrumSpec(
                label = "ISO",
                prevText = values.getOrNull(activeIdx - 1)?.toString().orEmpty(),
                currentText = values.getOrNull(activeIdx)?.toString() ?: ctx.state.isoDisplay,
                nextText = values.getOrNull(activeIdx + 1)?.toString().orEmpty(),
                isLocked = ctx.state.mode == CameraMode.M,
                accent = ctx.accent,
                enabled = ctx.enabled,
                onStep = { delta -> vm.adjust("ISO", delta) },
                onReset = { vm.adjust("ISO", 0) },
                onFeedback = { boundary -> vm.playCue(MechanicalCue.DIAL_TICK, boundary) },
            ),
        modifier = modifier,
    )
}

@Composable
internal fun ExposureDrumColumn(
    spec: ExposureDrumSpec,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val neighborColor = if (spec.isLocked) FrmlnColors.TextMuted else FrmlnColors.TextGhost
    val dragMod =
        if (spec.enabled) {
            Modifier.pointerInput(spec.label, spec.onStep) {
                var travel = 0f
                detectVerticalDragGestures(onDragStart = { travel = 0f }) { change, dragY ->
                    change.consume()
                    travel += -dragY / DRUM_DRAG_STEP_DP.dp.toPx()
                    val steps = travel.toInt()
                    if (steps != 0) {
                        stepDrum(spec, steps, view)
                        travel -= steps
                    }
                }
            }
        } else {
            Modifier
        }

    Column(
        modifier =
            modifier
                .background(FrmlnColors.DeepBlack)
                .then(dragMod)
                .semantics {
                    contentDescription = "${spec.label} ${spec.currentText} ${if (spec.isLocked) "manual" else "auto"}"
                },
    ) {
        DrumNeighborSlot(spec.prevText, neighborColor, spec.enabled, { stepDrum(spec, -1, view) }, Modifier.weight(1f))
        HorizontalHairline()
        DrumActiveSlot(spec, Modifier.weight(1f))
        HorizontalHairline()
        DrumNeighborSlot(spec.nextText, neighborColor, spec.enabled, { stepDrum(spec, 1, view) }, Modifier.weight(1f))
    }
}

private fun stepDrum(
    spec: ExposureDrumSpec,
    delta: Int,
    view: View,
) {
    val clamped = spec.onStep(delta)
    spec.onFeedback(clamped)
    HapticFeedbackController.dialTick(view, clamped)
}

@Composable
private fun DrumNeighborSlot(
    text: String,
    color: Color,
    enabled: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clickMod = if (enabled && text.isNotEmpty()) Modifier.clickable(onClick = onTap) else Modifier
    Box(
        modifier = modifier.fillMaxWidth().then(clickMod),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style =
                FrmlnTextStyles.DrumValue.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = color,
                ),
            maxLines = 1,
        )
    }
}

@Composable
private fun DrumActiveSlot(
    spec: ExposureDrumSpec,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val activeColor = if (spec.isLocked) FrmlnColors.TextPrimary else FrmlnColors.TextMuted
    val bgColor = if (spec.isLocked) FrmlnColors.ModuleSurface else FrmlnColors.DeepBlack
    val resetMod =
        if (spec.enabled) {
            Modifier.pointerInput(spec.label, spec.onReset) {
                detectTapGestures(
                    onDoubleTap = {
                        spec.onReset()
                        spec.onFeedback(false)
                        HapticFeedbackController.moduleClick(view)
                    },
                )
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .background(bgColor)
                .then(resetMod)
                .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        DrumSlotHeader(
            label = spec.label,
            isLocked = spec.isLocked,
            accent = spec.accent,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        Text(
            text = spec.currentText,
            style =
                FrmlnTextStyles.DrumValue.copy(
                    fontFamily = SansFamily,
                    fontWeight = if (spec.isLocked) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 18.sp,
                    fontFeatureSettings = TABULAR_NUMERALS,
                    color = activeColor,
                ),
            modifier = Modifier.align(Alignment.Center).padding(top = 8.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun DrumSlotHeader(
    label: String,
    isLocked: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style =
                FrmlnTextStyles.MicroLabel.copy(
                    fontSize = 9.sp,
                    color = if (isLocked) FrmlnColors.TextSecondary else FrmlnColors.TextGhost,
                ),
            maxLines = 1,
        )
        if (isLocked) {
            Box(
                modifier = Modifier.size(FrmlnDimens.ActiveDotSize).clip(CircleShape).background(accent),
            )
        }
    }
}
