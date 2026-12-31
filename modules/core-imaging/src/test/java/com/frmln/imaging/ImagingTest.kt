package com.frmln.imaging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagingTest {
    @Test fun signal() {
        val raw = LinearPhoto(48, 48, FloatArray(48 * 48 * 3) { .25f })
        val jpg = LinearPhoto(48, 48, FloatArray(48 * 48 * 3) { .45f })
        val engine = DualSourceFusionEngine
        val gain = engine.transfer(raw, jpg)
        assertEquals(1.55f, engine.match(1.55f, .5f, .5f, 0, gain, 1f), 0f)
        assertEquals(.25f, engine.match(.25f, .5f, .5f, 0, gain, 0f), 0f)
        assertTrue(engine.match(.25f, .5f, .5f, 0, gain, 1f) > .3f)
    }

    @Test fun scales() {
        assertEquals(4000 to 3000, dimensions(4000, 3000, 1f))
        assertEquals(6000 to 4500, dimensions(4000, 3000, 1.5f))
        assertEquals(8000 to 6000, dimensions(4000, 3000, 2f))
        assertEquals(Mat(60, 345), mat(4000, 3000, BrandingTemplate.SPEC_LIGHT))
        assertEquals(Mat(120, 690), mat(8000, 6000, BrandingTemplate.SPEC_DARK))
    }

    @Test fun undo() {
        val h = History(EditRecipe())
        h.change(h.value.copy(turns = 1))
        assertEquals(0, h.undo().turns)
        assertEquals(1, h.redo().turns)
        h.undo()
        h.change(h.value.copy(factor = 2f))
        assertEquals(2f, h.redo().factor, 0f)
    }
}
