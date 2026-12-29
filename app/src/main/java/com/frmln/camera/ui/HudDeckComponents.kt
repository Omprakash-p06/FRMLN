@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import kotlinx.coroutines.delay

internal const val DECK_COL_LEFT_WEIGHT = 1f
internal const val DECK_COL_CENTER_WEIGHT = 2f
internal const val DECK_COL_SPEED_WEIGHT = 1f
internal const val DECK_COL_ISO_WEIGHT = 1f
internal val DECK_COLUMN_WEIGHTS =
    listOf(
        DECK_COL_LEFT_WEIGHT,
        DECK_COL_CENTER_WEIGHT,
        DECK_COL_SPEED_WEIGHT,
        DECK_COL_ISO_WEIGHT,
    )
private const val DECK_TOTAL_UNITS = 5f
private const val UNIT_CELL_HEIGHT_RATIO = 0.88f
private const val DIMMED_DECK_ALPHA = 0.28f
private const val MODE_HINT_DURATION_MS = 480L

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
    val bgColor: Color = FrmlnColors.DeepBlack,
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
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .background(FrmlnColors.DeepBlack)
                .alpha(if (dimmed) DIMMED_DECK_ALPHA else 1f),
    ) {
        // Uniform modular unit: every 1x1 cell shares one identical width & height across all 4 rows.
        val unitHeight = (maxWidth / DECK_TOTAL_UNITS * UNIT_CELL_HEIGHT_RATIO).coerceIn(56.dp, 66.dp)
        val matrixHeight = unitHeight * 3

        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalHairline()
            if (!dimmed) {
                UtilityRail(
                    s = state,
                    vm = actions.vm,
                    enabled = true,
                    rowHeight = unitHeight,
                )
                HorizontalHairline()
            }
            Row(modifier = Modifier.fillMaxWidth().height(matrixHeight)) {
                LeftUtilityColumn(ctx, Modifier.weight(DECK_COL_LEFT_WEIGHT).fillMaxHeight())
                VerticalHairline()
                Column(modifier = Modifier.weight(DECK_COL_CENTER_WEIGHT).fillMaxHeight()) {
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
                SpeedDrumColumn(ctx, Modifier.weight(DECK_COL_SPEED_WEIGHT).fillMaxHeight())
                VerticalHairline()
                IsoDrumColumn(ctx, Modifier.weight(DECK_COL_ISO_WEIGHT).fillMaxHeight())
            }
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
            ?.let {
                "AP " + (if (ctx.state.autoStop && ctx.state.mode == CameraMode.S)"AUTO " else "") +
                    ctx.actions.vm.stopLabel
            } ?: "LENS"
    val focalRaw = caps?.focalLengthLabel ?: "24mm"
    val focalNumber = focalRaw.replace("mm", "", ignoreCase = true)

    val clickMod =
        if (ctx.enabled) {
            Modifier.clickable {
                if (ctx.state.lenses.size > 1) {
                    ctx.actions.vm.cycleLens()
                } else {
                    ctx.actions.vm.panel("AP")
                    ctx.actions.vm.playCue(MechanicalCue.MODULE_CLICK)
                }
                HapticFeedbackController.moduleClick(view)
            }
        } else {
            Modifier
        }

    GridCellBox(
        spec =
            GridCellSpec(
                label = lensTitle,
                labelColor = FrmlnColors.TextPrimary,
                showAccentDot = ctx.state.lenses.size > 1,
                accent = ctx.accent,
                description = "Lens $focalRaw",
            ),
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
            style = FrmlnTextStyles.HeroValue.copy(fontSize = 21.sp, color = FrmlnColors.TextPrimary),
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
    var highlighted by remember { mutableStateOf(false) }
    LaunchedEffect(ctx.state.modeHintPulseId) {
        if (ctx.state.modeHintPulseId > 0) {
            highlighted = true
            delay(MODE_HINT_DURATION_MS)
            highlighted = false
        }
    }
    val pulseBg by animateColorAsState(
        targetValue = if (highlighted) ctx.accent.copy(alpha = 0.24f) else FrmlnColors.DeepBlack,
        animationSpec = tween(140),
        label = "mode_hint_bg",
    )
    val borderMod = if (highlighted) Modifier.border(1.5.dp, ctx.accent) else Modifier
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
        spec =
            GridCellSpec(
                label = "MODE",
                labelColor = if (highlighted) ctx.accent else FrmlnColors.TextPrimary,
                showAccentDot = true,
                accent = ctx.accent,
                description = "Mode ${ctx.state.mode.deckLabel}",
                bgColor = pulseBg,
            ),
        modifier = modifier.then(borderMod).then(clickMod),
    ) {
        Text(
            text = ctx.state.mode.deckLabel,
            style = FrmlnTextStyles.HeroValue.copy(fontSize = 19.sp, color = FrmlnColors.TextPrimary),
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
    val editable = ctx.state.isFocusEditable
    val isManualFocus = editable && ctx.state.focus >= 0f
    val labelColor = if (isManualFocus) FrmlnColors.TextPrimary else FrmlnColors.TextMuted
    val gestureMod =
        if (ctx.enabled) Modifier.focusControlModifier(ctx.actions.vm, editable, view) else Modifier

    GridCellBox(
        spec =
            GridCellSpec(
                label = "FOCUS",
                labelColor = labelColor,
                showAccentDot = isManualFocus,
                accent = ctx.accent,
                description = "Focus ${ctx.state.focusDisplay}",
                bgColor = if (isManualFocus) FrmlnColors.ModuleSurface else FrmlnColors.DeepBlack,
            ),
        modifier = modifier.then(gestureMod),
    ) {
        Text(
            text = ctx.state.focusDisplay,
            style = FrmlnTextStyles.TileValue.copy(fontSize = 18.sp, color = labelColor),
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
    val evActive = ctx.state.isEvEditable
    val evUnit = ctx.state.capabilities?.aeCompensationStep?.takeIf { it > 0f } ?: (1f / 3f)
    val baseStops = (ctx.state.evIndex * evUnit).coerceIn(-3f, 3f)
    var subStepFraction by remember { mutableFloatStateOf(0f) }
    val gestureMod =
        if (ctx.enabled && evActive) {
            Modifier.evControlModifier(ctx.actions.vm, evUnit, view) { subStepFraction = it }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .background(FrmlnColors.DeepBlack)
                .then(gestureMod)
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
                evStops = (baseStops + subStepFraction).coerceIn(-3f, 3f),
                accent = if (evActive) ctx.accent else FrmlnColors.TextMuted,
                modifier = Modifier.weight(1f).height(14.dp).padding(start = 8.dp, end = 4.dp),
            )
        }
        Text(
            text = ctx.state.evDisplay,
            style =
                FrmlnTextStyles.HeroValue.copy(
                    fontSize = 24.sp,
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
        val centerX = size.width * 0.5f
        val pxPerStop = size.width / 6.5f
        val centerY = size.height * 0.5f

        // Smooth sliding 1/3-stop ticks shifting 1:1 with live EV value
        for (third in -9..9) {
            val stop = third / 3f
            val x = centerX + (stop - evStops) * pxPerStop
            if (x in 0f..size.width) {
                val isWholeStop = third % 3 == 0
                val isZero = third == 0
                if (isZero) {
                    drawLine(
                        color = FrmlnColors.TextPrimary.copy(alpha = 0.7f),
                        start = Offset(x, 2.dp.toPx()),
                        end = Offset(x, size.height - 2.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                } else {
                    drawCircle(
                        color = if (isWholeStop) FrmlnColors.TextSecondary else FrmlnColors.TextMuted,
                        radius = if (isWholeStop) 1.3.dp.toPx() else 0.9.dp.toPx(),
                        center = Offset(x, centerY),
                    )
                }
            }
        }

        // Fixed center accent needle
        drawLine(
            color = accent,
            start = Offset(centerX, 0f),
            end = Offset(centerX, size.height),
            strokeWidth = 1.6.dp.toPx(),
        )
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
                .background(spec.bgColor)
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
