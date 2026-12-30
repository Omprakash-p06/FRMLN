package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RendererCompatibilityStoreTest {
    private val storage = MemoryStoreStorage()
    private val store = RendererCompatibilityStore(storage)

    @Test fun verifiedRecordRoundTripsAndPersists() {
        store.storeVerified("key-a", RendererTier.PORTABLE_GPU, 100L)
        assertEquals(RendererTier.PORTABLE_GPU, store.verifiedTier("key-a"))
        assertEquals(RendererTier.PORTABLE_GPU, store.lastTier())
        assertEquals(100L, store.record("key-a")?.verifiedAtMs)

        val reopened = RendererCompatibilityStore(storage)
        assertEquals(RendererTier.PORTABLE_GPU, reopened.verifiedTier("key-a"))
        assertNull(reopened.verifiedTier("key-b"))
    }

    @Test fun twoConsecutiveFailuresDemoteAndInvalidateVerdict() {
        store.storeVerified("key-a", RendererTier.FAST_GPU, 10L)
        assertEquals(RendererTier.FAST_GPU, store.recordFailure())
        assertEquals(RendererTier.FAST_GPU, store.lastTier())
        assertNull(store.verifiedTier("key-a"))

        assertEquals(RendererTier.PORTABLE_GPU, store.recordFailure())
        assertNull(store.verifiedTier("key-a"))

        store.recordFailure()
        store.recordFailure()
        assertEquals(RendererTier.CPU_FALLBACK, store.lastTier())
        store.recordFailure()
        store.recordFailure()
        assertEquals(RendererTier.CPU_FALLBACK, store.lastTier())
    }

    @Test fun successResetsFailureStreak() {
        store.storeVerified("key-a", RendererTier.FAST_GPU, 10L)
        store.recordFailure()
        store.recordSuccess()
        store.recordFailure()
        assertEquals(RendererTier.FAST_GPU, store.lastTier())
        assertNull(store.verifiedTier("key-a"))
        store.recordSuccess()
        store.storeVerified("key-a", RendererTier.FAST_GPU, 12L)
        assertEquals(RendererTier.FAST_GPU, store.verifiedTier("key-a"))
    }

    @Test fun resetClearsAllVerdictsAndPreference() {
        store.storeVerified("key-a", RendererTier.PORTABLE_GPU, 10L)
        store.storeVerified("key-b", RendererTier.FAST_GPU, 20L)
        assertEquals(2, store.records().size)
        store.reset()
        assertNull(store.verifiedTier("key-a"))
        assertNull(store.verifiedTier("key-b"))
        assertEquals(RendererTier.FAST_GPU, store.lastTier())
    }

    @Test fun recordsAreCappedByRecency() {
        val capped = RendererCompatibilityStore(storage, maxRecords = 2)
        capped.storeVerified("old", RendererTier.FAST_GPU, 1L)
        capped.storeVerified("mid", RendererTier.FAST_GPU, 2L)
        capped.storeVerified("new", RendererTier.PORTABLE_GPU, 3L)
        assertEquals(2, capped.records().size)
        assertNull(capped.verifiedTier("old"))
        assertEquals(RendererTier.PORTABLE_GPU, capped.verifiedTier("new"))
    }
}
