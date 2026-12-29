@file:Suppress("MagicNumber")

package com.frmln.camera.color

import kotlin.math.abs

internal typealias Vector = DoubleArray
internal typealias Matrix = Array<Vector>

private fun diag(v: Vector) = Array(3) { i -> DoubleArray(3) { j -> if (i == j)v[i] else 0.0 } }

private val identity = diag(doubleArrayOf(1.0, 1.0, 1.0))
private val white = doubleArrayOf(.96422, 1.0, .82521)
private val cone =
    arrayOf(
        doubleArrayOf(.8951, .2664, -.1614),
        doubleArrayOf(-.7502, 1.7135, .0367),
        doubleArrayOf(.0389, -.0685, 1.0296),
    )
private val working =
    arrayOf(
        doubleArrayOf(1.345943301, -.255607509, -.051111766),
        doubleArrayOf(-.544598869, 1.508167318, .020535142),
        doubleArrayOf(0.0, 0.0, 1.211812751),
    )

private operator fun Matrix.times(v: Vector) = DoubleArray(3) { i -> v.indices.sumOf { this[i][it] * v[it] } }

private operator fun Matrix.times(m: Matrix) =
    Array(3) { i ->
        DoubleArray(3) { j ->
            indices.sumOf {
                this[i][it] * m[it][j]
            }
        }
    }

private operator fun Vector.div(v: Vector) =
    DoubleArray(3) {
        require(v[it] > 0)
        this[it] / v[it]
    }

private fun Matrix.inverse(): Matrix {
    val a = Array(3) { this[it] + identity[it] }
    for (i in indices) {
        val j = (i..2).maxBy { abs(a[it][i]) }
        val row = a[j]
        a[j] = a[i]
        a[i] = row
        val pivot = row[i]
        require(abs(pivot) > 1e-10)
        for (k in row.indices)row[k] /= pivot
        for (r in indices.filter { it != i }) {
            val factor = a[r][i]
            for (k in row.indices)a[r][k] -= factor * row[k]
        }
    }
    return Array(3) { a[it].copyOfRange(3, 6) }
}

private fun slope(
    t: Double,
    u: Double,
    v: Double,
): Double {
    val a = (.860117757 + 1.54118254e-4 * t + 1.28641212e-7 * t * t) / (1 + 8.42420235e-4 * t + 7.08145163e-7 * t * t)
    val b = (.317398726 + 4.22806245e-5 * t + 4.20481691e-8 * t * t) / (1 - 2.89741816e-5 * t + 1.61456053e-7 * t * t)
    // Differentiate squared uv distance. Off-locus whites lose precision
    // when subtracting nearly equal nonzero distances near the minimum.
    val du =
        (1.54118254e-4 + 2 * 1.28641212e-7 * t - a * (8.42420235e-4 + 2 * 7.08145163e-7 * t)) /
            (1 + 8.42420235e-4 * t + 7.08145163e-7 * t * t)
    val dv =
        (4.22806245e-5 + 2 * 4.20481691e-8 * t - b * (-2.89741816e-5 + 2 * 1.61456053e-7 * t)) /
            (1 - 2.89741816e-5 * t + 1.61456053e-7 * t * t)
    return (a - u) * du + (b - v) * dv
}

private fun project(s: Vector): Double {
    val sum = s[0] + 15 * s[1] + 3 * s[2]
    require(sum > 0 && s[1] > 0)

    fun error(t: Double) = slope(t, 4 * s[0] / sum, 6 * s[1] / sum)
    var lo = 2000.0
    var hi = 10000.0
    repeat(48) {
        val mid = (lo + hi) / 2
        if (error(mid) > 0) hi = mid else lo = mid
    }
    return (lo + hi) / 2
}

internal class Profile(
    val kelvin: Double,
    val color: Matrix,
    val calibration: Matrix = identity,
    val forward: Matrix? = null,
)

internal fun solve(
    w: Vector,
    first: Profile,
    second: Profile,
): Matrix {
    var lo = 2000.0
    var hi = 10000.0
    repeat(48) {
        val t = (lo + hi) / 2
        val span = 1 / first.kelvin - 1 / second.kelvin
        val g = if (span == 0.0)1.0 else ((1 / t - 1 / second.kelvin) / span).coerceIn(0.0, 1.0)

        fun blend(
            a: Matrix,
            b: Matrix,
        ) = Array(3) { i -> DoubleArray(3) { j -> g * a[i][j] + (1 - g) * b[i][j] } }
        val cc = blend(first.calibration, second.calibration)
        val inv = (cc * blend(first.color, second.color)).inverse()
        val s = inv * w
        val delta = project(s) - t
        if (abs(delta) < 1e-8) {
            if (first.forward != null && second.forward != null) {
                val fm = blend(first.forward, second.forward)
                val j = cc.inverse()
                val ones = doubleArrayOf(1.0, 1.0, 1.0)
                val normalized = diag(white / (fm * ones)) * fm
                return working * normalized * diag(ones / (j * w)) * j
            }
            return working * cone.inverse() * diag((cone * white) / (cone * s)) * cone * inv
        }
        if (delta > 0)lo = t else hi = t
    }
    error("Illuminant did not converge")
}
