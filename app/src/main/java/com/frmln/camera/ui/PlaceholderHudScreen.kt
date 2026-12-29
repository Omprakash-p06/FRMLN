@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.frmln.camera.R
import com.frmln.camera.gpu.GpuState
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnDimens
import com.frmln.camera.ui.theme.FrmlnTextStyles

private const val LOGO_SIZE_DP = 48f
private const val STATUS_BANNER_ALPHA = 0.22f
private const val MARK_SPACING_DP = 10
private const val LOGO_BRACKET_START = 0.18f
private const val LOGO_BRACKET_END = 0.44f
private const val LOGO_BRACKET_OPPOSITE_START = 0.56f
private const val LOGO_BRACKET_OPPOSITE_END = 0.82f
private const val LOGO_BRACKET_THICKNESS = 0.11f
private const val LOGO_DOT_RADIUS = 0.135f
private const val HALF = 0.5f

data class HudActions(
    val vm: CameraViewModel,
    val onRequestPermission: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onDismissPermission: () -> Unit,
    val onCycleLook: () -> Unit,
    val onStepRatio: () -> Unit,
    val onToggleCaptureFormat: () -> Unit,
    val onCycleMode: () -> Unit,
    val onToggleGrid: () -> Unit,
    val onShutterPressed: () -> Unit,
)

@Composable
fun PlaceholderHudScreen(
    state: CameraUiState,
    actions: HudActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(FrmlnColors.DeepBlack)
                .navigationBarsPadding(),
    ) {
        // Compute one uniform modular block height so 2:3 live preview sits flush against the 4-row deck.
        val unitWidth = maxWidth / DECK_TOTAL_UNITS
        val twoThreeHeight = maxWidth * FramelineRatio.THREE_TWO.portraitHeightRatio
        val deckUnitHeight =
            ((maxHeight - twoThreeHeight) / DECK_TOTAL_ROWS)
                .coerceIn(unitWidth * UNIT_CELL_MIN_HEIGHT_RATIO, unitWidth * UNIT_CELL_MAX_HEIGHT_RATIO)

        Column(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(FrmlnColors.DeepBlack),
            ) {
                val bounds =
                    CurtainBounds(
                        widthPx = constraints.maxWidth.toFloat(),
                        maxHeightPx = constraints.maxHeight.toFloat(),
                    )
                ViewfinderStage(
                    state = state,
                    actions = actions,
                    bounds = bounds,
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = state.settingsOpen,
                    enter =
                        fadeIn(tween(160, easing = LinearOutSlowInEasing)) +
                            slideInVertically(tween(160, easing = LinearOutSlowInEasing)) { -it / 4 },
                    exit =
                        fadeOut(tween(130, easing = FastOutLinearInEasing)) +
                            slideOutVertically(tween(130, easing = FastOutLinearInEasing)) { -it / 4 },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    SettingsCurtainSheet(
                        state = state,
                        vm = actions.vm,
                        onDismiss = { actions.vm.setSettingsOpen(false) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            ControlDeck(
                state = state,
                actions = actions,
                unitHeight = deckUnitHeight,
                dimmed = state.settingsOpen,
            )
        }
        InstrumentOverlays(state = state, vm = actions.vm)
    }
}

@Composable
private fun ViewfinderStage(
    state: CameraUiState,
    actions: HudActions,
    bounds: CurtainBounds,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when (val permission = state.permissionState) {
            is PermissionState.Denied ->
                PermissionGateContent(
                    permanentlyDenied = permission.permanentlyDenied,
                    onRequestPermission = actions.onRequestPermission,
                    onOpenSettings = actions.onOpenSettings,
                    onDismissPermission = actions.onDismissPermission,
                    modifier = Modifier.align(Alignment.Center),
                )
            else ->
                if (actions.vm.resumed && state.capabilities?.largestRawSize != null) {
                    LiveFinder(
                        state = state,
                        vm = actions.vm,
                        bounds = bounds,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                } else {
                    ViewfinderCenterMark(state = state, modifier = Modifier.align(Alignment.Center))
                }
        }

        val bannerMessage = state.rawUnsupportedMessage
        if (bannerMessage != null && state.permissionState == PermissionState.Granted) {
            DiagnosticBanner(
                message = bannerMessage.ifBlank { stringResource(R.string.raw_unsupported_banner) },
                color = FrmlnColors.ErrorRed,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 40.dp),
            )
        } else if (state.gpuState is GpuState.Unavailable) {
            val detail = state.gpuState.reason.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            DiagnosticBanner(
                message = stringResource(R.string.gpu_unavailable_chip) + detail,
                color = FrmlnColors.AccentAmber,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 40.dp),
            )
        }
    }
}

@Composable
private fun ViewfinderCenterMark(
    state: CameraUiState,
    modifier: Modifier = Modifier,
) {
    val gpuLabel =
        when (val gpu = state.gpuState) {
            GpuState.Unknown, GpuState.Testing -> "GPU INIT"
            is GpuState.Ready -> "GPU GATE READY · ${gpu.selfTestElapsedMs}ms"
            is GpuState.Unavailable -> "GPU UNAVAILABLE · RAW ONLY"
        }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MARK_SPACING_DP.dp),
    ) {
        FrmlnEmblem(modifier = Modifier.size(LOGO_SIZE_DP.dp))
        Text(text = "FRMLN", style = FrmlnTextStyles.Wordmark)
        Text(
            text = if (state.isRawOnly) "RAW-ONLY · GPU SKIP" else gpuLabel,
            style =
                FrmlnTextStyles.Telemetry.copy(
                    color = if (state.willSkipGpuGrade) FrmlnColors.AccentAmber else FrmlnColors.TextSecondary,
                ),
        )
    }
}

@Composable
private fun PermissionGateContent(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FrmlnEmblem(modifier = Modifier.size(LOGO_SIZE_DP.dp))
        Text(
            text = stringResource(R.string.permission_rationale),
            style = FrmlnTextStyles.PillLabel.copy(color = FrmlnColors.TextPrimary),
        )
        Button(
            onClick = if (permanentlyDenied) onOpenSettings else onRequestPermission,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = FrmlnColors.AccentOrange,
                    contentColor = FrmlnColors.TextPrimary,
                ),
            shape = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius),
        ) {
            Text(
                text =
                    stringResource(
                        if (permanentlyDenied) R.string.permission_open_settings else R.string.permission_grant,
                    ),
                style = FrmlnTextStyles.PillLabel,
            )
        }
        TextButton(onClick = onDismissPermission) {
            Text(text = stringResource(R.string.permission_not_now), style = FrmlnTextStyles.MicroLabel)
        }
    }
}

@Composable
private fun DiagnosticBanner(
    message: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(4.dp))
                .background(color.copy(alpha = STATUS_BANNER_ALPHA))
                .border(FrmlnDimens.BevelStroke, color, RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(
            text = message,
            style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Compact 3-primitive FRMLN emblem: opposite Bone White corner brackets + centered International Orange dot.
 */
@Composable
fun FrmlnEmblem(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val t = w * LOGO_BRACKET_THICKNESS
        val s1 = w * LOGO_BRACKET_START
        val e1 = w * LOGO_BRACKET_END
        val s2 = w * LOGO_BRACKET_OPPOSITE_START
        val e2 = w * LOGO_BRACKET_OPPOSITE_END

        drawRect(FrmlnColors.TextPrimary, Offset(s1, s1), Size(e1 - s1, t))
        drawRect(FrmlnColors.TextPrimary, Offset(s1, s1), Size(t, e1 - s1))
        drawRect(FrmlnColors.TextPrimary, Offset(s2, e2 - t), Size(e2 - s2, t))
        drawRect(FrmlnColors.TextPrimary, Offset(e2 - t, s2), Size(t, e2 - s2))
        drawCircle(
            color = FrmlnColors.AccentOrange,
            radius = w * LOGO_DOT_RADIUS,
            center = Offset(w * HALF, h * HALF),
        )
    }
}
