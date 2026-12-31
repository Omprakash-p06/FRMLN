package com.frmln.camera.ui

private const val CENTER = 0.5f

internal fun uncropTap(
    position: Float,
    scale: Float,
): Float = (position - CENTER) / scale + CENTER
