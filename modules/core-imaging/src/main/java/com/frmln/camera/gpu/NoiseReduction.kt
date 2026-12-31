@file:Suppress("MagicNumber")

package com.frmln.camera.gpu

enum class NoiseReduction(private val strength: Float) {
    OFF(0f),
    LOW(0.45f),
    MED(0.75f),
    ;

    fun level(iso: Int): Float = strength * if (iso in 1..160) 0.55f else 1f
}

fun noiseStrength(
    level: Float,
    variance: Float,
    luminance: Float,
): Float {
    val t = ((luminance - 0.08f) / 0.72f).coerceIn(0f, 1f)
    val confidence = (variance / 0.000016f).coerceIn(0.65f, 1f)
    return level * confidence * (1 - 0.65f * t * t * (3 - 2 * t))
}
