package com.frmln.camera.ui
import org.junit.Assert.assertEquals
import org.junit.Test

class ShootingTest {
    @Test fun aperture() {
        val stops = listOf(4f, 1.4f, 2f)
        assertEquals(4f, advise(stops, 20.0, 100..800, null).stop)
        assertEquals(1.4f, advise(stops, 500.0, 100..800, null).stop)
        assertEquals(true, advise(listOf(2f), 1.0, 100..800, null).clipped)
        assertEquals(2f, advise(stops, 300.0, 100..800, 2f).stop)
    }

    @Test fun presets() {
        val s = Recipe.TRAILS.applyTo(CameraUiState())
        assertEquals(100, s.fixedIso)
        assertEquals(CameraMode.S, s.mode)
        assertEquals(null, CameraUiReducer.cycleLook(s).recipe)
        assertEquals(listOf(Tool.GRID, Tool.WB), s.deck.swapSlot(0, Tool.GRID))
    }
}
