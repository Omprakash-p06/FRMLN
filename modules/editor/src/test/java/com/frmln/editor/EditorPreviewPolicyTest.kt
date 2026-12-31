package com.frmln.editor

import com.frmln.imaging.MAX_INTERACTIVE_PIXELS
import com.frmln.imaging.interactiveUsesPreviewSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPreviewPolicyTest {
    @Test
    fun interactiveUpscaleUsesBoundedPreviewSource() {
        assertTrue(interactiveUsesPreviewSource(full = true, export = false, factor = 2f))
        assertTrue(interactiveUsesPreviewSource(full = true, export = false, factor = 1.5f))
        assertFalse(interactiveUsesPreviewSource(full = true, export = false, factor = 1f))
        assertFalse(interactiveUsesPreviewSource(full = false, export = false, factor = 2f))
        assertFalse(interactiveUsesPreviewSource(full = true, export = true, factor = 2f))
    }

    @Test
    fun interactivePixelBudgetStaysBelowCanvasLimitBytes() {
        assertTrue(MAX_INTERACTIVE_PIXELS * 4 < 100L * 1024 * 1024)
    }
}
