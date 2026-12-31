package com.frmln.camera.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

const val DECK_COLUMNS = 4
val CellHeight = 60.dp

internal fun gridEdges(
    width: Int,
    count: Int,
): IntArray {
    require(count == DECK_COLUMNS) { "A control row requires exactly four cells, got $count" }
    require(width >= DECK_COLUMNS)
    return IntArray(DECK_COLUMNS + 1) { (it * width.toDouble() / DECK_COLUMNS).roundToInt() }
}

@Composable
fun GridRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier.fillMaxWidth()) { cells, bounds ->
        val edges = gridEdges(bounds.maxWidth, cells.size)
        val height = CellHeight.roundToPx()
        val items =
            cells.mapIndexed { index, cell ->
                cell.measure(Constraints.fixed(edges[index + 1] - edges[index], height))
            }
        layout(bounds.maxWidth, height) {
            items.forEachIndexed { index, item -> item.placeRelative(edges[index], 0) }
        }
    }
}

/** Filler so a row keeps four cells; never hide a slot, show it empty. */
@Composable
fun EmptyCell() {
    Box(Modifier.instrumentCell())
}

/** Full-width text entry cell, one grid row tall. */
@Composable
fun TextCell(
    value: String,
    hint: String,
    maxLength: Int,
    onChange: (String) -> Unit,
) {
    Box(Modifier.fillMaxWidth().height(CellHeight).instrumentCell(), contentAlignment = Alignment.CenterStart) {
        BasicTextField(
            value,
            { onChange(it.take(maxLength)) },
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            textStyle = FrmlnTextStyles.MicroLabel.copy(color = FrmlnColors.TextPrimary),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            singleLine = true,
            decorationBox = { field ->
                if (value.isEmpty()) {
                    Text(
                        hint.uppercase(),
                        style = FrmlnTextStyles.MicroLabel,
                        color = FrmlnColors.TextMuted,
                    )
                }
                field()
            },
        )
    }
}
