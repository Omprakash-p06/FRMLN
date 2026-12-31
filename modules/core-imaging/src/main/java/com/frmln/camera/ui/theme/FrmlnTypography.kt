package com.frmln.camera.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.frmln.imaging.R

val MonoFamily =
    FontFamily(
        Font(resId = R.font.ibm_plex_mono_regular, weight = FontWeight.Normal),
        Font(resId = R.font.ibm_plex_mono_medium, weight = FontWeight.Medium),
        Font(resId = R.font.ibm_plex_mono_semibold, weight = FontWeight.SemiBold),
    )

val SansFamily =
    FontFamily(
        Font(resId = R.font.inter_medium, weight = FontWeight.Medium),
        Font(resId = R.font.inter_semibold, weight = FontWeight.SemiBold),
    )

const val TABULAR_NUMERALS = "tnum"

object FrmlnTextStyles {
    val HeroValue =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            lineHeight = 26.sp,
            letterSpacing = (-0.02).em,
            fontFeatureSettings = TABULAR_NUMERALS,
            color = FrmlnColors.TextPrimary,
        )

    val TileValue =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            letterSpacing = (-0.015).em,
            fontFeatureSettings = TABULAR_NUMERALS,
            color = FrmlnColors.TextPrimary,
        )

    val DrumValue =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            letterSpacing = (-0.015).em,
            fontFeatureSettings = TABULAR_NUMERALS,
            color = FrmlnColors.TextPrimary,
        )

    val PillLabel =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            letterSpacing = 0.04.em,
            fontFeatureSettings = TABULAR_NUMERALS,
            color = FrmlnColors.TextPrimary,
        )

    val MicroLabel =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            letterSpacing = 0.08.em,
            color = FrmlnColors.TextSecondary,
        )

    val Telemetry =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            letterSpacing = 0.04.em,
            fontFeatureSettings = TABULAR_NUMERALS,
            color = FrmlnColors.TextSecondary,
        )

    val BodyLarge =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.04.em,
            fontFeatureSettings = TABULAR_NUMERALS,
            color = FrmlnColors.TextSecondary,
        )

    val Wordmark =
        TextStyle(
            fontFamily = SansFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.22.em,
            color = FrmlnColors.TextPrimary,
        )
}

val FrmlnTypography =
    Typography(
        titleLarge = FrmlnTextStyles.HeroValue,
        titleMedium = FrmlnTextStyles.TileValue,
        labelLarge = FrmlnTextStyles.PillLabel,
        labelSmall = FrmlnTextStyles.MicroLabel,
        bodyLarge = FrmlnTextStyles.BodyLarge,
        bodySmall = FrmlnTextStyles.Telemetry,
    )
