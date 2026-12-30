package com.frmln.camera.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixTest {
    @Test
    fun accuracyAndAge() {
        val now = 100_000L
        val gps = Fix(now - 2000, 4f)
        val network = Fix(now, 50f)
        assertFalse(network.replaces(gps, now))
        assertTrue(gps.replaces(network, now))
        assertTrue(network.replaces(Fix(now - 31_000, 3f), now))
        assertFalse(Fix(now - 60_001, 2f).valid(now))
        assertFalse(Fix(now + 1, 2f).valid(now))
        assertFalse(Fix(now, 101f).valid(now))
        assertFalse(Fix(now, Float.NaN).valid(now))
        assertTrue(Fix(now - 60_000, 100f).valid(now))
    }
}
