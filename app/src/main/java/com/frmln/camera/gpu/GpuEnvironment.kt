package com.frmln.camera.gpu

/**
 * Android-independent seam for creating renderer backends, reading system memory pressure and
 * deriving the renderer cache identity.
 */
interface GpuEnvironment {
    fun memorySnapshot(): MemoryBudgetPlanner.MemorySnapshot

    fun identity(): GpuCapabilityProfiler.Identity

    fun shaderHash(): String

    fun createGpuBackend(
        portable: Boolean,
        onDeviceLost: (String) -> Unit,
    ): RenderBackend

    fun createCpuBackend(): RenderBackend
}

/** Executes GPU-thread work; tests use a direct executor. */
fun interface GpuExecutor {
    fun execute(block: () -> Unit)
}

/** Schedules delayed idle eviction; returns a cancellation handle. */
fun interface EvictionScheduler {
    fun schedule(
        delayMs: Long,
        block: () -> Unit,
    ): () -> Unit
}
