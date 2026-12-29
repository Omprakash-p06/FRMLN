package com.frmln.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val FrmlnColorScheme =
    darkColorScheme(
        primary = FrmlnColors.AccentOrange,
        onPrimary = FrmlnColors.TextPrimary,
        secondary = FrmlnColors.TextSecondary,
        onSecondary = FrmlnColors.Chassis,
        tertiary = FrmlnColors.AccentAmber,
        background = FrmlnColors.Chassis,
        onBackground = FrmlnColors.TextPrimary,
        surface = FrmlnColors.ModuleSurface,
        onSurface = FrmlnColors.TextPrimary,
        surfaceVariant = FrmlnColors.ModuleSurfaceActive,
        onSurfaceVariant = FrmlnColors.TextSecondary,
        outline = FrmlnColors.ModuleBevel,
        error = FrmlnColors.ErrorRed,
        onError = FrmlnColors.TextPrimary,
    )

@Composable
fun FrmlnTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FrmlnColorScheme,
        typography = FrmlnTypography,
        content = content,
    )
}
