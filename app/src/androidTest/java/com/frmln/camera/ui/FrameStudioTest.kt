@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStudioTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun paperPreservesEverySourcePixelAndAddsBlackType() {
        val source = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        val output = context.brand(source, FrameFinish.PAPER)
        assertEquals(Color.WHITE, output.getPixel(0, 0))
        assertTrue(Bitmap.createBitmap(output, 24, 24, 800, 600).sameAs(source))
        assertTrue((624 until output.height).any { y -> (300..550).any { output.getPixel(it, y) == Color.BLACK } })
    }

    @Test
    fun marksStayInLowerRightAndLeaveOriginalAlone() {
        val source = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.GRAY)
        for ((style, ink) in listOf(FrameFinish.BLACK to Color.BLACK, FrameFinish.WHITE to Color.WHITE)) {
            val output = context.brand(source, style)
            assertEquals(600, output.width)
            assertEquals(800, output.height)
            assertTrue((740 until 800).any { y -> (450 until 600).any { output.getPixel(it, y) == ink } })
            assertTrue(Bitmap.createBitmap(output, 0, 0, 600, 740).sameAs(Bitmap.createBitmap(source, 0, 0, 600, 740)))
        }
        val blank = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        blank.eraseColor(Color.GRAY)
        assertTrue(blank.sameAs(source))
    }
}
