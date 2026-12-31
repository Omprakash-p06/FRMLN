package com.frmln.camera.ui.theme

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun VernierCell(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    default: Float,
    onPreview: (Float) -> Unit,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accent: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
) {
    val current by rememberUpdatedState(value)
    val preview by rememberUpdatedState(onPreview)
    val commit by rememberUpdatedState(onCommit)
    val view = LocalView.current
    var fraction by remember(label) { mutableFloatStateOf(0f) }
    val ticks = (range.start / step).roundToInt()..(range.endInclusive / step).roundToInt()
    Column(
        modifier.instrumentCell()
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, range, ticks.last - ticks.first - 1)
                setProgress { target ->
                    commit(((target / step).roundToInt() * step).coerceIn(range))
                    true
                }
            }
            .pointerInput(label) { detectTapGestures(onDoubleTap = { commit(default) }) }
            .pointerInput(label, step, range) {
                var start = 0f
                var snapped = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        start = current
                        snapped = start
                    },
                    onDragCancel = {
                        fraction = 0f
                        preview(start)
                    },
                    onDragEnd = {
                        fraction = 0f
                        commit(snapped)
                    },
                ) { change, dx ->
                    change.consume()
                    val travel = fraction + dx / DetentTravel.toPx()
                    val count = travel.toInt()
                    val next =
                        if (count == 0) {
                            snapped
                        } else {
                            (((snapped / step).roundToInt() + count) * step).coerceIn(range)
                        }
                    val atLimit = next == range.start && travel < 0 || next == range.endInclusive && travel > 0
                    fraction = if (atLimit) 0f else travel - count
                    if (next != snapped) {
                        snapped = next
                        preview(next)
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label.uppercase(), style = FrmlnTextStyles.MicroLabel, color = accent)
            VernierScale(
                value / step + fraction,
                ticks,
                accent,
                Modifier.weight(1f).height(14.dp).padding(start = 8.dp),
            )
        }
        val format =
            if (step < 1f) {
                "%+.1f"
            } else if (range.start < 0f) {
                "%+.0f"
            } else {
                "%.0f"
            }
        Text(
            if (value == 0f) "0" else String.format(Locale.US, format, value),
            style = FrmlnTextStyles.HeroValue.copy(fontSize = 23.sp),
            color = FrmlnColors.TextPrimary,
        )
    }
}
