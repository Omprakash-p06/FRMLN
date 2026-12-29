package com.frmln.camera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurtainLayoutMathTest {
    @Test fun compactDeckRetainsEveryPortraitDetent() {
        FramelineRatio.curtainOrder().forEach { ratio ->
            val logical = 1080f * ratio.portraitHeightRatio
            assertEquals(CurtainSnap.Ratio(ratio), CurtainLayoutMath.resolveDragSnap(logical, 1080f, 1505f))
            assertTrue(CurtainLayoutMath.heightForRatio(ratio, 1080f, 1505f) <= 1505f)
        }
    }

    @Test
    fun snapsAcrossVerticalPortraitRatiosAndOpensSettingsPastOneToOne() {
        val width = 1080f
        val maxHeight = 1720f // Typical 2400px phone minus modular deck

        assertEquals(
            CurtainSnap.Ratio(FramelineRatio.THREE_TWO),
            CurtainLayoutMath.resolveDragSnap(1620f, width, maxHeight),
        )
        assertEquals(
            CurtainSnap.Ratio(FramelineRatio.FOUR_THREE),
            CurtainLayoutMath.resolveDragSnap(1440f, width, maxHeight),
        )
        assertEquals(
            CurtainSnap.Ratio(FramelineRatio.SEVEN_SIX),
            CurtainLayoutMath.resolveDragSnap(1260f, width, maxHeight),
        )
        assertEquals(
            CurtainSnap.Ratio(FramelineRatio.ONE_ONE),
            CurtainLayoutMath.resolveDragSnap(1080f, width, maxHeight),
        )
        assertEquals(
            CurtainSnap.Settings,
            CurtainLayoutMath.resolveDragSnap(720f, width, maxHeight),
        )
        assertNull(CurtainLayoutMath.liveDetentRatio(720f, width, maxHeight))
    }

    @Test
    fun computesPillarboxMatteOnlyForRatiosTallerThanViewport() {
        val width = 1080f
        val maxHeight = 1720f

        val h32 = CurtainLayoutMath.heightForRatio(FramelineRatio.THREE_TWO, width, maxHeight)
        assertEquals(0f, CurtainLayoutMath.horizontalMatteWidthPx(FramelineRatio.THREE_TWO, width, h32), 1e-3f)

        val h169 = CurtainLayoutMath.heightForRatio(FramelineRatio.SIXTEEN_NINE, width, maxHeight)
        assertEquals(maxHeight, h169, 1e-3f)
        val matte169 = CurtainLayoutMath.horizontalMatteWidthPx(FramelineRatio.SIXTEEN_NINE, width, h169)
        assertTrue(matte169 > 50f)

        val h21 = CurtainLayoutMath.heightForRatio(FramelineRatio.TWO_ONE, width, maxHeight)
        val matte21 = CurtainLayoutMath.horizontalMatteWidthPx(FramelineRatio.TWO_ONE, width, h21)
        assertTrue(matte21 > matte169)
    }
}
