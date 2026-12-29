package com.frmln.camera.audio

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Restrained mechanical tactile feedback helper.
 *
 * Avoids heavy multi-pulse system vibrations (CONFIRM/REJECT/LONG_PRESS) and limits haptics
 * to subtle single-tick detents on shutter release, aspect-ratio snaps, and active manual dials.
 */
object HapticFeedbackController {
    private const val MIN_DIAL_INTERVAL_MS = 45L
    private const val MIN_RATIO_INTERVAL_MS = 60L

    @Volatile
    private var lastDialMs = 0L

    @Volatile
    private var lastRatioMs = 0L

    fun shutter(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    @Suppress("UnusedParameter")
    fun moduleClick(view: View) {
        // Routine module/sheet taps rely on visual state + optional mechanical audio cue without buzzing.
    }

    fun dialTick(
        view: View,
        @Suppress("UnusedParameter") boundary: Boolean = false,
    ) {
        val now = SystemClock.uptimeMillis()
        if (now - lastDialMs < MIN_DIAL_INTERVAL_MS) return
        lastDialMs = now
        val flag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        view.performHapticFeedback(flag)
    }

    fun ratioDetent(view: View) {
        val now = SystemClock.uptimeMillis()
        if (now - lastRatioMs < MIN_RATIO_INTERVAL_MS) return
        lastRatioMs = now
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    @Suppress("UnusedParameter")
    fun lockedReject(view: View) {
        // Locked controls communicate via the MODE cell highlight + notice chip rather than harsh vibration.
    }
}
