package com.frmln.camera.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Machined modular rangefinder instrument design tokens (see docs/UI_SPEC.md).
 */
object FrmlnColors {
    val Chassis = Color(0xFF0D0E11)
    val DeepBlack = Color(0xFF07080A)
    val ModuleSurface = Color(0xFF14161B)
    val ModuleSurfaceActive = Color(0xFF1E2129)
    val ModuleBevel = Color(0xFF262930)
    val GridLine = Color(0xFF2A2E37)
    val TextPrimary = Color(0xFFF2F2F0)
    val TextSecondary = Color(0xFF8E95A2)
    val TextMuted = Color(0xFF4A505C)
    val TextGhost = Color(0xFF2D313A)
    val AccentOrange = Color(0xFFFF5A1F)
    val AccentAmber = Color(0xFFFF9500)
    val AccentSignal = Color(0xFF34C759)
    val ShutterRing = Color(0xFFE8E8E4)
    val ShutterCore = Color(0xFF1D1F25)
    val MatteOverlay = Color(0xA60D0E11)
    val ErrorRed = Color(0xFFE53935)
    val PeakingOverlay = Color(0xFFFF5A1F)
    val ZebraStripe = Color(0xFFF2F2F0)
}

object FrmlnDimens {
    val ScreenHorizontalPadding = 8.dp
    val ModuleCornerRadius = 8.dp
    val Gutter = 5.dp
    val BevelStroke = 1.dp
    val HairlineStroke = 1.dp
    val MinTouchTarget = 48.dp
    val TelemetryBarHeight = 36.dp
    val SeamPillStripHeight = 36.dp
    val UtilityRailHeight = 38.dp
    val DeckInset = 4.dp
    val DeckCornerRadius = 6.dp
    val DeckRowHeight = 64.dp
    val DeckActionRowHeight = 96.dp
    val StatusDotSize = 7.dp
    val ActiveDotSize = 5.dp
    val ShutterOuterSize = 62.dp
    val ShutterInnerSize = 48.dp
}

object FrmlnMotion {
    const val FRAMELINE_SPRING_DAMPING = 0.82f
    const val FRAMELINE_SPRING_STIFFNESS = 420f
    const val SHUTTER_PRESS_SCALE = 0.94f
    const val SHUTTER_PRESS_DURATION_MS = 65
    const val MODULE_STATE_DURATION_MS = 90
    const val SHEET_SPRING_DAMPING = 0.85f
    const val SHEET_SPRING_STIFFNESS = 380f
}
