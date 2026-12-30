@file:Suppress("MagicNumber")

package com.frmln.camera.gpu

enum class NoiseReduction(private val strength: Float) {
    OFF(0f),
    LOW(0.45f),
    MED(0.75f),
    ;

    fun level(iso: Int): Float = if (iso <= 160) 0f else strength
}

internal fun noiseStrength(
    level: Float,
    variance: Float,
    luminance: Float,
): Float {
    val t = ((luminance - 0.04f) / 0.21f).coerceIn(0f, 1f)
    return if (variance < 0.000016f) 0f else level * (1 - t * t * (3 - 2 * t))
}
