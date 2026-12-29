@file:Suppress("MagicNumber", "LongMethod", "CyclomaticComplexMethod")

package com.frmln.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ToolStrip(
    s: CameraUiState,
    vm: CameraViewModel,
) {
    val accent = Color(s.accentTheme.colorArgb)
    if (!s.settingsOpen)HorizontalHairline()
    if (!s.settingsOpen) {
        Row(Modifier.fillMaxWidth().height(FrmlnDimens.DeckRowHeight)) {
            listOf("ROLL", s.deck[0].name, s.deck[1].name, "TOOLS").forEachIndexed { i, name ->
                if (i > 0)VerticalHairline()
                val active = name == "GRID" && s.gridEnabled || s.assists.any { it.name == name }
                Column(
                    Modifier.weight(if (i == 1)2f else 1f).fillMaxHeight()
                        .background(if (active)accent.copy(alpha = 0.12f) else Color(0xff181a1f))
                        .combinedClickable(
                            onLongClick = { vm.panel(if (i in 1..2)"Slot $i" else "TOOLS") },
                            onClick = { vm.activate(name) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        name,
                        style = FrmlnTextStyles.MicroLabel,
                        color = if (active)accent else FrmlnColors.TextPrimary,
                    )
                    Text(
                        s.caption(name, active),
                        fontSize = 11.sp,
                        color = if (active)accent else FrmlnColors.TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
    if (s.panel == "ROLL") {
        FilmRoll(vm, s.rollCount)
    } else if (s.panel.isNotEmpty()) {
        Dialog(onDismissRequest = { vm.panel() }) {
            Column(Modifier.background(FrmlnColors.DeepBlack).verticalScroll(rememberScrollState())) {
                Text(s.panel, Modifier.padding(16.dp), color = accent)
                when (s.panel) {
                    "LUT" -> LutMenu(vm, s)
                    "TOOLS" -> {
                        Text(
                            "Hold either middle tile to change it.",
                            Modifier.padding(16.dp),
                            color = FrmlnColors.TextSecondary,
                        )
                        Choice("Shooting presets   /   " + (s.recipe?.title ?: "Custom")) { vm.activate("PRESET") }
                        Choice("Color filters   /   Import .cube") { vm.panel("LUT") }
                        Tool.entries.filter {
                            it !in s.deck && it != Tool.PRESET &&
                                (it != Tool.AP || s.capabilities?.hasVariableAperture == true)
                        }
                            .forEach { tool ->
                                val enabled = tool in s.assists || (tool == Tool.GRID && s.gridEnabled)
                                Choice(tool.description() + if (enabled)"   /   On" else "") { vm.activate(tool.name) }
                            }
                        Choice("Reset deck") { vm.applyTools(s.copy(deck = listOf(Tool.WB, Tool.GRID))) }
                    }
                    "PRESET" ->
                        Recipe.entries
                            .filter { it.time == 0L || s.capabilities?.supportsManualSensor == true }
                            .forEach {
                                    r ->
                                Choice(r.title) { vm.applyTools(r.applyTo(s)) }
                            }
                    "AP" -> {
                        if (s.mode == CameraMode.P || s.capabilities?.hasVariableAperture != true) {
                            Choice("Fixed aperture or AUTO mode") { vm.panel() }
                        } else {
                            if (s.mode == CameraMode.S) {
                                Choice(
                                    "AUTO",
                                ) { vm.applyTools(s.copy(autoStop = true, recipe = null)) }
                            }
                            s.capabilities.availableApertures.forEachIndexed {
                                    i,
                                    n,
                                ->
                                Choice("f/$n") { vm.applyTools(s.copy(stop = i, autoStop = false, recipe = null)) }
                            }
                        }
                    }
                    "WB" ->
                        listOf(
                            "Auto",
                            "Tungsten",
                            "Fluorescent",
                            "Warm fluorescent",
                            "Daylight",
                            "Cloudy",
                            "Twilight",
                            "Shade",
                        ).forEachIndexed {
                                i,
                                label,
                            ->
                            Choice(if (i + 1 == s.wb)"* $label" else label) { vm.applyTools(s.copy(wb = i + 1)) }
                        }
                    else ->
                        Tool.entries.forEach {
                                t ->
                            Choice(
                                t.description(),
                            ) { vm.applyTools(s.copy(deck = s.deck.swapSlot(s.panel.last().digitToInt() - 1, t))) }
                        }
                }
                Choice("Close") { vm.panel() }
            }
        }
    }
}

@Composable
internal fun Choice(
    label: String,
    action: () -> Unit,
) {
    HorizontalHairline()
    Text(label, Modifier.fillMaxWidth().clickable(onClick = action).padding(16.dp), color = FrmlnColors.TextPrimary)
}

private fun CameraViewModel.activate(name: String) {
    val s = uiState.value
    when (name) {
        "GRID" -> applyTools(s.copy(gridEnabled = !s.gridEnabled, recipe = null))
        "PEAK", "ZEBRA", "HISTO" -> {
            val tool = Tool.valueOf(name)
            applyTools(s.copy(assists = if (tool in s.assists)s.assists - tool else s.assists + tool, recipe = null))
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
) = when (name) {
    "ROLL" -> "Photos"
    "TOOLS" -> "Adjust"
    "WB" -> listOf("", "Auto", "Tungsten", "Fluorescent", "Warm", "Sun", "Cloud", "Twilight", "Shade")[wb]
    "PRESET" -> recipe?.name ?: "Custom"
    "AP" -> if (autoStop)"Auto" else "Manual"
    "PEAK" ->
        if (focus < 0) {
            "MF only"
        } else if (active) {
            "On"
        } else {
            "Off"
        }
    else -> if (active)"On" else "Off"
}
