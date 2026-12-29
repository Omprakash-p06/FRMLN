package com.frmln.camera.gpu

@Suppress("MagicNumber")
object ToneAnchors {
    fun calculate(samples: List<Float>): FloatArray {
        val sorted = samples.sorted()
        val defaults = floatArrayOf(0.01f, 0.18f, 0.9f)
        val ranks = doubleArrayOf(0.05, 0.5, 0.995)
        return FloatArray(3) { i ->
            val v = if (sorted.size < 1000)defaults[i] else sorted[kotlin.math.ceil(ranks[i] * sorted.size).toInt() - 1]
            kotlin.math.log2(v.coerceAtLeast(1e-4f))
        }
    }
}
