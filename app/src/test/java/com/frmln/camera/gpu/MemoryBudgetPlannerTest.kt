package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetPlannerTest {
    private val mib = MemoryBudgetPlanner.MIB

    @Test fun budgetKeepsHeadroomAndRespectsLowMemory() {
        assertEquals(64 * mib, MemoryBudgetPlanner.budgetBytes(MemoryBudgetPlanner.MemorySnapshot(128 * mib, false)))
        assertEquals(32 * mib, MemoryBudgetPlanner.budgetBytes(MemoryBudgetPlanner.MemorySnapshot(128 * mib, true)))
        assertEquals(0L, MemoryBudgetPlanner.budgetBytes(MemoryBudgetPlanner.MemorySnapshot(32 * mib, false)))
    }

    @Test fun twelveMegapixelPlanWalksLadderDownUnderPressure() {
        val roomy =
            MemoryBudgetPlanner.plan(
                4000,
                3000,
                false,
                200_000,
                MemoryBudgetPlanner.MemorySnapshot(1024 * mib, false),
            )
        assertNotNull(roomy)
        assertEquals(256, roomy?.rows)

        val snug =
            MemoryBudgetPlanner.plan(
                4000,
                3000,
                false,
                200_000,
                MemoryBudgetPlanner.MemorySnapshot(176 * mib, false),
            )
        assertNotNull(snug)
        assertTrue(snug!!.rows < 256)

        val tight =
            MemoryBudgetPlanner.plan(
                4000,
                3000,
                false,
                200_000,
                MemoryBudgetPlanner.MemorySnapshot(168 * mib, false),
            )
        assertNotNull(tight)
        assertTrue(tight!!.rows < snug.rows)
        assertTrue(tight.estimatedBytes <= tight.budgetBytes)
    }

    @Test fun lowMemoryUsesSmallerBandsThanNormalAtSameAvailableRam() {
        val snapshotNormal = MemoryBudgetPlanner.MemorySnapshot(244 * mib, false)
        val snapshotLow = MemoryBudgetPlanner.MemorySnapshot(244 * mib, true)
        val normal = MemoryBudgetPlanner.plan(4000, 3000, true, 200_000, snapshotNormal)
        val low = MemoryBudgetPlanner.plan(4000, 3000, true, 200_000, snapshotLow)
        assertNotNull(normal)
        assertNotNull(low)
        assertTrue(low!!.rows < normal!!.rows)
    }

    @Test fun portableScratchCountsAdditionalBuffers() {
        val tiled = MemoryBudgetPlanner.estimateBytes(4000, 3000, 64, false, 200_000)
        val portable = MemoryBudgetPlanner.estimateBytes(4000, 3000, 64, true, 200_000)
        assertTrue(portable > tiled)
    }

    @Test fun noPlanWhenEvenSmallestBandExceedsBudget() {
        assertNull(MemoryBudgetPlanner.plan(4000, 3000, false, 200_000, MemoryBudgetPlanner.MemorySnapshot(0, false)))
    }

    @Test fun maxRowsCapsSelectionAndLadderDescends() {
        val capped =
            MemoryBudgetPlanner.plan(
                1000,
                800,
                false,
                50_000,
                MemoryBudgetPlanner.MemorySnapshot(1024 * mib, false),
                maxRows = 128,
            )
        assertEquals(128, capped?.rows)
        assertEquals(192, MemoryBudgetPlanner.nextSmaller(256))
        assertEquals(32, MemoryBudgetPlanner.nextSmaller(64))
        assertNull(MemoryBudgetPlanner.nextSmaller(32))
        assertEquals(64, MemoryBudgetPlanner.nextSmaller(100))
    }
}
