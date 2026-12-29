package com.frmln.camera.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnMotion
import com.frmln.camera.ui.theme.FrmlnTextStyles

private const val CENTER_COLUMN_WEIGHT = 1.3f
private const val PILL_HORIZONTAL_PADDING_DP = 10
private const val PILL_VERTICAL_PADDING_DP = 6
private const val CARD_HORIZONTAL_PADDING_DP = 10
private const val CARD_VERTICAL_PADDING_DP = 8
private const val HALF = 0.5f

data class ModuleCardSpec(
    val label: String,
    val value: String,
    val valueColor: Color = FrmlnColors.TextPrimary,
    val isHero: Boolean = false,
    val showManualDot: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

@Composable
internal fun SeamPillStrip(
    state: CameraUiState,
    actions: HudActions,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FrmlnDimens.SeamPillStripHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
    ) {
        SeamPill(
            text = "LOOK ${state.look.label}",
            isActive = false,
            description = "Look ${state.look.label}",
            onClick = actions.onCycleLook,
            modifier = Modifier.weight(1f),
        )
        SeamPill(
            text = "RATIO ${state.ratio.label}",
            isActive = false,
            description = "Frameline ratio ${state.ratio.label}",
            onClick = actions.onStepRatio,
            modifier = Modifier.weight(1f),
        )
        SeamPill(
            text = state.captureFormat.label,
            isActive = state.isRawOnly,
            description = "Capture format ${state.captureFormat.label}",
            onClick = actions.onToggleCaptureFormat,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SeamPill(
    text: String,
    isActive: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (isActive) FrmlnColors.AccentOrange else FrmlnColors.ModuleBevel
    val bgColor = if (isActive) FrmlnColors.ModuleSurfaceActive else FrmlnColors.ModuleSurface
    Box(
        modifier =
            modifier
                .height(30.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(bgColor)
                .border(FrmlnDimens.BevelStroke, borderColor, RoundedCornerShape(6.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = PILL_HORIZONTAL_PADDING_DP.dp, vertical = PILL_VERTICAL_PADDING_DP.dp)
                .semantics {
                    contentDescription = description
                    stateDescription = if (isActive) "on" else "off"
                },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (isActive) {
                Box(
                    modifier =
                        Modifier
                            .size(FrmlnDimens.ActiveDotSize)
                            .clip(CircleShape)
                            .background(FrmlnColors.AccentOrange),
                )
            }
            Text(text = text, style = FrmlnTextStyles.PillLabel, maxLines = 1)
        }
    }
}

@Composable
internal fun ControlDeck(
    state: CameraUiState,
    actions: HudActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter)) {
        DeckTopRow(state = state, vm = actions.vm)
        DeckExposureRow(state = state, vm = actions.vm, onCycleMode = actions.onCycleMode)
        DeckActionRow(
            state = state,
            onToggleGrid = actions.onToggleGrid,
            onShutterPressed = actions.onShutterPressed,
        )
    }
}

@Composable
private fun DeckTopRow(
    state: CameraUiState,
    vm: CameraViewModel,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FrmlnDimens.DeckRowHeight),
        horizontalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
    ) {
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label =
                        state.capabilities?.availableApertures?.takeIf { it.size > 1 }
                            ?.let { "AP f/" + it[state.stop] } ?: "LENS",
                    value = state.capabilities?.focalLengthLabel ?: "24mm",
                ),
            modifier = Modifier.weight(1f).vernier(vm, "LENS"),
        )
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label = "EV",
                    value = state.evDisplay,
                    valueColor = if (state.mode == CameraMode.M) FrmlnColors.TextSecondary else FrmlnColors.TextPrimary,
                    isHero = true,
                ),
            modifier = Modifier.weight(CENTER_COLUMN_WEIGHT).vernier(vm, "EV"),
        )
        ModuleCard(
            spec = ModuleCardSpec(label = "FOCUS", value = state.focusDisplay),
            modifier = Modifier.weight(1f).vernier(vm, "FOCUS"),
        )
    }
}

@Composable
private fun DeckExposureRow(
    vm: CameraViewModel,
    state: CameraUiState,
    onCycleMode: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FrmlnDimens.DeckRowHeight),
        horizontalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
    ) {
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label = "MODE",
                    value = state.mode.label,
                    isHero = true,
                    onClick = onCycleMode,
                ),
            modifier = Modifier.weight(1f),
        )
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label = "SS",
                    value = state.shutterDisplay,
                    valueColor = if (state.mode == CameraMode.P) FrmlnColors.TextMuted else FrmlnColors.TextPrimary,
                    showManualDot = state.mode != CameraMode.P,
                ),
            modifier = Modifier.weight(CENTER_COLUMN_WEIGHT).vernier(vm, "SS"),
        )
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label = "ISO",
                    value = state.isoDisplay,
                    valueColor = if (state.mode == CameraMode.M) FrmlnColors.TextPrimary else FrmlnColors.TextMuted,
                    showManualDot = state.mode == CameraMode.M,
                ),
            modifier = Modifier.weight(1f).vernier(vm, "ISO"),
        )
    }
}

@Composable
private fun DeckActionRow(
    state: CameraUiState,
    onToggleGrid: () -> Unit,
    onShutterPressed: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FrmlnDimens.DeckActionRowHeight),
        horizontalArrangement = Arrangement.spacedBy(FrmlnDimens.Gutter),
    ) {
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label = "ROLL",
                    value = "(${state.rollCount})",
                    valueColor = FrmlnColors.TextSecondary,
                ),
            modifier = Modifier.weight(1f),
        )
        ShutterModule(
            enabled = state.isShutterEnabled,
            onClick = onShutterPressed,
            modifier = Modifier.weight(CENTER_COLUMN_WEIGHT),
        )
        ModuleCard(
            spec =
                ModuleCardSpec(
                    label = if (state.gridEnabled) "GRID ON" else "GRID",
                    value = "AWB",
                    valueColor = FrmlnColors.TextSecondary,
                    showManualDot = state.gridEnabled,
                    onClick = onToggleGrid,
                ),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ModuleCard(
    spec: ModuleCardSpec,
    modifier: Modifier = Modifier,
) {
    val clickModifier = spec.onClick?.let { Modifier.clickable(onClick = it) } ?: Modifier
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(FrmlnDimens.ModuleCornerRadius))
                .background(FrmlnColors.ModuleSurface)
                .border(
                    width = FrmlnDimens.BevelStroke,
                    color = FrmlnColors.ModuleBevel,
                    shape = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius),
                )
                .then(clickModifier)
                .padding(horizontal = CARD_HORIZONTAL_PADDING_DP.dp, vertical = CARD_VERTICAL_PADDING_DP.dp)
                .semantics {
                    contentDescription = "${spec.label}, ${spec.value}"
                },
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = spec.label, style = FrmlnTextStyles.MicroLabel, maxLines = 1)
            if (spec.showManualDot) {
                Box(
                    modifier =
                        Modifier
                            .size(FrmlnDimens.ActiveDotSize)
                            .clip(CircleShape)
                            .background(FrmlnColors.AccentOrange),
                )
            }
        }
        Text(
            text = spec.value,
            style =
                (if (spec.isHero) FrmlnTextStyles.HeroValue else FrmlnTextStyles.TileValue)
                    .copy(color = spec.valueColor),
            maxLines = 1,
        )
    }
}

@Composable
private fun ShutterModule(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) FrmlnMotion.SHUTTER_PRESS_SCALE else 1f,
        animationSpec = tween(durationMillis = FrmlnMotion.SHUTTER_PRESS_DURATION_MS),
        label = "shutter_scale",
    )

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(FrmlnDimens.ModuleCornerRadius))
                .background(FrmlnColors.ModuleSurface)
                .border(
                    width = FrmlnDimens.BevelStroke,
                    color = FrmlnColors.ModuleBevel,
                    shape = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius),
                )
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .semantics {
                    contentDescription = "Shutter button"
                    stateDescription = if (enabled) "ready" else "disabled"
                },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier =
                Modifier
                    .size(FrmlnDimens.ShutterOuterSize)
                    .scale(scale),
        ) {
            val ringStroke = 3.dp.toPx()
            val ringColor = if (enabled) FrmlnColors.ShutterRing else FrmlnColors.TextMuted
            drawCircle(
                color = ringColor,
                radius = (size.minDimension - ringStroke) * HALF,
                style = Stroke(width = ringStroke),
            )
            drawCircle(
                color = FrmlnColors.ShutterCore,
                radius = FrmlnDimens.ShutterInnerSize.toPx() * HALF,
            )
        }
    }
}
