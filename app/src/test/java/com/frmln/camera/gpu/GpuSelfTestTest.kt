package com.frmln.camera.gpu

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuSelfTestTest {
    @Test
    fun runsOnDedicatedWebGpuThreadAndPassesWithinBudget() =
        runBlocking {
            WebGpuDispatcher().use { gpu ->
                val observedThreads = mutableListOf<Thread>()
                val test =
                    GpuSelfTest(
                        gpuDispatcher = gpu.dispatcher,
                        backendProbe = {
                            observedThreads += Thread.currentThread()
                            GpuSelfTest.BackendProbeOutcome.Passed("probe ok")
                        },
                    )
                val first = test.run()
                val second = test.run()
                assertTrue(first.passed)
                assertTrue(second.passed)
                assertEquals(2, observedThreads.size)
                assertTrue(observedThreads.all { it.name.startsWith(WEBGPU_THREAD_NAME) })
                assertEquals(observedThreads[0], observedThreads[1])
                assertTrue(first.gpuState is GpuState.Ready)
            }
        }

    @Test
    fun transitionsToUnavailableWhenBackendFails() =
        runBlocking {
            WebGpuDispatcher().use { gpu ->
                val test =
                    GpuSelfTest(
                        gpuDispatcher = gpu.dispatcher,
                        backendProbe = { GpuSelfTest.BackendProbeOutcome.Failed("Vulkan validation error") },
                    )
                val result = test.run()
                assertFalse(result.passed)
                assertTrue(result.gpuState is GpuState.Unavailable)
                assertEquals("Vulkan validation error", (result.gpuState as GpuState.Unavailable).reason)
            }
        }

    @Test
    fun transitionsToUnavailableWhenBudgetExceeded() =
        runBlocking {
            var tick = 0L
            val fakeClock = {
                val current = tick
                tick += 2_000_000_000L
                current
            }
            WebGpuDispatcher().use { gpu ->
                val test =
                    GpuSelfTest(
                        gpuDispatcher = gpu.dispatcher,
                        clockNanos = fakeClock,
                    )
                val result = test.run()
                assertFalse(result.passed)
                assertTrue(result.gpuState is GpuState.Unavailable)
            }
        }
}
