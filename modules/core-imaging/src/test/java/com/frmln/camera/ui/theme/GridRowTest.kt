package com.frmln.camera.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GridRowTest {
    @Test
    fun cellsTileTheRowWithoutGapsOrOverlap() {
        for (width in listOf(4, 360, 411, 1079, 1080, 1440)) {
            val edges = gridEdges(width, DECK_COLUMNS)
            assertEquals(0, edges.first())
            assertEquals(width, edges.last())
            val widths = edges.toList().zipWithNext { a, b -> b - a }
            assertEquals("cells must be contiguous", width, widths.sum())
            assertEquals("cell widths differ by at most 1 px at $width", true, widths.max() - widths.min() <= 1)
        }
    }

    @Test
    fun everyRowHasExactlyFourCells() {
        for (count in listOf(0, 1, 2, 3, 5, 6)) {
            assertThrows(IllegalArgumentException::class.java) { gridEdges(1080, count) }
        }
    }

    @Test
    fun rowHeightIsOneSharedToken() {
        assertEquals(60f, CellHeight.value, 0f)
    }
}
