package com.frmln.camera.gpu

const val BACKGROUND_EVICTION_DELAY_MS = 30_000L

enum class DeferredCleanup {
    NONE,
    TRIM,
    EVICT,
}

/**
 * Generation-token state machine for idle eviction and pressure cleanup.
 *
 * Scheduled background work carries the token returned by [onBackground]; any foreground
 * transition or completed eviction bumps the token so stale work is rejected.
 */
@Suppress("ReturnCount")
class GpuLifecyclePolicy {
    var generation: Long = 0L
        private set

    var inBackground: Boolean = false
        private set

    var activeRenders: Int = 0
        private set

    var pendingTrim: Boolean = false
        private set

    var pendingEviction: Boolean = false
        private set

    fun onForeground(): Long {
        inBackground = false
        pendingEviction = false
        generation += 1
        return generation
    }

    fun onBackground(): Long {
        inBackground = true
        pendingEviction = false
        generation += 1
        return generation
    }

    fun beginRender(): Long {
        activeRenders += 1
        return generation
    }

    fun requestTrim(): Boolean {
        pendingTrim = true
        return activeRenders == 0
    }

    fun onEvictionDue(token: Long): Boolean {
        if (token != generation || !inBackground) return false
        if (activeRenders > 0) {
            pendingEviction = true
            return false
        }
        pendingEviction = false
        pendingTrim = false
        generation += 1
        return true
    }

    fun onRenderEnded(): DeferredCleanup {
        if (activeRenders > 0) activeRenders -= 1
        if (activeRenders > 0) return DeferredCleanup.NONE
        if (pendingEviction && inBackground) {
            pendingEviction = false
            pendingTrim = false
            generation += 1
            return DeferredCleanup.EVICT
        }
        if (pendingTrim) {
            pendingTrim = false
            return DeferredCleanup.TRIM
        }
        return DeferredCleanup.NONE
    }
}
