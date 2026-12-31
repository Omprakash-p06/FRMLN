package com.frmln.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorZoomTest {
    private val box = IntSize(1000, 1000)

    @Test
    fun fitScaleUsesTheLimitingAxis() {
        assertEquals(0.25f, fitScale(4000, 3000, box), 0.0001f)
        assertEquals(0.2f, fitScale(2000, 5000, box), 0.0001f)
    }

    @Test
    fun oneToOneMapsOneSourcePixelToOneScreenPixel() {
        assertEquals(4f, oneToOneZoom(4000, 3000, box), 0.0001f)
        assertEquals(3f, oneToOneZoom(4000, 3000, IntSize(2000, 1000)), 0.0001f)
    }

    @Test
    fun oneToOneNeverZoomsOutPastFit() {
        assertEquals(1f, oneToOneZoom(200, 100, box), 0.0001f)
        assertEquals(1f, oneToOneZoom(0, 100, box), 0.0001f)
    }

    @Test
    fun clampPanKeepsTheImageCoveringTheViewport() {
        val edge = clampPan(Offset(5000f, -5000f), 4000, 3000, box, 4f)
        assertEquals(1500f, edge.x, 0.0001f)
        assertEquals(-1000f, edge.y, 0.0001f)

        val inside = clampPan(Offset(120f, -80f), 4000, 3000, box, 4f)
        assertEquals(120f, inside.x, 0.0001f)
        assertEquals(-80f, inside.y, 0.0001f)
    }

    @Test
    fun fitZoomHasNoPanRange() {
        assertEquals(Offset.Zero, clampPan(Offset(300f, 200f), 4000, 3000, box, 1f))
        assertEquals(Offset.Zero, clampPan(Offset(300f, 200f), 0, 0, IntSize.Zero, 4f))
    }
}
