package com.frmln.camera.audio

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Lightweight view-based tactile feedback helper using platform haptic constants.
 */
object HapticFeedbackController {
    fun shutter(view: View) {
        val flag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
        view.performHapticFeedback(flag)
    }

    fun moduleClick(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun dialTick(
        view: View,
        boundary: Boolean = false,
    ) {
        val flag =
            when {
                boundary -> HapticFeedbackConstants.CONTEXT_CLICK
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                else -> HapticFeedbackConstants.CLOCK_TICK
            }
        view.performHapticFeedback(flag)
    }

    fun ratioDetent(view: View) {
        val flag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HapticFeedbackConstants.SEGMENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        view.performHapticFeedback(flag)
    }

    fun lockedReject(view: View) {
        val flag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.REJECT
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
        view.performHapticFeedback(flag)
    }
}
