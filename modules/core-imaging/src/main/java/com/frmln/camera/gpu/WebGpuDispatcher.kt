package com.frmln.camera.gpu

import kotlinx.coroutines.CloseableCoroutineDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

const val WEBGPU_THREAD_NAME = "frmln-webgpu"

/**
 * Current health state of the single-threaded WebGPU compute pipeline.
 */
sealed interface GpuState {
    data object Unknown : GpuState

    data object Testing : GpuState

    data class Ready(val selfTestElapsedMs: Long, val detail: String) : GpuState

    data class Unavailable(val reason: String) : GpuState
}

/**
 * Dedicated single-thread scheduler required by androidx.webgpu (Dawn/Vulkan).
 * All GPUDevice, GPUQueue, shader, buffer-map and manager lifecycle operations must run on
 * this thread. Delayed eviction tasks run on the same thread so teardown and recreation are
 * naturally serialized with render work.
 */
class WebGpuDispatcher : AutoCloseable {
    private val executor =
        ScheduledThreadPoolExecutor(1) { runnable ->
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                runnable.run()
            }, WEBGPU_THREAD_NAME).apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val closeableDispatcher: CloseableCoroutineDispatcher = executor.asCoroutineDispatcher()

    @OptIn(ExperimentalCoroutinesApi::class)
    val dispatcher: CoroutineDispatcher
        get() = closeableDispatcher

    fun schedule(
        delayMs: Long,
        block: () -> Unit,
    ): ScheduledFuture<*> = executor.schedule(block, delayMs, TimeUnit.MILLISECONDS)

    @Suppress("TooGenericExceptionCaught")
    fun execute(block: () -> Unit) {
        executor.execute {
            try {
                block()
            } catch (error: RuntimeException) {
                android.util.Log.e("FRMLN", "WebGPU task failed", error)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun close() {
        closeableDispatcher.close()
        executor.shutdownNow()
    }
}
