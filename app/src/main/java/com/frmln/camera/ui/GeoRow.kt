package com.frmln.camera.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.frmln.camera.R

@Composable
internal fun GeoRow(
    enabled: Boolean,
    permitted: Boolean,
    change: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            change(true)
        }
    val label =
        when {
            !enabled -> R.string.location_off
            permitted -> R.string.location_on
            else -> R.string.location_paused
        }
    Choice(stringResource(label)) {
        when {
            enabled -> change(false)
            permitted -> change(true)
            else ->
                launcher.launch(
                    arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
                )
        }
    }
    if (enabled && !permitted) {
        Choice(stringResource(R.string.allow_location)) {
            val uri = "package:${context.packageName}".toUri()
            val action = android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            context.startActivity(android.content.Intent(action, uri))
        }
    }
}
