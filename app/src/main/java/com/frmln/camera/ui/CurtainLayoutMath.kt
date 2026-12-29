package com.frmln.camera.ui

import kotlin.math.abs

internal sealed interface CurtainSnap {
    data object Settings : CurtainSnap

    data class Ratio(val ratio: FramelineRatio) : CurtainSnap
}

/**
 * Pure vertical viewfinder curtain geometry & snap physics (JVM unit-testable).
 */
object CurtainLayoutMath {
    private const val SETTINGS_TRIGGER_WIDTH_FRACTION = 0.78f
    private const val MIN_CURTAIN_WIDTH_FRACTION = 0.35f

    /**
     * Target viewfinder pixel height for a given [ratio] on a portrait viewport of width [screenWidthPx],
     * capped at [maxViewfinderHeightPx] above the modular control deck.
     */
    fun heightForRatio(
        ratio: FramelineRatio,
        screenWidthPx: Float,
        maxViewfinderHeightPx: Float,
    ): Float {
        if (screenWidthPx <= 0f || maxViewfinderHeightPx <= 0f) return 0f
        return (screenWidthPx * ratio.portraitHeightRatio).coerceAtMost(maxViewfinderHeightPx)
    }

    /**
     * Ratios whose portrait heights fit distinctly within [maxViewfinderHeightPx] when dragging vertically.
     */
    fun verticalDragRatios(
        screenWidthPx: Float,
        maxViewfinderHeightPx: Float,
    ): List<FramelineRatio> {
        if (screenWidthPx <= 0f || maxViewfinderHeightPx <= 0f) return listOf(FramelineRatio.ONE_ONE)
        val fitting =
            FramelineRatio.curtainOrder().filter { ratio ->
                screenWidthPx * ratio.portraitHeightRatio <= maxViewfinderHeightPx * HEIGHT_FIT_TOLERANCE
            }
        return fitting.ifEmpty { listOf(FramelineRatio.ONE_ONE) }
    }

    /**
     * Minimum height permitted during live vertical drag before entering settings space.
     */
    fun minDragHeightPx(screenWidthPx: Float): Float = screenWidthPx * MIN_CURTAIN_WIDTH_FRACTION

    /**
     * Height threshold above which releasing the drag handle opens Settings.
     */
    fun settingsThresholdPx(screenWidthPx: Float): Float = screenWidthPx * SETTINGS_TRIGGER_WIDTH_FRACTION

    /**
     * Resolves the final snap destination when the user releases the viewfinder bottom drag bar.
     */
    internal fun resolveDragSnap(
        dragHeightPx: Float,
        screenWidthPx: Float,
        maxViewfinderHeightPx: Float,
    ): CurtainSnap {
        if (dragHeightPx < settingsThresholdPx(screenWidthPx)) {
            return CurtainSnap.Settings
        }
        val candidates = verticalDragRatios(screenWidthPx, maxViewfinderHeightPx)
        val best =
            candidates.minByOrNull { ratio ->
                abs(heightForRatio(ratio, screenWidthPx, maxViewfinderHeightPx) - dragHeightPx)
            } ?: FramelineRatio.THREE_TWO
        return CurtainSnap.Ratio(best)
    }

    /**
     * Live nearest aspect ratio while actively dragging (returns null when pulled into Settings zone).
     */
    fun liveDetentRatio(
        dragHeightPx: Float,
        screenWidthPx: Float,
        maxViewfinderHeightPx: Float,
    ): FramelineRatio? {
        if (dragHeightPx < settingsThresholdPx(screenWidthPx)) return null
        val candidates = verticalDragRatios(screenWidthPx, maxViewfinderHeightPx)
        return candidates.minByOrNull { ratio ->
            abs(heightForRatio(ratio, screenWidthPx, maxViewfinderHeightPx) - dragHeightPx)
        }
    }

    /**
     * Symmetrical left/right pillarbox matte width for ultra-tall ratios (9:16, 1:2) when capped
     * by [viewfinderHeightPx].
     */
    fun horizontalMatteWidthPx(
        ratio: FramelineRatio,
        screenWidthPx: Float,
        viewfinderHeightPx: Float,
    ): Float {
        if (screenWidthPx <= 0f || viewfinderHeightPx <= 0f) return 0f
        val idealWidth = viewfinderHeightPx / ratio.portraitHeightRatio
        val diff = screenWidthPx - idealWidth
        return if (diff > MIN_MATTE_PX) diff * HALF else 0f
    }

    private const val HEIGHT_FIT_TOLERANCE = 1.02f
    private const val MIN_MATTE_PX = 2f
    private const val HALF = 0.5f
}
