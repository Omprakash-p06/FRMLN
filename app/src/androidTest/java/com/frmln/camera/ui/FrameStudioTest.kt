@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.frmln.imaging.BrandingConfig
import com.frmln.imaging.BrandingRenderer
import com.frmln.imaging.BrandingTemplate
import com.frmln.imaging.Caption
import com.frmln.imaging.OverlayInk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStudioTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun paperPreservesEverySourcePixelAndAddsBlackType() {
        val source = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        val output = BrandingRenderer.render(context, source, BrandingConfig(BrandingTemplate.SPEC_LIGHT), Caption())
        assertEquals(0xfffafafa.toInt(), output.getPixel(0, 0))
        assertTrue(Bitmap.createBitmap(output, 12, 12, 800, 600).sameAs(source))
        assertTrue(
            (612 until output.height).any {
                    y ->
                (12..250).any { output.getPixel(it, y) == 0xff0d0e11.toInt() }
            },
        )
    }

    @Test
    fun marksStayInFooterAndLeaveOriginalAlone() {
        val source = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.GRAY)
        for ((style, ink) in listOf(
            OverlayInk.DARK_INK to 0xff0d0e11.toInt(),
            OverlayInk.LIGHT_INK to 0xfff2f2f0.toInt(),
        )) {
            val output =
                BrandingRenderer.render(
                    context,
                    source,
                    BrandingConfig(BrandingTemplate.MINIMAL_OVERLAY, overlayInk = style, scrim = false),
                    Caption(),
                )
            assertEquals(600, output.width)
            assertEquals(800, output.height)
            assertTrue((740 until 800).any { y -> (35 until 200).any { output.getPixel(it, y) == ink } })
            assertTrue(Bitmap.createBitmap(output, 0, 0, 600, 740).sameAs(Bitmap.createBitmap(source, 0, 0, 600, 740)))
        }
        val blank = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        blank.eraseColor(Color.GRAY)
        assertTrue(blank.sameAs(source))
    }
}
