package com.frmln.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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

private const val VIEWPORT_ASPECT_RATIO = 3f / 4f
private const val BRACKET_LENGTH_DP = 18f
private const val BRACKET_STROKE_DP = 2f
private const val LOGO_SIZE_DP = 44f
private const val STATUS_BANNER_ALPHA = 0.16f
private const val VIEWFINDER_PADDING_DP = 12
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
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(FrmlnColors.Chassis)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = FrmlnDimens.ScreenHorizontalPadding),
    ) {
        TelemetryBar(state = state, bins = actions.vm.bins)

        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = FrmlnDimens.Gutter),
            contentAlignment = Alignment.Center,
        ) {
            ViewfinderScaffold(
                vm = actions.vm,
                state = state,
                onRequestPermission = actions.onRequestPermission,
                onOpenSettings = actions.onOpenSettings,
                onDismissPermission = actions.onDismissPermission,
            )
        }

        SeamPillStrip(state = state, actions = actions)

        Spacer(modifier = Modifier.height(FrmlnDimens.Gutter))

        ControlDeck(state = state, actions = actions)

        Spacer(modifier = Modifier.height(FrmlnDimens.Gutter))
    }
}

@Composable
private fun TelemetryBar(
    state: CameraUiState,
    bins: IntArray,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FrmlnDimens.TelemetryBarHeight)
                .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = state.capabilities?.focalLengthLabel ?: "24mm",
            style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextPrimary),
        )
        Histogram(bins)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = state.ratio.label,
                style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextPrimary),
            )
            C2paBadgeChip(status = state.c2paStatus)
        }
    }
}

@Composable
private fun Histogram(bins: IntArray) {
    Canvas(
        modifier =
            Modifier
                .width(68.dp)
                .height(16.dp),
    ) {
        val barWidth = size.width / (bins.size.toFloat())
        val peak = bins.max().coerceAtLeast(1)
        bins.forEachIndexed { index, count ->
            val fraction = count.toFloat() / peak
            val barHeight = size.height * fraction
            drawRect(
                color = FrmlnColors.TextMuted,
                topLeft = Offset(x = index * barWidth, y = size.height - barHeight),
                size = Size(width = barWidth, height = barHeight),
            )
        }
    }
}

@Composable
private fun C2paBadgeChip(status: C2paBadgeStatus) {
    val dotColor =
        when (status) {
            C2paBadgeStatus.VERIFIED -> FrmlnColors.AccentSignal
            C2paBadgeStatus.STRONGBOX_LOCAL,
            C2paBadgeStatus.KEYSTORE_LOCAL,
            -> FrmlnColors.AccentAmber
            C2paBadgeStatus.UNSIGNED -> FrmlnColors.TextMuted
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = "C2PA", style = FrmlnTextStyles.Telemetry)
        Box(
            modifier =
                Modifier
                    .size(FrmlnDimens.StatusDotSize)
                    .clip(CircleShape)
                    .background(dotColor),
        )
    }
}

@Composable
private fun ViewfinderScaffold(
    vm: CameraViewModel,
    state: CameraUiState,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissPermission: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(VIEWPORT_ASPECT_RATIO)
                .clip(RoundedCornerShape(FrmlnDimens.ModuleCornerRadius))
                .background(Color.Black)
                .border(
                    width = FrmlnDimens.BevelStroke,
                    color = FrmlnColors.ModuleBevel,
                    shape = RoundedCornerShape(FrmlnDimens.ModuleCornerRadius),
                ),
        contentAlignment = Alignment.Center,
    ) {
        FramelineBrackets(modifier = Modifier.fillMaxSize().padding(VIEWFINDER_PADDING_DP.dp))

        when (val permission = state.permissionState) {
            is PermissionState.Denied ->
                PermissionGateContent(
                    permanentlyDenied = permission.permanentlyDenied,
                    onRequestPermission = onRequestPermission,
                    onOpenSettings = onOpenSettings,
                    onDismissPermission = onDismissPermission,
                )
            else ->
                if (vm.resumed && state.capabilities?.largestRawSize != null) {
                    LiveFinder(state, vm)
                } else {
                    ViewfinderCenterMark(state = state)
                }
        }

        val bannerMessage = state.rawUnsupportedMessage
        if (bannerMessage != null && state.permissionState == PermissionState.Granted) {
            DiagnosticBanner(
                message = bannerMessage.ifBlank { stringResource(R.string.raw_unsupported_banner) },
                color = FrmlnColors.ErrorRed,
                modifier = Modifier.align(Alignment.TopCenter).padding(10.dp),
            )
        } else if (state.gpuState is GpuState.Unavailable) {
            DiagnosticBanner(
                message = stringResource(R.string.gpu_unavailable_chip),
                color = FrmlnColors.AccentAmber,
                modifier = Modifier.align(Alignment.TopCenter).padding(10.dp),
            )
        }
    }
}

@Composable
private fun ViewfinderCenterMark(state: CameraUiState) {
    val gpuLabel =
        when (val gpu = state.gpuState) {
            GpuState.Unknown, GpuState.Testing -> "GPU INIT"
            is GpuState.Ready -> "GPU GATE READY · ${gpu.selfTestElapsedMs}ms"
            is GpuState.Unavailable -> "GPU UNAVAILABLE · RAW ONLY"
        }
    Column(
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
        state.capabilities?.largestRawSize?.let { (w, h) ->
            Text(
                text = "RAW_SENSOR ${w}x$h · AP ${state.capabilities.primaryAperture ?: "--"}",
                style = FrmlnTextStyles.Telemetry,
            )
        }
    }
}

@Composable
private fun PermissionGateContent(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissPermission: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(24.dp),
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
                .clip(RoundedCornerShape(6.dp))
                .background(color.copy(alpha = STATUS_BANNER_ALPHA))
                .border(FrmlnDimens.BevelStroke, color, RoundedCornerShape(6.dp))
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

@Composable
private fun FramelineBrackets(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val len = BRACKET_LENGTH_DP.dp.toPx()
        val stroke = BRACKET_STROKE_DP.dp.toPx()
        val color = FrmlnColors.TextPrimary

        drawLine(color, Offset(0f, 0f), Offset(len, 0f), stroke)
        drawLine(color, Offset(0f, 0f), Offset(0f, len), stroke)
        drawLine(color, Offset(size.width - len, 0f), Offset(size.width, 0f), stroke)
        drawLine(color, Offset(size.width, 0f), Offset(size.width, len), stroke)
        drawLine(color, Offset(0f, size.height), Offset(len, size.height), stroke)
        drawLine(color, Offset(0f, size.height - len), Offset(0f, size.height), stroke)
        drawLine(color, Offset(size.width - len, size.height), Offset(size.width, size.height), stroke)
        drawLine(color, Offset(size.width, size.height - len), Offset(size.width, size.height), stroke)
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
