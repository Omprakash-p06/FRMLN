@file:Suppress("MagicNumber", "LongMethod", "CyclomaticComplexMethod", "TooManyFunctions")

package com.frmln.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.SansFamily
import com.frmln.camera.ui.theme.TABULAR_NUMERALS

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun UtilityRail(
    s: CameraUiState,
    vm: CameraViewModel,
    enabled: Boolean,
    rowHeight: Dp = FrmlnDimens.DeckRowHeight,
    modifier: Modifier = Modifier,
) {
    val accent = Color(s.accentTheme.colorArgb)
    val toolsActiveCount = s.assists.size + (if (s.cube != null && s.mix > 0) 1 else 0)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(rowHeight)
                .background(FrmlnColors.DeepBlack),
    ) {
        // Col 1 (1f): aligns with LENS / MODE / FOCUS
        RailCell(
            name = "ROLL",
            value = s.caption("ROLL", false, toolsActiveCount),
            active = false,
            accent = accent,
            enabled = enabled,
            onClick = { vm.activate("ROLL") },
            onLongClick = { vm.panel("TOOLS") },
            modifier = Modifier.weight(DECK_COL_LEFT_WEIGHT).fillMaxHeight(),
        )
        VerticalHairline()
        // Col 2 (2f): aligns with EV + Shutter; centered split aligns with EV 0 needle & shutter dot
        Row(modifier = Modifier.weight(DECK_COL_CENTER_WEIGHT).fillMaxHeight()) {
            val slot0 = s.deck[0].name
            val slot0Active = (slot0 == "GRID" && s.gridEnabled) || s.assists.any { it.name == slot0 }
            RailCell(
                name = slot0,
                value = s.caption(slot0, slot0Active, toolsActiveCount),
                active = slot0Active,
                accent = accent,
                enabled = enabled,
                onClick = { vm.activate(slot0) },
                onLongClick = { vm.panel("Slot 1") },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            VerticalHairline()
            val slot1 = s.deck[1].name
            val slot1Active = (slot1 == "GRID" && s.gridEnabled) || s.assists.any { it.name == slot1 }
            RailCell(
                name = slot1,
                value = s.caption(slot1, slot1Active, toolsActiveCount),
                active = slot1Active,
                accent = accent,
                enabled = enabled,
                onClick = { vm.activate(slot1) },
                onLongClick = { vm.panel("Slot 2") },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        VerticalHairline()
        // Col 3 (1f): aligns with SPEED drum
        RailCell(
            name = "LOOK",
            value = s.look.label,
            active = s.look != LookId.NEUT,
            accent = accent,
            enabled = enabled,
            onClick = { vm.cycleLook() },
            onLongClick = { vm.panel("LUT") },
            modifier = Modifier.weight(DECK_COL_SPEED_WEIGHT).fillMaxHeight(),
        )
        VerticalHairline()
        // Col 4 (1f): aligns with ISO drum
        RailCell(
            name = "TOOLS",
            value = s.caption("TOOLS", toolsActiveCount > 0, toolsActiveCount),
            active = toolsActiveCount > 0,
            accent = accent,
            enabled = enabled,
            onClick = { vm.activate("TOOLS") },
            onLongClick = { vm.panel("TOOLS") },
            modifier = Modifier.weight(DECK_COL_ISO_WEIGHT).fillMaxHeight(),
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
@Suppress("LongParameterList")
private fun RailCell(
    name: String,
    value: String,
    active: Boolean,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clickMod =
        if (enabled) {
            Modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick)
        } else {
            Modifier
        }
    Box(
        modifier =
            modifier
                .background(if (active) FrmlnColors.ModuleSurface else FrmlnColors.DeepBlack)
                .then(clickMod)
                .padding(horizontal = 7.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = name,
                style =
                    FrmlnTextStyles.MicroLabel.copy(
                        fontSize = 9.sp,
                        color = if (active) FrmlnColors.TextPrimary else FrmlnColors.TextMuted,
                    ),
                maxLines = 1,
            )
            if (active) {
                Box(modifier = Modifier.size(FrmlnDimens.ActiveDotSize).clip(CircleShape).background(accent))
            }
        }
        Text(
            text = value,
            style =
                FrmlnTextStyles.TileValue.copy(
                    fontFamily = SansFamily,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 14.sp,
                    fontFeatureSettings = TABULAR_NUMERALS,
                    color = if (active) FrmlnColors.TextPrimary else FrmlnColors.TextSecondary,
                ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(top = 10.dp),
        )
    }
}

@Composable
internal fun InstrumentOverlays(
    state: CameraUiState,
    vm: CameraViewModel,
) {
    val accent = Color(state.accentTheme.colorArgb)
    if (state.panel == "ROLL") {
        FilmRoll(vm = vm, count = state.rollCount, accent = accent)
    } else if (state.panel.isNotEmpty()) {
        val sheetShape = RoundedCornerShape(10.dp)
        Dialog(
            onDismissRequest = { vm.panel() },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp)
                        .clip(sheetShape)
                        .background(FrmlnColors.Chassis)
                        .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, sheetShape)
                        .verticalScroll(rememberScrollState()),
            ) {
                PanelHeader(title = state.panel, accent = accent, onClose = { vm.panel() })
                PanelBody(state = state, vm = vm, accent = accent)
            }
        }
    }
}

@Composable
private fun PanelHeader(
    title: String,
    accent: Color,
    onClose: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(FrmlnColors.DeepBlack)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title.uppercase(),
            style = FrmlnTextStyles.PillLabel.copy(color = accent, fontSize = 12.sp),
        )
        Text(
            text = "DONE",
            style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextPrimary),
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(FrmlnColors.ModuleSurface)
                    .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, RoundedCornerShape(4.dp))
                    .clickable(onClick = onClose)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun PanelBody(
    state: CameraUiState,
    vm: CameraViewModel,
    accent: Color,
) {
    when (state.panel) {
        "LUT" -> LutMenu(vm, state, accent)
        "INTERVAL" -> IntervalPanelContent(state, vm, accent)
        "TOOLS" -> ToolsPanelContent(state, vm, accent)
        "PRESET" ->
            Recipe.entries
                .filter { it.time == 0L || state.capabilities?.supportsManualSensor == true }
                .forEach { recipe ->
                    Choice(
                        label = recipe.title,
                        trailing = if (state.recipe == recipe) "ACTIVE" else null,
                        selected = state.recipe == recipe,
                        accent = accent,
                    ) { vm.applyTools(recipe.applyTo(state)) }
                }
        "AP" -> AperturePanelContent(state, vm, accent)
        "WB" ->
            WB_LABELS.forEachIndexed { i, label ->
                val selected = i + 1 == state.wb
                Choice(label = label, selected = selected, accent = accent) {
                    vm.applyTools(state.copy(wb = i + 1))
                }
            }
        else ->
            Tool.entries.forEach { tool ->
                val slotIndex = state.panel.last().digitToInt() - 1
                val selected = state.deck.getOrNull(slotIndex) == tool
                Choice(label = tool.description(), selected = selected, accent = accent) {
                    vm.applyTools(state.copy(deck = state.deck.swapSlot(slotIndex, tool)))
                }
            }
    }
}

@Composable
private fun ToolsPanelContent(
    state: CameraUiState,
    vm: CameraViewModel,
    accent: Color,
) {
    Text(
        text = "Long-press middle rail slots to customize.",
        style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextSecondary),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    Choice(
        label = "Shooting presets",
        trailing = state.recipe?.title ?: "Custom",
        accent = accent,
    ) { vm.activate("PRESET") }
    Choice(
        label = "Color filters (.cube LUT)",
        trailing = state.cube?.title ?: "Off",
        selected = state.cube != null && state.mix > 0,
        accent = accent,
    ) { vm.panel("LUT") }
    Choice(
        label = "AEB Bracketing (-1 / 0 / +1 EV)",
        trailing = if (state.aebEnabled) "ON" else "OFF",
        selected = state.aebEnabled,
        accent = accent,
    ) { vm.toggleAeb() }
    val intervalTrailing =
        if (state.intervalRunning) {
            state.intervalStatusLabel
        } else {
            "${state.intervalSeconds}s × ${state.intervalShots}"
        }
    Choice(
        label = "Intervalometer",
        trailing = intervalTrailing,
        selected = state.intervalRunning,
        accent = accent,
    ) { vm.panel("INTERVAL") }
    Tool.entries
        .filter {
            it !in state.deck &&
                it != Tool.PRESET &&
                (it != Tool.AP || state.capabilities?.hasVariableAperture == true)
        }
        .forEach { tool ->
            val enabled = tool in state.assists || (tool == Tool.GRID && state.gridEnabled)
            Choice(
                label = tool.description(),
                trailing = if (enabled) "ON" else "OFF",
                selected = enabled,
                accent = accent,
            ) { vm.activate(tool.name) }
        }
    Choice(label = "Reset default rail", accent = accent) {
        vm.applyTools(state.copy(deck = listOf(Tool.WB, Tool.GRID)))
    }
}

@Composable
private fun IntervalPanelContent(
    state: CameraUiState,
    vm: CameraViewModel,
    accent: Color,
) {
    val intervals = listOf(2, 5, 10, 30)
    val shotCounts = listOf(5, 10, 25, 50)
    val toggleLabel =
        if (state.intervalRunning) {
            "Stop intervalometer (${state.intervalStatusLabel})"
        } else {
            "Start intervalometer"
        }
    Choice(
        label = toggleLabel,
        trailing = if (state.intervalRunning) "STOP" else "START",
        selected = state.intervalRunning,
        accent = accent,
    ) { vm.startIntervalometer() }
    intervals.forEach { sec ->
        Choice(
            label = "Interval: ${sec}s",
            selected = state.intervalSeconds == sec,
            accent = accent,
        ) { vm.configureIntervalometer(sec, state.intervalShots) }
    }
    shotCounts.forEach { total ->
        Choice(
            label = "Shots: $total",
            selected = state.intervalShots == total,
            accent = accent,
        ) { vm.configureIntervalometer(state.intervalSeconds, total) }
    }
}

@Composable
private fun AperturePanelContent(
    state: CameraUiState,
    vm: CameraViewModel,
    accent: Color,
) {
    if (state.mode == CameraMode.P || state.capabilities?.hasVariableAperture != true) {
        Choice(label = "Fixed aperture or AUTO mode", accent = accent) { vm.panel() }
    } else {
        if (state.mode == CameraMode.S) {
            Choice(label = "Auto aperture", selected = state.autoStop, accent = accent) {
                vm.applyTools(state.copy(autoStop = true, recipe = null))
            }
        }
        state.capabilities.availableApertures.forEachIndexed { i, n ->
            val selected = !state.autoStop && state.stop == i
            Choice(label = "f/$n", selected = selected, accent = accent) {
                vm.applyTools(state.copy(stop = i, autoStop = false, recipe = null))
            }
        }
    }
}

@Composable
internal fun Choice(
    label: String,
    trailing: String? = null,
    selected: Boolean = false,
    accent: Color = FrmlnColors.AccentOrange,
    action: () -> Unit,
) {
    HorizontalHairline()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(if (selected) accent.copy(alpha = 0.08f) else Color.Transparent)
                .clickable(onClick = action)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            if (selected) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accent))
            }
            Text(
                text = label,
                fontFamily = SansFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 14.sp,
                color = if (selected) FrmlnColors.TextPrimary else FrmlnColors.TextPrimary.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Text(
                text = trailing,
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        color = if (selected) accent else FrmlnColors.TextSecondary,
                    ),
                maxLines = 1,
            )
        }
    }
}

private fun CameraViewModel.activate(name: String) {
    val s = uiState.value
    when (name) {
        "GRID" -> applyTools(s.copy(gridEnabled = !s.gridEnabled, recipe = null))
        "PEAK", "ZEBRA", "HISTO" -> {
            val tool = Tool.valueOf(name)
            applyTools(s.copy(assists = if (tool in s.assists) s.assists - tool else s.assists + tool, recipe = null))
        }
        "ROLL" -> panel("ROLL")
        else -> panel(name)
    }
}

private fun Tool.description() =
    when (this) {
        Tool.WB -> "White balance"
        Tool.GRID -> "Rule of thirds"
        Tool.PRESET -> "Shooting presets"
        Tool.AP -> "Aperture"
        Tool.HISTO -> "Brightness histogram"
        Tool.PEAK -> "Focus peaking (manual focus)"
        Tool.ZEBRA -> "Highlight stripes"
    }

private fun CameraUiState.caption(
    name: String,
    active: Boolean,
    toolsActiveCount: Int,
) = when (name) {
    "ROLL" -> if (rollCount > 0) rollCount.toString() else "GALLERY"
    "TOOLS" -> if (toolsActiveCount > 0) "$toolsActiveCount ON" else "MENU"
    "WB" -> WB_SHORT[wb]
    "PRESET" -> recipe?.name ?: "CUST"
    "AP" -> if (autoStop) "AUTO" else "MAN"
    "PEAK" ->
        if (focus < 0) {
            "MF"
        } else if (active) {
            "ON"
        } else {
            "OFF"
        }
    else -> if (active) "ON" else "OFF"
}

private val WB_LABELS =
    listOf(
        "Auto",
        "Tungsten",
        "Fluorescent",
        "Warm fluorescent",
        "Daylight",
        "Cloudy",
        "Twilight",
        "Shade",
    )

private val WB_SHORT = listOf("", "AUTO", "TUNG", "FLUO", "WARM", "SUN", "CLD", "TWIL", "SHAD")
