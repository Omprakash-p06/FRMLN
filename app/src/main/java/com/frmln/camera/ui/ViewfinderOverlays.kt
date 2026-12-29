@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.MonoFamily

@Composable
internal fun ViewfinderGuidesCanvas(
    ratio: FramelineRatio,
    gridEnabled: Boolean,
    focusPoint: Offset?,
    accent: Color,
    flashAlpha: Float,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val sideMatte = CurtainLayoutMath.horizontalMatteWidthPx(ratio, size.width, size.height)
        if (sideMatte > 0f) {
            drawRect(FrmlnColors.DeepBlack, Offset.Zero, Size(sideMatte, size.height))
            drawRect(FrmlnColors.DeepBlack, Offset(size.width - sideMatte, 0f), Size(sideMatte, size.height))
        }

        val frameLeft = sideMatte
        val frameWidth = size.width - sideMatte * 2f
        if (gridEnabled) {
            val gridColor = FrmlnColors.TextPrimary.copy(alpha = 0.34f)
            val stroke = 0.75.dp.toPx()
            for (i in 1..2) {
                val x = frameLeft + frameWidth * i / 3f
                val y = size.height * i / 3f
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), stroke)
                drawLine(gridColor, Offset(frameLeft, y), Offset(frameLeft + frameWidth, y), stroke)
            }
        }

        focusPoint?.let { p ->
            val half = 22.dp.toPx()
            val arm = 10.dp.toPx()
            val sw = 2.dp.toPx()
            drawLine(accent, Offset(p.x - half, p.y - half), Offset(p.x - half + arm, p.y - half), sw)
            drawLine(accent, Offset(p.x - half, p.y - half), Offset(p.x - half, p.y - half + arm), sw)
            drawLine(accent, Offset(p.x + half, p.y + half), Offset(p.x + half - arm, p.y + half), sw)
            drawLine(accent, Offset(p.x + half, p.y + half), Offset(p.x + half, p.y + half - arm), sw)
            drawCircle(accent, radius = 2.5.dp.toPx(), center = p)
        }

        if (flashAlpha > 0.01f) {
            drawRect(Color.Black.copy(alpha = flashAlpha))
        }
    }
}

@Composable
internal fun TopMicroTelemetry(
    state: CameraUiState,
    bins: IntArray,
    onCycleLook: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${state.look.label} · ${state.captureFormat.label}",
            style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextPrimary),
            modifier =
                Modifier
                    .background(FrmlnColors.DeepBlack.copy(alpha = 0.52f))
                    .clickable(onClick = onCycleLook)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
        )
        MiniHistogram(bins = bins)
        RollBadge(rollCount = state.rollCount, status = state.c2paStatus, onClick = onOpenSettings)
    }
}

@Composable
private fun MiniHistogram(bins: IntArray) {
    Canvas(
        modifier =
            Modifier
                .width(56.dp)
                .height(14.dp)
                .background(FrmlnColors.DeepBlack.copy(alpha = 0.42f)),
    ) {
        val barWidth = size.width / bins.size.toFloat()
        val peak = bins.max().coerceAtLeast(1)
        bins.forEachIndexed { idx, count ->
            val h = size.height * (count.toFloat() / peak)
            drawRect(
                color = FrmlnColors.TextPrimary.copy(alpha = 0.55f),
                topLeft = Offset(idx * barWidth, size.height - h),
                size = Size(barWidth, h),
            )
        }
    }
}

@Composable
private fun RollBadge(
    rollCount: Int,
    status: C2paBadgeStatus,
    onClick: () -> Unit,
) {
    val dotColor =
        when (status) {
            C2paBadgeStatus.VERIFIED -> FrmlnColors.AccentSignal
            C2paBadgeStatus.STRONGBOX_LOCAL, C2paBadgeStatus.KEYSTORE_LOCAL -> FrmlnColors.AccentAmber
            C2paBadgeStatus.UNSIGNED -> FrmlnColors.TextMuted
        }
    Row(
        modifier =
            Modifier
                .background(FrmlnColors.DeepBlack.copy(alpha = 0.52f))
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(text = "R$rollCount", style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextPrimary))
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
    }
}

@Composable
internal fun NoticeChip(
    notice: String,
    modifier: Modifier = Modifier,
) {
    if (notice.isEmpty()) return
    Text(
        text = notice.uppercase(),
        style = FrmlnTextStyles.Telemetry.copy(color = FrmlnColors.TextPrimary),
        modifier =
            modifier
                .padding(start = 10.dp, bottom = 10.dp)
                .background(FrmlnColors.DeepBlack.copy(alpha = 0.78f))
                .padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

@Composable
@Suppress("LongParameterList")
internal fun CurtainDragBar(
    badgeLabel: String,
    onTapBadge: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { onDragStart() },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() },
                    ) { change, dragY ->
                        change.consume()
                        onDragDelta(dragY)
                    }
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .width(72.dp)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(FrmlnColors.TextPrimary),
        )
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .background(FrmlnColors.DeepBlack)
                    .clickable(onClick = onTapBadge)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = badgeLabel,
                fontFamily = MonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                color = FrmlnColors.TextPrimary,
            )
        }
    }
}
