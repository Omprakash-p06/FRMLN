package com.frmln.camera.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

val DetentTravel = 12.dp
const val EXTRA_ACCENT = "com.frmln.extra.ACCENT"

// Only trailing and bottom seams belong to this cell.
fun Modifier.instrumentCell(active: Boolean = false): Modifier =
    background(if (active) FrmlnColors.ModuleSurfaceActive else FrmlnColors.DeepBlack)
        .drawBehind {
            val stroke = FrmlnDimens.HairlineStroke.toPx()
            val right = size.width - stroke / 2
            val bottom = size.height - stroke / 2
            drawLine(FrmlnColors.GridLine, Offset(right, 0f), Offset(right, size.height), stroke)
            drawLine(FrmlnColors.GridLine, Offset(0f, bottom), Offset(size.width, bottom), stroke)
        }

@Composable
fun DeckKey(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    Box(
        modifier.heightIn(min = FrmlnDimens.MinTouchTarget)
            .instrumentCell(active)
            .semantics { selected = active }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.uppercase(),
            style = FrmlnTextStyles.MicroLabel,
            textAlign = TextAlign.Center,
            color =
                when {
                    !enabled -> FrmlnColors.TextMuted
                    active -> accent
                    else -> FrmlnColors.TextPrimary
                },
        )
        if (active) {
            Canvas(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                drawCircle(accent, 2.dp.toPx(), Offset.Zero)
            }
        }
    }
}

@Composable
fun VernierScale(
    position: Float,
    ticks: IntRange,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val centerX = size.width * 0.5f
        val pitch = size.width / 19.5f
        val centerY = size.height * 0.5f

        for (third in position.toInt() - 10..position.toInt() + 10) {
            if (third !in ticks) continue
            val x = centerX + (third - position) * pitch
            if (x in 0f..size.width) {
                val isWholeStop = third % 3 == 0
                val isZero = third == 0
                if (isZero) {
                    drawLine(
                        color = FrmlnColors.TextPrimary.copy(alpha = 0.7f),
                        start = Offset(x, 2.dp.toPx()),
                        end = Offset(x, size.height - 2.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                } else {
                    drawCircle(
                        color = if (isWholeStop) FrmlnColors.TextSecondary else FrmlnColors.TextMuted,
                        radius = if (isWholeStop) 1.3.dp.toPx() else 0.9.dp.toPx(),
                        center = Offset(x, centerY),
                    )
                }
            }
        }

        // Fixed center accent needle
        drawLine(
            color = accent,
            start = Offset(centerX, 0f),
            end = Offset(centerX, size.height),
            strokeWidth = 1.6.dp.toPx(),
        )
    }
}
