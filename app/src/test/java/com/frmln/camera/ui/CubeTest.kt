package com.frmln.camera.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CubeTest {
    @Test fun affine() {
        for (n in listOf(17, 33, 65)) {
            val src =
                buildString {
                    appendLine("LUT_3D_SIZE $n")
                    appendLine("DOMAIN_MAX ${n - 1} ${n - 1} ${n - 1}")
                    repeat(n) { b -> repeat(n) { g -> repeat(n) { r -> appendLine("$r $g $b") } } }
                }
            val cube = CubeLutParser.parse(src.toByteArray(), "test")
            repeat(1000) {
                val rgb = FloatArray(3) { kotlin.random.Random.nextFloat() * (n - 1) }
                assertArrayEquals(rgb, cube.sample(rgb), 1e-6f)
            }
        }
    }

    @Test fun invalid() {
        listOf("", "LUT_3D_SIZE 3", "LUT_1D_SIZE 17", "LUT_3D_SIZE 17\n1 NaN 0").forEach {
            assertThrows(RuntimeException::class.java) { CubeLutParser.parse(it.toByteArray(), "bad") }
        }
    }
}
