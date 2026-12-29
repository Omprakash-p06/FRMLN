package com.frmln.camera.ui

import androidx.compose.runtime.Composable

@Composable
internal fun GeoRow(
    vm: CameraViewModel,
    state: CameraUiState,
) {
    val launcher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
            vm::geo,
        )
    Choice(if (state.geo)"Location / Approximate" else "Location / Off") {
        if (state.geo)vm.geo(false) else launcher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}
