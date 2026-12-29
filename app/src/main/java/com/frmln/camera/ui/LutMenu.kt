@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.SansFamily
import com.frmln.camera.ui.theme.TABULAR_NUMERALS
import kotlin.math.roundToInt

@Composable
internal fun LutMenu(
    vm: CameraViewModel,
    s: CameraUiState,
    accent: Color = Color(s.accentTheme.colorArgb),
) {
    val resolver = LocalContext.current.contentResolver
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                vm.changeCube {
                    val name =
                        resolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    checkNotNull(
                        resolver.openInputStream(uri),
                    ).use { save(it, name?.substringBeforeLast('.') ?: "User LUT") }
                }
            }
        }
    var deleting by remember { mutableStateOf("") }
    Choice(label = "Import .cube file", trailing = "+", accent = accent) { picker.launch(arrayOf("*/*")) }
    if (vm.lutMessage.isNotBlank()) {
        Text(
            text = vm.lutMessage,
            style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.AccentAmber),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    Choice(label = "Base look only", selected = s.lutId.isEmpty(), accent = accent) { vm.changeCube { "" } }
    vm.lutTitles.forEach { (id, name) ->
        LutEntryRow(
            name = name,
            selected = s.lutId == id,
            accent = accent,
            onSelect = { vm.changeCube { id } },
            onRequestDelete = { deleting = id },
        )
        if (deleting == id) {
            Choice(label = "Confirm remove \"$name\"", accent = FrmlnColors.ErrorRed) {
                deleting = ""
                vm.changeCube {
                    delete(id)
                    if (id == s.lutId) "" else s.lutId
                }
            }
            Choice(label = "Cancel", accent = accent) { deleting = "" }
        }
    }
    if (s.cube != null) {
        LutIntensityControl(mix = s.mix, accent = accent, onMixChange = vm::mix)
    }
}

@Composable
private fun LutEntryRow(
    name: String,
    selected: Boolean,
    accent: Color,
    onSelect: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    HorizontalHairline()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(if (selected) accent.copy(alpha = 0.08f) else Color.Transparent)
                .clickable(onClick = onSelect)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selected) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accent))
        }
        Text(
            text = name,
            fontFamily = SansFamily,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 14.sp,
            color = FrmlnColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "REMOVE",
            style = FrmlnTextStyles.MicroLabel.copy(fontSize = 9.sp, color = FrmlnColors.TextSecondary),
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(FrmlnColors.ModuleSurface)
                    .border(FrmlnDimens.HairlineStroke, FrmlnColors.GridLine, RoundedCornerShape(4.dp))
                    .clickable(onClick = onRequestDelete)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun LutIntensityControl(
    mix: Int,
    accent: Color,
    onMixChange: (Int) -> Unit,
) {
    HorizontalHairline()
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(FrmlnColors.DeepBlack)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "INTENSITY",
                style = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextSecondary),
            )
            Text(
                text = "$mix%",
                style =
                    FrmlnTextStyles.Telemetry.copy(
                        fontFamily = SansFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        fontFeatureSettings = TABULAR_NUMERALS,
                        color = accent,
                    ),
            )
        }
        Slider(
            value = mix.toFloat(),
            valueRange = 0f..100f,
            onValueChange = { onMixChange(it.roundToInt()) },
            colors =
                SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = FrmlnColors.GridLine,
                ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
