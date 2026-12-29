package com.frmln.camera.gpu

import kotlinx.coroutines.CloseableCoroutineDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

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
 * Dedicated single-thread dispatcher required by androidx.webgpu (Dawn/Vulkan).
 * All GPUDevice, GPUQueue, shader, and buffer-map operations must run on this thread.
 */
class WebGpuDispatcher : AutoCloseable {
    private val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, WEBGPU_THREAD_NAME).apply { isDaemon = true }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val closeableDispatcher: CloseableCoroutineDispatcher = executor.asCoroutineDispatcher()

    @OptIn(ExperimentalCoroutinesApi::class)
    val dispatcher: CoroutineDispatcher
        get() = closeableDispatcher

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun close() {
        closeableDispatcher.close()
    }
}
