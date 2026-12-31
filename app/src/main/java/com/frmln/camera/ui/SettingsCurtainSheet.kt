@file:Suppress("MagicNumber", "TooManyFunctions")

package com.frmln.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frmln.camera.BuildConfig
import com.frmln.camera.R
import com.frmln.camera.audio.HapticFeedbackController
import com.frmln.camera.gpu.GpuState
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.SansFamily
import com.frmln.camera.ui.theme.TABULAR_NUMERALS

/**
 * Full-width hairline-bordered FRMLN settings sheet revealed by pulling the viewfinder curtain up.
 */
@Composable
internal fun SettingsCurtainSheet(
    state: CameraUiState,
    vm: CameraViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = Color(state.accentTheme.colorArgb)
    var editingDeviceName by remember { mutableStateOf(false) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(FrmlnColors.DeepBlack)
                .statusBarsPadding()
                .displayCutoutPadding(),
    ) {
        KeepShootingHandle(onDismiss = onDismiss)
        HorizontalHairline()
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
        ) {
            DeviceNameSection(
                label = state.copyrightLabel.ifBlank { "FRMLN CAMERA" },
                onClick = { editingDeviceName = true },
            )
            HorizontalHairline()
            FormatSection(selected = state.captureFormat, accent = accent, onSelect = vm::setCaptureFormat)
            HorizontalHairline()
            if (state.captureFormat == CaptureFormat.RAW_JPG) {
                LookSectionRow(state.look, accent, vm::setLook)
                HorizontalHairline()
                NoiseRow(state.noiseReduction.ordinal, accent, vm::setNoiseReduction)
            }
            GeoRow(state.geo, state.precisePermission, vm::geo)
            SoundRow()
            ScheduleRow()
            AdvancedControls(
                state,
                onLut = { vm.panel("LUT") },
                onVolume = vm::setVolumeUpFunction,
                onAccent = vm::setAccentTheme,
                onRetest = vm::retestGpu,
            )
            AppDetails(accent)
        }
    }

    if (editingDeviceName) {
        DeviceNameEditDialog(
            initial = state.copyrightLabel,
            accent = accent,
            onSave = {
                vm.setCopyrightLabel(it)
                editingDeviceName = false
            },
            onDismiss = { editingDeviceName = false },
        )
    }
}

@Composable
private fun KeepShootingHandle(onDismiss: () -> Unit) {
    val view = LocalView.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable {
                    HapticFeedbackController.moduleClick(view)
                    onDismiss()
                }
                .pointerInput(onDismiss) {
                    var drag = 0f
                    detectVerticalDragGestures(
                        onDragStart = { drag = 0f },
                        onDragEnd = {
                            if (drag > 42.dp.toPx()) {
                                HapticFeedbackController.moduleClick(view)
                                onDismiss()
                            }
                        },
                    ) { _, dragAmount ->
                        drag += dragAmount
                    }
                }
                .padding(top = 24.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "KEEP  ↓",
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            letterSpacing = 1.4.sp,
            color = FrmlnColors.TextPrimary,
        )
        Text(
            text = "SHOOTING",
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            letterSpacing = 1.4.sp,
            color = FrmlnColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier =
                Modifier
                    .width(72.dp)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(FrmlnColors.TextPrimary),
        )
    }
}

@Composable
private fun DeviceNameSection(
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text = "DEVICE NAME", style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextSecondary))
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = label,
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            letterSpacing = 0.6.sp,
            color = FrmlnColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun DeveloperCreditFooter(accent: Color) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "FRMLN",
                fontFamily = SansFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                letterSpacing = 1.6.sp,
                color = accent,
            )
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        fontFeatureSettings = TABULAR_NUMERALS,
                        color = FrmlnColors.TextSecondary,
                    ),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "BY",
                style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = FrmlnColors.TextMuted),
            )
            Text(
                text = "OMPRAKASH PANDA",
                fontFamily = SansFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                letterSpacing = 1.1.sp,
                color = FrmlnColors.TextPrimary,
            )
        }
    }
}

@Composable
private fun FormatSection(
    selected: CaptureFormat,
    accent: Color,
    onSelect: (CaptureFormat) -> Unit,
) {
    val view = LocalView.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text = "FORMAT", style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextSecondary))
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            FormatOption(
                title = "FRMLN",
                subtitle = "DNG + JPG",
                isSelected = selected == CaptureFormat.RAW_JPG,
                accent = accent,
                onClick = {
                    HapticFeedbackController.moduleClick(view)
                    onSelect(CaptureFormat.RAW_JPG)
                },
            )
            FormatOption(
                title = "FRMLN",
                subtitle = "RAW ONLY",
                isSelected = selected == CaptureFormat.RAW_ONLY,
                accent = accent,
                onClick = {
                    HapticFeedbackController.moduleClick(view)
                    onSelect(CaptureFormat.RAW_ONLY)
                },
            )
        }
    }
}

@Composable
private fun FormatOption(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val textColor = if (isSelected) accent else FrmlnColors.TextPrimary
    Column(modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp)) {
        Text(
            text = title,
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            letterSpacing = 0.8.sp,
            color = textColor,
        )
        Text(
            text = subtitle,
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            color = textColor,
        )
    }
}

@Composable
private fun LookSectionRow(
    selected: LookId,
    accent: Color,
    onSelect: (LookId) -> Unit,
) {
    SettingsOptionRow(
        title = "JPG GRADE",
        options = LookId.entries.map { it.label },
        selectedIndex = LookId.entries.indexOf(selected),
        accent = accent,
        onSelectIndex = { idx -> onSelect(LookId.entries[idx]) },
    )
}

@Composable
private fun SettingsOptionRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    accent: Color,
    onSelectIndex: (Int) -> Unit,
) {
    val view = LocalView.current
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(text = title, style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextSecondary))
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { idx, label ->
                val isSelected = idx == selectedIndex
                Text(
                    text = label,
                    fontFamily = SansFamily,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 14.sp,
                    color = if (isSelected) accent else FrmlnColors.TextPrimary,
                    modifier =
                        Modifier
                            .clickable {
                                HapticFeedbackController.moduleClick(view)
                                onSelectIndex(idx)
                            }
                            .padding(vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun GpuRendererRow(
    gpu: GpuState,
    accent: Color,
    onRetest: () -> Unit,
) {
    val view = LocalView.current
    val detail =
        when (gpu) {
            GpuState.Unknown -> "INIT"
            GpuState.Testing -> "TESTING"
            is GpuState.Ready -> gpu.detail
            is GpuState.Unavailable -> "UNAVAILABLE"
        }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "GPU RENDERER",
                style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextSecondary),
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = detail,
                fontFamily = SansFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = FrmlnColors.TextPrimary,
            )
        }
        Text(
            text = "RETEST",
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            letterSpacing = 1.1.sp,
            color = accent,
            modifier =
                Modifier
                    .clickable {
                        HapticFeedbackController.moduleClick(view)
                        onRetest()
                    }
                    .padding(vertical = 6.dp),
        )
    }
}

@Composable
private fun AccentColorSection(
    selected: UiAccentTheme,
    onSelect: (UiAccentTheme) -> Unit,
) {
    val view = LocalView.current
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(text = "UI COLOUR", style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextSecondary))
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UiAccentTheme.entries.forEach { theme ->
                val isSelected = theme == selected
                val dotSize = if (isSelected) 26.dp else 15.dp
                val swatchColor = Color(theme.colorArgb)
                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .clickable {
                                HapticFeedbackController.moduleClick(view)
                                onSelect(theme)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(dotSize)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .let { base ->
                                    if (isSelected) {
                                        base.border(1.5.dp, FrmlnColors.TextPrimary, CircleShape)
                                    } else {
                                        base
                                    }
                                },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceNameEditDialog(
    initial: String,
    accent: Color,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FrmlnColors.ModuleSurface,
        title = { Text("Device Name", color = FrmlnColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(48) },
                singleLine = true,
                placeholder = { Text("Camera or device name", color = FrmlnColors.TextMuted) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) {
                Text("Save", color = accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = FrmlnColors.TextSecondary)
            }
        },
    )
}

@Composable
private fun AppDetails(accent: Color) {
    UpdateRow(accent)
    HorizontalHairline()
    DeveloperCreditFooter(accent = accent)
}

@Composable
private fun VolumeRow(
    selected: VolumeUpFunction,
    accent: Color,
    onSelect: (VolumeUpFunction) -> Unit,
) {
    SettingsOptionRow(
        title = stringResource(R.string.volume_action),
        options = VolumeUpFunction.entries.map { it.label },
        selectedIndex = VolumeUpFunction.entries.indexOf(selected),
        accent = accent,
        onSelectIndex = { idx -> onSelect(VolumeUpFunction.entries[idx]) },
    )
}

@Composable
private fun NoiseRow(
    selected: Int,
    accent: Color,
    onSelect: (Int) -> Unit,
) {
    SettingsOptionRow(
        title = stringResource(R.string.noise_title),
        options = stringArrayResource(R.array.noise_levels).toList(),
        selectedIndex = selected,
        accent = accent,
        onSelectIndex = onSelect,
    )
}

@Composable
private fun AdvancedControls(
    state: CameraUiState,
    onLut: () -> Unit,
    onVolume: (VolumeUpFunction) -> Unit,
    onAccent: (UiAccentTheme) -> Unit,
    onRetest: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val accent = Color(state.accentTheme.colorArgb)
    Choice(
        stringResource(R.string.more_controls),
        trailing = stringResource(if (expanded) R.string.controls_hide else R.string.controls_show),
    ) { expanded = !expanded }
    if (expanded) {
        if (state.captureFormat == CaptureFormat.RAW_JPG) {
            Choice("User LUT", action = onLut)
        }
        HorizontalHairline()
        VolumeRow(state.volumeUpFunction, accent, onVolume)
        HorizontalHairline()
        AccentColorSection(selected = state.accentTheme, onSelect = onAccent)
        HorizontalHairline()
        GpuRendererRow(state.gpuState, accent, onRetest)
    }
}

@Composable
private fun SoundRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("audio", 0) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("effects", true)) }
    Choice("SOUND EFFECTS", if (enabled) "// YES" else "// NO") {
        enabled = !enabled
        prefs.edit().putBoolean("effects", enabled).apply()
    }
}

@Composable
private fun ScheduleRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var index by remember { mutableStateOf(com.frmln.camera.queue.DevelopQueueCoordinator.mode(context).ordinal) }
    Choice("DEVELOP", listOf("// INSTANT", "// SMART 4S", "// BATCH 15S")[index]) {
        index = (index + 1) % 3
        context.getSharedPreferences("develop", 0).edit().putInt("mode", index).apply()
    }
}
