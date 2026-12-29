package com.frmln.camera.color
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorMatrixSolverTest {
    @Test fun bothPaths() {
        val unit = Array(3) { i -> DoubleArray(3) { if (i == it)1.0 else 0.0 } }
        val n = doubleArrayOf(0.6, 1.0, 0.7)
        for (f in listOf(null, unit)) {
            val p = Profile(6500.0, unit, forward = f)
            solve(n, p, p).forEach { row -> assertEquals(1.0, row.indices.sumOf { row[it] * n[it] }, 1e-6) }
        }
    }

    @Test
    fun offLocusNeutral() {
        fun rows(vararg entries: Int) = Array(3) { i -> DoubleArray(3) { j -> entries[i * 3 + j] / 128.0 } }
        val cc = rows(127, 0, 0, 0, 128, 0, 0, 0, 131)
        val daylight = Profile(6500.0, rows(93, -12, -13, -77, 189, 11, -17, 55, 54), cc)
        val tungsten = Profile(2856.0, rows(143, -30, -44, -97, 238, -10, -9, 35, 80), cc)
        for (i in 600..750) {
            val n = doubleArrayOf(508.0 / 1024, 1.0, i / 1024.0)
            solve(n, daylight, tungsten).forEach { row ->
                assertEquals(1.0, row.indices.sumOf { row[it] * n[it] }, 1e-6)
            }
        }
    }
}
