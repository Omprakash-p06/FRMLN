@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.view.View
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.abs
import kotlin.math.floor

private const val DRUM_DRAG_STEP_DP = 24f

internal data class ExposureDrumSpec(
    val label: String,
    val labels: List<String>,
    val activeIndex: Int,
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
    val labels = remember(values) { values.map(ExposureLadders::formatDrumShutter) }
    val activeIdx =
        remember(values, ctx.state.shutter) {
            ExposureLadders.closestShutterIndex(values, ctx.state.shutter)
        }
    val vm = ctx.actions.vm

    ExposureDrumColumn(
        spec =
            ExposureDrumSpec(
                label = "SPEED",
                labels = labels,
                activeIndex = activeIdx,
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
    val labels = remember(values) { values.map(Int::toString) }
    val activeIdx =
        remember(values, ctx.state.sensitivity) {
            ExposureLadders.closestIsoIndex(values, ctx.state.sensitivity)
        }
    val vm = ctx.actions.vm

    ExposureDrumColumn(
        spec =
            ExposureDrumSpec(
                label = "ISO",
                labels = labels,
                activeIndex = activeIdx,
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
    val dragMod = if (spec.enabled) Modifier.drumDragModifier(spec, view) else Modifier
    val currentText = spec.labels.getOrNull(spec.activeIndex).orEmpty()
    val animatedIndex =
        animateFloatAsState(
            targetValue = spec.activeIndex.toFloat(),
            animationSpec =
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 260f,
                ),
            label = "drum_wheel_${spec.label}",
        )

    BoxWithConstraints(
        modifier =
            modifier
                .background(FrmlnColors.DeepBlack)
                .clipToBounds()
                .then(dragMod)
                .semantics {
                    val stateLabel = if (spec.isEditable) "manual" else "auto locked"
                    contentDescription = "${spec.label} $currentText $stateLabel"
                },
    ) {
        val slotHeight = maxHeight / 3f
        val slotHeightPx = with(LocalDensity.current) { slotHeight.toPx() }
        DrumBackgroundTracks(spec = spec, view = view)
        SlidingDrumValues(
            labels = spec.labels,
            animatedIndex = animatedIndex,
            slotHeight = slotHeight,
            slotHeightPx = slotHeightPx,
            isEditable = spec.isEditable,
        )
    }
}

@Composable
private fun DrumBackgroundTracks(
    spec: ExposureDrumSpec,
    view: View,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        val topClick = if (spec.enabled) Modifier.clickable { handleSlotTap(spec, -1, view) } else Modifier
        val midClick =
            if (spec.enabled && !spec.isEditable) {
                Modifier.clickable {
                    HapticFeedbackController.lockedReject(view)
                    spec.onLockedAttempt()
                }
            } else {
                Modifier
            }
        val botClick = if (spec.enabled) Modifier.clickable { handleSlotTap(spec, 1, view) } else Modifier

        Box(modifier = Modifier.weight(1f).fillMaxWidth().then(topClick))
        HorizontalHairline()
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(if (spec.isEditable) FrmlnColors.ModuleSurface else FrmlnColors.DeepBlack)
                    .then(midClick),
        ) {
            DrumSlotHeader(
                label = spec.label,
                isEditable = spec.isEditable,
                accent = spec.accent,
                modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 6.dp, vertical = 5.dp),
            )
            DrumWindowNotches(
                color = if (spec.isEditable) spec.accent else FrmlnColors.GridLine,
                modifier = Modifier.fillMaxSize(),
            )
        }
        HorizontalHairline()
        Box(modifier = Modifier.weight(1f).fillMaxWidth().then(botClick))
    }
}

@Composable
private fun SlidingDrumValues(
    labels: List<String>,
    animatedIndex: State<Float>,
    slotHeight: androidx.compose.ui.unit.Dp,
    slotHeightPx: Float,
    isEditable: Boolean,
) {
    val anchor = floor(animatedIndex.value).toInt()
    val start = (anchor - 1).coerceAtLeast(0)
    val end = (anchor + 2).coerceAtMost(labels.lastIndex)
    val centerColor = if (isEditable) FrmlnColors.TextPrimary else FrmlnColors.TextSecondary
    val outerColor = if (isEditable) FrmlnColors.TextMuted else FrmlnColors.TextGhost

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        for (i in start..end) {
            val isCenter = i == anchor
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(slotHeight)
                        .graphicsLayer {
                            val rel = i - animatedIndex.value
                            val centerBias = (1f - (abs(rel) * 2f).coerceIn(0f, 1f)) * 4.dp.toPx()
                            translationY = rel * slotHeightPx + centerBias
                            val dist = abs(rel).coerceIn(0f, 2f)
                            alpha = (1f - dist * 0.42f).coerceIn(0.18f, 1f)
                            val s = 1f - dist * 0.08f
                            scaleX = s
                            scaleY = s
                        },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labels[i],
                    style =
                        FrmlnTextStyles.DrumValue.copy(
                            fontFamily = SansFamily,
                            fontWeight = if (isCenter && isEditable) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = if (isCenter) 18.sp else 16.sp,
                            fontFeatureSettings = TABULAR_NUMERALS,
                            color = if (isCenter) centerColor else outerColor,
                        ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DrumWindowNotches(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val cy = size.height * 0.56f
        val notchW = 3.5.dp.toPx()
        val notchH = 3.dp.toPx()
        val left =
            Path().apply {
                moveTo(0f, cy - notchH)
                lineTo(notchW, cy)
                lineTo(0f, cy + notchH)
                close()
            }
        val right =
            Path().apply {
                moveTo(size.width, cy - notchH)
                lineTo(size.width - notchW, cy)
                lineTo(size.width, cy + notchH)
                close()
            }
        drawPath(left, color)
        drawPath(right, color)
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
                    HapticFeedbackController.lockedReject(view)
                    spec.onLockedAttempt()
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
        HapticFeedbackController.lockedReject(view)
        spec.onLockedAttempt()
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
