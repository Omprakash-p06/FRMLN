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
}
