@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frmln.camera.audio.HapticFeedbackController
import com.frmln.camera.audio.MechanicalCue
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import kotlin.math.abs

private const val SHUTTER_COLUMN_WEIGHT = 2f
private const val SIDE_COLUMN_WEIGHT = 1f
private const val DIMMED_DECK_ALPHA = 0.28f

internal data class DeckContext(
    val state: CameraUiState,
    val actions: HudActions,
    val accent: Color,
    val enabled: Boolean,
)

private data class GridCellSpec(
    val label: String,
    val labelColor: Color,
    val showAccentDot: Boolean,
    val accent: Color,
    val description: String,
)

@Composable
internal fun ControlDeck(
    state: CameraUiState,
    actions: HudActions,
    dimmed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ctx =
        DeckContext(
            state = state,
            actions = actions,
            accent = Color(state.accentTheme.colorArgb),
            enabled = !dimmed,
        )
    val totalHeight = FrmlnDimens.DeckRowHeight * 3

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .height(totalHeight)
                .background(FrmlnColors.DeepBlack)
                .alpha(if (dimmed) DIMMED_DECK_ALPHA else 1f),
    ) {
        HorizontalHairline()
        Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
            LeftUtilityColumn(ctx, Modifier.weight(SIDE_COLUMN_WEIGHT).fillMaxHeight())
            VerticalHairline()
            Column(modifier = Modifier.weight(SHUTTER_COLUMN_WEIGHT).fillMaxHeight()) {
                EvCell(ctx, Modifier.weight(1f).fillMaxWidth())
                HorizontalHairline()
                FrmlnLogoShutter(
                    spec =
                        FrmlnLogoShutterState(
                            enabled = ctx.enabled && ctx.state.isShutterEnabled,
                            accentColor = ctx.accent,
                            captureProgress = ctx.state.captureProgress,
                            processingProgress = ctx.state.processingProgress,
                        ),
                    onProgressSettled = ctx.actions.vm::resetProgressIfComplete,
                    onClick = ctx.actions.onShutterPressed,
                    modifier = Modifier.weight(2f).fillMaxWidth(),
                )
            }
            VerticalHairline()
            SpeedDrumColumn(ctx, Modifier.weight(SIDE_COLUMN_WEIGHT).fillMaxHeight())
            VerticalHairline()
            IsoDrumColumn(ctx, Modifier.weight(SIDE_COLUMN_WEIGHT).fillMaxHeight())
        }
    }
}

@Composable
private fun LeftUtilityColumn(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        LensCell(ctx, Modifier.weight(1f).fillMaxWidth())
        HorizontalHairline()
        ModeCell(ctx, Modifier.weight(1f).fillMaxWidth())
        HorizontalHairline()
        FocusCell(ctx, Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun LensCell(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val caps = ctx.state.capabilities
    val lensTitle =
        caps?.availableApertures?.takeIf { it.size > 1 }
            ?.let { "AP f/${it[ctx.state.stop]}" } ?: "LENS"
    val focalRaw = caps?.focalLengthLabel ?: "24mm"
    val focalNumber = focalRaw.replace("mm", "", ignoreCase = true)

    val clickMod =
        if (ctx.enabled) {
            Modifier.clickable {
                ctx.actions.vm.adjust("LENS", 1)
                ctx.actions.vm.playCue(MechanicalCue.MODULE_CLICK)
                HapticFeedbackController.moduleClick(view)
            }
        } else {
            Modifier
        }

    GridCellBox(
        spec = GridCellSpec(lensTitle, FrmlnColors.TextPrimary, false, ctx.accent, "Lens $focalRaw"),
        modifier = modifier.then(clickMod),
    ) {
        Text(
            text =
                buildAnnotatedString {
                    append(focalNumber)
                    withStyle(
                        SpanStyle(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            baselineShift = BaselineShift.Superscript,
                        ),
                    ) {
                        append("MM")
                    }
                },
            style = FrmlnTextStyles.HeroValue.copy(fontSize = 20.sp, color = FrmlnColors.TextPrimary),
            maxLines = 1,
        )
    }
}

@Composable
private fun ModeCell(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val clickMod =
        if (ctx.enabled) {
            Modifier.clickable {
                HapticFeedbackController.moduleClick(view)
                ctx.actions.onCycleMode()
            }
        } else {
            Modifier
        }

    GridCellBox(
        spec = GridCellSpec("MODE", FrmlnColors.TextPrimary, true, ctx.accent, "Mode ${ctx.state.mode.deckLabel}"),
        modifier = modifier.then(clickMod),
    ) {
        Text(
            text = ctx.state.mode.deckLabel,
            style = FrmlnTextStyles.HeroValue.copy(fontSize = 18.sp, color = FrmlnColors.TextPrimary),
            maxLines = 1,
        )
    }
}

@Composable
private fun FocusCell(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val isManualFocus = ctx.state.focus >= 0f
    val labelColor = if (isManualFocus) FrmlnColors.TextPrimary else FrmlnColors.TextMuted
    val vm = ctx.actions.vm
    val gestureMod =
        if (ctx.enabled) {
            Modifier
                .pointerInput(vm) {
                    detectTapGestures(
                        onTap = {
                            vm.toggleFocusMode()
                            HapticFeedbackController.moduleClick(view)
                        },
                        onDoubleTap = {
                            vm.adjust("FOCUS", 0)
                            vm.playCue(MechanicalCue.MODULE_CLICK)
                            HapticFeedbackController.moduleClick(view)
                        },
                    )
                }
                .vernier(vm, "FOCUS") { boundary ->
                    vm.playCue(MechanicalCue.DIAL_TICK, boundary)
                    HapticFeedbackController.dialTick(view, boundary)
                }
        } else {
            Modifier
        }

    GridCellBox(
        spec = GridCellSpec("FOCUS", labelColor, isManualFocus, ctx.accent, "Focus ${ctx.state.focusDisplay}"),
        modifier = modifier.then(gestureMod),
    ) {
        Text(
            text = ctx.state.focusDisplay,
            style = FrmlnTextStyles.TileValue.copy(fontSize = 17.sp, color = labelColor),
            maxLines = 1,
        )
    }
}

@Composable
private fun EvCell(
    ctx: DeckContext,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val evActive = ctx.state.mode != CameraMode.M
    val evUnit = ctx.state.capabilities?.aeCompensationStep ?: (1f / 3f)
    val evStops = (ctx.state.evIndex * evUnit).coerceIn(-3f, 3f)
    val scrubMod =
        if (ctx.enabled && evActive) {
            Modifier.vernier(ctx.actions.vm, "EV") { boundary ->
                ctx.actions.vm.playCue(MechanicalCue.DIAL_TICK, boundary)
                HapticFeedbackController.dialTick(view, boundary)
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .background(FrmlnColors.DeepBlack)
                .then(scrubMod)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .semantics { contentDescription = "Exposure compensation ${ctx.state.evDisplay}" },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "EV",
                style = FrmlnTextStyles.MicroLabel.copy(color = if (evActive) ctx.accent else FrmlnColors.TextMuted),
            )
            EvTickRuler(
                evStops = evStops,
                accent = if (evActive) ctx.accent else FrmlnColors.TextMuted,
                modifier = Modifier.weight(1f).height(12.dp).padding(start = 8.dp, end = 4.dp),
            )
        }
        Text(
            text = ctx.state.evDisplay,
            style =
                FrmlnTextStyles.HeroValue.copy(
                    fontSize = 23.sp,
                    color = if (evActive) FrmlnColors.TextPrimary else FrmlnColors.TextSecondary,
                ),
            modifier = Modifier.align(Alignment.Center).padding(top = 12.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun EvTickRuler(
    evStops: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val tickCount = 7
        val centerIdx = tickCount / 2
        val stepX = size.width / (tickCount - 1).coerceAtLeast(1)
        val centerY = size.height * 0.5f

        for (i in 0 until tickCount) {
            val x = i * stepX
            if (i == centerIdx) {
                drawLine(accent, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
            } else {
                drawCircle(FrmlnColors.TextMuted, radius = 1.1.dp.toPx(), center = Offset(x, centerY))
            }
        }

        if (abs(evStops) >= 0.05f) {
            val needleFraction = ((evStops / 3f) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val needleX = needleFraction * size.width
            drawLine(
                color = FrmlnColors.TextPrimary,
                start = Offset(needleX, 1.dp.toPx()),
                end = Offset(needleX, size.height - 1.dp.toPx()),
                strokeWidth = 1.5.dp.toPx(),
            )
        }
    }
}

@Composable
private fun GridCellBox(
    spec: GridCellSpec,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier =
            modifier
                .background(FrmlnColors.DeepBlack)
                .padding(horizontal = 7.dp, vertical = 6.dp)
                .semantics { contentDescription = spec.description },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = spec.label,
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = spec.labelColor),
                maxLines = 1,
            )
            if (spec.showAccentDot) {
                Box(
                    modifier =
                        Modifier
                            .size(FrmlnDimens.ActiveDotSize)
                            .clip(CircleShape)
                            .background(spec.accent),
                )
            }
        }
        Box(
            modifier = Modifier.align(Alignment.Center).padding(top = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
internal fun HorizontalHairline(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(FrmlnDimens.HairlineStroke)
                .background(FrmlnColors.GridLine),
    )
}

@Composable
internal fun VerticalHairline(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                .width(FrmlnDimens.HairlineStroke)
                .background(FrmlnColors.GridLine),
    )
}
