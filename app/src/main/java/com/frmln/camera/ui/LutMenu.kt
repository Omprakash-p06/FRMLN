package com.frmln.camera.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

@Composable
@Suppress("MagicNumber")
internal fun LutMenu(
    vm: CameraViewModel,
    s: CameraUiState,
) {
    val resolver = LocalContext.current.contentResolver
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                vm.changeCube {
                    val name =
                        resolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
                            if (it.moveToFirst())it.getString(0) else null
                        }
                    checkNotNull(
                        resolver.openInputStream(uri),
                    ).use { save(it, name?.substringBeforeLast('.') ?: "User LUT") }
                }
            }
        }
    var deleting by remember { mutableStateOf("") }
    Choice("Import .cube") { picker.launch(arrayOf("*/*")) }
    if (vm.lutMessage.isNotBlank())Text(vm.lutMessage, color = Color(0xffff9500))
    Choice("Base only") { vm.changeCube { "" } }
    vm.lutTitles.forEach { (id, name) ->
        Row {
            TextButton(onClick = { vm.changeCube { id } }) { Text(if (s.lutId == id)"* $name" else name) }
            TextButton(onClick = { deleting = id }) { Text("Delete") }
        }
        if (deleting == id) {
            Choice("Confirm removal") {
                deleting = ""
                vm.changeCube {
                    delete(id)
                    if (id == s.lutId)"" else s.lutId
                }
            }
            Choice("Cancel") { deleting = "" }
        }
    }
    if (s.cube != null) {
        Text("Intensity / " + s.mix + "%", color = Color.White)
        Slider(
            value = s.mix.toFloat(),
            valueRange = 0f..100f,
            steps = 99,
            onValueChange = { vm.mix(it.roundToInt()) },
        )
    }
}
