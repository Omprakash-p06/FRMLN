package com.frmln.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.min

internal const val MAX_ZOOM = 16f
internal const val ONE_TO_ONE_TOLERANCE = 0.02f
internal const val MIN_FULL_ZOOM = 1.02f

internal fun fitScale(
    srcWidth: Int,
    srcHeight: Int,
    box: IntSize,
): Float {
    if (srcWidth <= 0 || srcHeight <= 0 || box.width <= 0 || box.height <= 0) return 1f
    return min(box.width / srcWidth.toFloat(), box.height / srcHeight.toFloat())
}

internal fun oneToOneZoom(
    srcWidth: Int,
    srcHeight: Int,
    box: IntSize,
): Float {
    val fit = fitScale(srcWidth, srcHeight, box)
    if (fit <= 0f) return 1f
    return (1f / fit).coerceIn(1f, MAX_ZOOM)
}

internal fun clampPan(
    pan: Offset,
    srcWidth: Int,
    srcHeight: Int,
    box: IntSize,
    zoom: Float,
): Offset {
    if (srcWidth <= 0 || srcHeight <= 0 || box.width <= 0 || box.height <= 0) return Offset.Zero
    val scale = fitScale(srcWidth, srcHeight, box) * zoom
    val limitX = max(0f, (srcWidth * scale - box.width) / 2f)
    val limitY = max(0f, (srcHeight * scale - box.height) / 2f)
    return Offset(pan.x.coerceIn(-limitX, limitX), pan.y.coerceIn(-limitY, limitY))
}
