package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuLifecyclePolicyTest {
    @Test fun backgroundEvictionRequiresMatchingGenerationAndDelayToken() {
        val policy = GpuLifecyclePolicy()
        val bg = policy.onBackground()
        assertTrue(policy.onEvictionDue(bg))
        assertEquals(DeferredCleanup.NONE, policy.onRenderEnded())
        assertFalse(policy.onEvictionDue(bg))
    }

    @Test fun foregroundCancelsPendingEvictionWithNewGeneration() {
        val policy = GpuLifecyclePolicy()
        val bg = policy.onBackground()
        val fg = policy.onForeground()
        assertFalse(policy.onEvictionDue(bg))
        assertTrue(fg > bg)
        assertEquals(DeferredCleanup.NONE, policy.onRenderEnded())
    }

    @Test fun evictionWaitsForActiveRenderAndThenRunsOnce() {
        val policy = GpuLifecyclePolicy()
        val first = policy.beginRender()
        assertEquals(first, policy.generation)
        policy.beginRender()
        val bg = policy.onBackground()
        assertFalse(policy.onEvictionDue(bg))
        assertTrue(policy.pendingEviction)
        assertEquals(DeferredCleanup.NONE, policy.onRenderEnded())
        assertEquals(DeferredCleanup.EVICT, policy.onRenderEnded())
        assertFalse(policy.pendingEviction)
        assertFalse(policy.onEvictionDue(bg))
    }

    @Test fun trimDeferredUntilRenderDrains() {
        val policy = GpuLifecyclePolicy()
        policy.beginRender()
        assertFalse(policy.requestTrim())
        assertTrue(policy.pendingTrim)
        assertEquals(DeferredCleanup.TRIM, policy.onRenderEnded())
        assertFalse(policy.pendingTrim)
    }

    @Test fun trimRunsImmediatelyWhenIdle() {
        val policy = GpuLifecyclePolicy()
        assertTrue(policy.requestTrim())
        assertTrue(policy.pendingTrim)
    }

    @Test fun deferredBackgroundEvictionRunsWhenRenderDrains() {
        val policy = GpuLifecyclePolicy()
        policy.beginRender()
        val bg = policy.onBackground()
        assertFalse(policy.onEvictionDue(bg))
        assertEquals(DeferredCleanup.EVICT, policy.onRenderEnded())
        assertFalse(policy.pendingEviction)
    }
}
