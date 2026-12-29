@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

private const val DRUM_DRAG_STEP_DP = 24f

internal data class ExposureDrumSpec(
    val label: String,
    val prevText: String,
    val currentText: String,
    val nextText: String,
    val isEditable: Boolean,
    val accent: Color,
    val enabled: Boolean,
    val onStep: (Int) -> Boolean,
    val onLockedAttempt: () -> Unit,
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
                isEditable = ctx.state.isSpeedEditable,
                accent = ctx.accent,
                enabled = ctx.enabled,
                onStep = { delta -> vm.adjust("SS", delta) },
                onLockedAttempt = { vm.signalModeLocked("SPEED") },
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
                isEditable = ctx.state.isIsoEditable,
                accent = ctx.accent,
                enabled = ctx.enabled,
                onStep = { delta -> vm.adjust("ISO", delta) },
                onLockedAttempt = { vm.signalModeLocked("ISO") },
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
    val neighborColor = if (spec.isEditable) FrmlnColors.TextMuted else FrmlnColors.TextGhost
    val dragMod = if (spec.enabled) Modifier.drumDragModifier(spec, view) else Modifier

    Column(
        modifier =
            modifier
                .background(FrmlnColors.DeepBlack)
                .then(dragMod)
                .semantics {
                    val stateLabel = if (spec.isEditable) "manual" else "auto locked"
                    contentDescription = "${spec.label} ${spec.currentText} $stateLabel"
                },
    ) {
        DrumNeighborSlot(
            spec.prevText,
            neighborColor,
            spec.enabled,
            { handleSlotTap(spec, -1, view) },
            Modifier.weight(1f),
        )
        HorizontalHairline()
        DrumActiveSlot(spec, { if (!spec.isEditable) rejectLocked(spec, view) }, Modifier.weight(1f))
        HorizontalHairline()
        DrumNeighborSlot(
            spec.nextText,
            neighborColor,
            spec.enabled,
            { handleSlotTap(spec, 1, view) },
            Modifier.weight(1f),
        )
    }
}

private fun Modifier.drumDragModifier(
    spec: ExposureDrumSpec,
    view: View,
): Modifier =
    pointerInput(spec.label, spec.isEditable) {
        var travel = 0f
        var alerted = false
        detectVerticalDragGestures(
            onDragStart = {
                travel = 0f
                alerted = false
            },
        ) { change, dragY ->
            change.consume()
            if (!spec.isEditable) {
                if (!alerted) {
                    alerted = true
                    rejectLocked(spec, view)
                }
            } else {
                travel += -dragY / DRUM_DRAG_STEP_DP.dp.toPx()
                val steps = travel.toInt()
                if (steps != 0) {
                    stepDrum(spec, steps, view)
                    travel -= steps
                }
            }
        }
    }

private fun handleSlotTap(
    spec: ExposureDrumSpec,
    delta: Int,
    view: View,
) {
    if (spec.isEditable) {
        stepDrum(spec, delta, view)
    } else {
        rejectLocked(spec, view)
    }
}

private fun rejectLocked(
    spec: ExposureDrumSpec,
    view: View,
) {
    HapticFeedbackController.lockedReject(view)
    spec.onLockedAttempt()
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
    onTapLocked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeColor = if (spec.isEditable) FrmlnColors.TextPrimary else FrmlnColors.TextMuted
    val bgColor = if (spec.isEditable) FrmlnColors.ModuleSurface else FrmlnColors.DeepBlack
    val clickMod = if (spec.enabled && !spec.isEditable) Modifier.clickable(onClick = onTapLocked) else Modifier

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .background(bgColor)
                .then(clickMod)
                .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        DrumSlotHeader(
            label = spec.label,
            isEditable = spec.isEditable,
            accent = spec.accent,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        Text(
            text = spec.currentText,
            style =
                FrmlnTextStyles.DrumValue.copy(
                    fontFamily = SansFamily,
                    fontWeight = if (spec.isEditable) FontWeight.SemiBold else FontWeight.Medium,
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
    isEditable: Boolean,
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
                    color = if (isEditable) FrmlnColors.TextSecondary else FrmlnColors.TextGhost,
                ),
            maxLines = 1,
        )
        if (isEditable) {
            Box(
                modifier = Modifier.size(FrmlnDimens.ActiveDotSize).clip(CircleShape).background(accent),
            )
        }
    }
}
