@file:Suppress("MagicNumber", "TooManyFunctions", "LargeClass", "LongMethod", "LongParameterList")

package com.frmln.camera.gpu

import com.frmln.camera.camera.Crop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GpuResourceManagerTest {
    private val mib = MemoryBudgetPlanner.MIB
    private val largeMemory = MemoryBudgetPlanner.MemorySnapshot(1024 * mib, false)
    private val adapter =
        GpuCapabilityProfiler.AdapterIdentity("Vendor", "Arch", "Device", "Description", 1, 2, 3)
    private val identity =
        GpuCapabilityProfiler.Identity("driver-1", "os-build-1", 7, "webgpu-test")
    private val fullCaps = GpuCapabilityProfiler.Capabilities(256, 7, 16_384)
    private val portableCaps = GpuCapabilityProfiler.Capabilities(128, 3, 4096)

    private class FakeBackend(
        override val portable: Boolean,
        override var capabilities: GpuCapabilityProfiler.Capabilities,
        override var adapter: GpuCapabilityProfiler.AdapterIdentity,
    ) : RenderBackend {
        override var deviceLost: Boolean = false
        var verifyCount = 0
        var renderCount = 0
        var trimCount = 0
        var closeCount = 0
        val renderRows = mutableListOf<Int>()
        var verifyAction: () -> Unit = {}
        var renderAction: (Int) -> Unit = {}
        var lostCallback: ((String) -> Unit)? = null

        override fun verify() {
            verifyCount += 1
            verifyAction()
        }

        override fun render(
            file: File,
            dimensions: Pair<Int, Int>,
            crop: Crop,
            params: FloatArray,
            target: File,
            bandRows: Int,
            onBandProgress: (Float) -> Unit,
        ) {
            renderCount += 1
            renderRows += bandRows
            renderAction(bandRows)
        }

        override fun trim() {
            trimCount += 1
        }

        override fun close() {
            closeCount += 1
        }

        fun lose(message: String = "lost") {
            deviceLost = true
            lostCallback?.invoke(message)
        }
    }

    private inner class FakeEnvironment(
        var memory: MemoryBudgetPlanner.MemorySnapshot = largeMemory,
        var identity: GpuCapabilityProfiler.Identity = this@GpuResourceManagerTest.identity,
        var shader: String = "shader-1",
    ) : GpuEnvironment {
        val gpuBackends = mutableListOf<FakeBackend>()
        val cpuBackends = mutableListOf<FakeBackend>()
        val createdModes = mutableListOf<Boolean>()
        var tiledCaps = fullCaps
        var portableCaps = this@GpuResourceManagerTest.portableCaps
        var failCreate: (Boolean) -> Throwable? = { null }
        var gpuFactory: (Int, Boolean) -> FakeBackend = { _, portable ->
            val env = this@FakeEnvironment
            FakeBackend(portable, if (portable) env.portableCaps else env.tiledCaps, adapter)
        }
        var cpuFactory: (Int) -> FakeBackend = {
            FakeBackend(
                true,
                GpuCapabilityProfiler.Capabilities(0, 0, 0),
                GpuCapabilityProfiler.AdapterIdentity("", "", "", ""),
            )
        }

        override fun memorySnapshot(): MemoryBudgetPlanner.MemorySnapshot = memory

        override fun identity(): GpuCapabilityProfiler.Identity = identity

        override fun shaderHash(): String = shader

        override fun createGpuBackend(
            portable: Boolean,
            onDeviceLost: (String) -> Unit,
        ): RenderBackend {
            val index = gpuBackends.size
            createdModes += portable
            failCreate(portable)?.let { throw it }
            val backend = gpuFactory(index, portable)
            backend.lostCallback = onDeviceLost
            gpuBackends += backend
            return backend
        }

        override fun createCpuBackend(): RenderBackend {
            val backend = cpuFactory(cpuBackends.size)
            cpuBackends += backend
            return backend
        }
    }

    private class FakeScheduler : EvictionScheduler {
        var delayMs: Long? = null
        var block: (() -> Unit)? = null
        var cancellations = 0
        var pending = false

        override fun schedule(
            delayMs: Long,
            block: () -> Unit,
        ): () -> Unit {
            this.delayMs = delayMs
            this.block = block
            pending = true
            return {
                pending = false
                cancellations += 1
            }
        }

        fun fire() {
            pending = false
            block?.invoke()
        }
    }

    private inner class Harness(
        val env: FakeEnvironment = FakeEnvironment(),
        val store: RendererCompatibilityStore = RendererCompatibilityStore(MemoryStoreStorage()),
    ) {
        val scheduler = FakeScheduler()
        val states = mutableListOf<GpuState>()
        val logs = mutableListOf<String>()
        private var clock = 1_000L
        val manager =
            GpuResourceManager(
                environment = env,
                store = store,
                executor = GpuExecutor { it() },
                scheduler = scheduler,
                onState = { states += it },
                log = { logs += it },
                nowMs = { clock },
            )

        fun tick(ms: Long = 10L) {
            clock += ms
        }
    }

    private fun develop(
        manager: GpuResourceManager,
        width: Int = 640,
        height: Int = 480,
    ): RendererTier =
        manager.develop(
            File("raw.bin"),
            width to height,
            Crop(0, 0, width, height),
            FloatArray(100),
            File("out.jpg"),
        )

    private fun cacheKey(
        env: FakeEnvironment,
        testAdapter: GpuCapabilityProfiler.AdapterIdentity = adapter,
    ): String =
        checkNotNull(
            GpuCapabilityProfiler.cacheKey(
                testAdapter,
                env.identity(),
                env.shaderHash(),
            ),
        )

    @Test fun verifiedTiledRendererIsCachedAcrossRestart() {
        val h = Harness()
        h.manager.start()
        assertEquals(GpuState.Ready(0L, "Tiled RAW"), h.states.last())
        val first = h.env.gpuBackends.single()
        assertEquals(1, first.verifyCount)
        val key = cacheKey(h.env)
        assertEquals(RendererTier.FAST_GPU, h.store.verifiedTier(key))

        val nextEnv = FakeEnvironment()
        val next = Harness(nextEnv, h.store)
        next.manager.start()
        assertEquals(GpuState.Ready(0L, "Tiled RAW"), next.states.last())
        assertEquals(0, nextEnv.gpuBackends.single().verifyCount)
        assertEquals(0, nextEnv.cpuBackends.size)
    }

    @Test fun cacheInvalidatesOnDriverShaderOrAdapterChange() {
        val h = Harness()
        h.manager.start()
        h.manager.close()
        val baseKey = cacheKey(h.env)
        assertNotNull(h.store.verifiedTier(baseKey))

        h.env.identity = identity.copy(driverVersion = "driver-2")
        val driver = Harness(h.env, h.store)
        driver.manager.start()
        assertEquals(1, h.env.gpuBackends[1].verifyCount)
        assertNotNull(h.store.verifiedTier(cacheKey(h.env)))

        h.env.shader = "shader-2"
        val shader = Harness(h.env, h.store)
        shader.manager.start()
        assertEquals(1, h.env.gpuBackends[2].verifyCount)

        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter.copy(device = "Other"))
        }
        val device = Harness(h.env, h.store)
        device.manager.start()
        assertEquals(1, h.env.gpuBackends[3].verifyCount)
    }

    @Test fun tiledVerificationFailureFallsBackToPortable() {
        val h = Harness()
        h.env.gpuFactory = { index, portable ->
            val caps = if (portable) portableCaps else fullCaps
            val backend = FakeBackend(portable, caps, adapter)
            if (index == 0) backend.verifyAction = { error("gray mismatch") }
            backend
        }
        h.manager.start()
        assertEquals(GpuState.Ready(0L, "Portable RAW"), h.states.last())
        assertEquals(RendererTier.PORTABLE_GPU, h.store.lastTier())
        assertTrue(h.env.createdModes == listOf(false, true))
        assertEquals(1, h.env.gpuBackends[0].closeCount)
        assertEquals(1, h.env.gpuBackends[1].verifyCount)

        val nextEnv = FakeEnvironment()
        nextEnv.gpuFactory = h.env.gpuFactory
        val next = Harness(nextEnv, h.store)
        next.manager.start()
        assertEquals(GpuState.Ready(0L, "Portable RAW"), next.states.last())
        assertEquals(listOf(true), nextEnv.createdModes)
        assertEquals(0, nextEnv.gpuBackends.single().verifyCount)
    }

    @Test fun bothGpuTiersFailingPinsCpuFallback() {
        val h = Harness()
        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                verifyAction = { error("verify fail") }
            }
        }
        h.manager.start()
        assertEquals(GpuState.Ready(0L, "CPU RAW"), h.states.last())
        assertEquals(RendererTier.CPU_FALLBACK, h.store.lastTier())
        assertEquals(1, h.env.cpuBackends.single().verifyCount)
        assertEquals(1, h.env.gpuBackends[0].closeCount)
        assertEquals(1, h.env.gpuBackends[1].closeCount)

        val nextEnv = FakeEnvironment()
        nextEnv.gpuFactory = h.env.gpuFactory
        val next = Harness(nextEnv, h.store)
        next.manager.start()
        assertEquals(GpuState.Ready(0L, "CPU RAW"), next.states.last())
        assertTrue(nextEnv.createdModes.isEmpty())
        assertEquals(1, nextEnv.cpuBackends.single().verifyCount)
    }

    @Test fun capabilityPrefilterSkipsWithoutRecordingFailure() {
        val h = Harness()
        h.env.tiledCaps = portableCaps
        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else portableCaps, adapter)
        }
        h.manager.start()
        assertEquals(GpuState.Ready(0L, "Portable RAW"), h.states.last())
        assertEquals(0, h.env.gpuBackends[0].verifyCount)
        assertEquals(1, h.env.gpuBackends[0].closeCount)
        assertEquals(RendererTier.PORTABLE_GPU, h.store.lastTier())
    }

    @Test fun manualRetestClearsCpuPreferenceAndRecoversTiled() {
        val h = Harness()
        var failing = true
        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                verifyAction = { if (failing) error("gpu down") }
            }
        }
        h.manager.start()
        assertEquals(RendererTier.CPU_FALLBACK, h.store.lastTier())

        failing = false
        h.manager.retest()
        assertEquals(GpuState.Ready(0L, "Tiled RAW"), h.states.last())
        assertEquals(RendererTier.FAST_GPU, h.store.lastTier())
        assertNotNull(h.store.verifiedTier(cacheKey(h.env)))
    }

    @Test fun renderFailureInvalidatesRecreatesAndRetriesAt128() {
        val h = Harness()
        h.env.gpuFactory = { index, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                if (index == 0) renderAction = { error("band OOM") }
            }
        }
        h.manager.start()
        val tier = develop(h.manager, 2048, 1024)
        assertEquals(RendererTier.FAST_GPU, tier)
        assertEquals(2, h.env.gpuBackends.size)
        val first = h.env.gpuBackends[0]
        val second = h.env.gpuBackends[1]
        assertEquals(listOf(256), first.renderRows)
        assertEquals(1, first.closeCount)
        assertEquals(1, second.verifyCount)
        assertEquals(listOf(128), second.renderRows)
        assertEquals(RendererTier.FAST_GPU, h.store.lastTier())
        assertEquals(RendererTier.FAST_GPU, h.store.verifiedTier(cacheKey(h.env)))

        assertEquals(RendererTier.FAST_GPU, develop(h.manager, 2048, 1024))
        assertEquals(listOf(128, 256), second.renderRows)
        assertEquals(1, second.verifyCount)
    }

    @Test fun retryAt64StepsDownTo32OnFailure() {
        val h = Harness()
        val budget = 9_400_000L
        h.env.memory =
            MemoryBudgetPlanner.MemorySnapshot(
                MemoryBudgetPlanner.NORMAL_HEADROOM_BYTES + budget,
                false,
            )
        h.env.gpuFactory = { index, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                if (index == 0) renderAction = { error("band OOM") }
            }
        }
        h.manager.start()
        assertEquals(RendererTier.FAST_GPU, develop(h.manager, 512, 64))
        assertEquals(listOf(64), h.env.gpuBackends[0].renderRows)
        assertEquals(listOf(32), h.env.gpuBackends[1].renderRows)
    }

    @Test fun retryFailureFallsBackToCpuAndDemotesTier() {
        val h = Harness()
        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                if (!portable) renderAction = { error("render fail") }
            }
        }
        h.manager.start()
        assertEquals(RendererTier.CPU_FALLBACK, develop(h.manager))
        assertEquals(1, h.env.cpuBackends.single().renderCount)
        assertEquals(RendererTier.PORTABLE_GPU, h.store.lastTier())
        assertEquals(1, h.env.gpuBackends[0].closeCount)
        assertEquals(1, h.env.gpuBackends[1].closeCount)
        assertEquals(GpuState.Ready(0L, "Portable RAW"), h.states.last())
    }

    @Test fun retryVerificationFailureAcrossTiersPinsCpu() {
        val h = Harness()
        h.env.gpuFactory = { index, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                if (index == 0) {
                    renderAction = { error("render fail") }
                } else {
                    verifyAction = { error("verify fail") }
                }
            }
        }
        h.manager.start()
        assertEquals(RendererTier.CPU_FALLBACK, develop(h.manager))
        assertEquals(RendererTier.CPU_FALLBACK, h.store.lastTier())
        assertEquals(1, h.env.cpuBackends.single().renderCount)
        assertEquals(GpuState.Ready(0L, "CPU RAW"), h.states.last())
    }

    @Test fun budgetPreflightUsesCpuWithoutTouchingGpuOrState() {
        val h = Harness()
        h.manager.start()
        val gpu = h.env.gpuBackends.single()
        val statesBefore = h.states.toList()
        h.env.memory = MemoryBudgetPlanner.MemorySnapshot(32 * mib, false)
        assertEquals(RendererTier.CPU_FALLBACK, develop(h.manager))
        assertEquals(1, h.env.cpuBackends.single().renderCount)
        assertEquals(0, gpu.renderCount)
        assertEquals(0, gpu.closeCount)
        assertEquals(0, gpu.trimCount)
        assertEquals(statesBefore, h.states)
        assertEquals(RendererTier.FAST_GPU, h.store.lastTier())

        h.env.memory = largeMemory
        assertEquals(RendererTier.FAST_GPU, develop(h.manager))
        assertEquals(1, gpu.renderCount)
        assertEquals(1, h.env.gpuBackends.size)
    }

    @Test fun idleDeviceLossRecordsFailureAndReprobes() {
        val h = Harness()
        h.manager.start()
        val first = h.env.gpuBackends[0]
        first.lose("gone")
        assertEquals(1, first.closeCount)
        assertEquals(2, h.env.gpuBackends.size)
        assertEquals(1, h.env.gpuBackends[1].verifyCount)
        assertEquals(RendererTier.FAST_GPU, h.store.lastTier())
        assertEquals(GpuState.Ready(0L, "Tiled RAW"), h.states.last())

        first.lostCallback?.invoke("stale")
        assertEquals(2, h.env.gpuBackends.size)
        assertEquals(0, h.env.gpuBackends[1].closeCount)
    }

    @Test fun deviceLostDuringRenderTriggersRetryInsteadOfMidRenderClose() {
        val h = Harness()
        var closedDuringCallback = true
        h.env.gpuFactory = { index, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                if (index == 0) {
                    renderAction = {
                        deviceLost = true
                        lostCallback?.invoke("mid-render")
                        closedDuringCallback = closeCount > 0
                    }
                }
            }
        }
        h.manager.start()
        assertEquals(RendererTier.FAST_GPU, develop(h.manager))
        assertFalse(closedDuringCallback)
        assertEquals(listOf(256), h.env.gpuBackends[0].renderRows)
        assertEquals(1, h.env.gpuBackends[0].closeCount)
        assertEquals(listOf(128), h.env.gpuBackends[1].renderRows)
    }

    @Test fun backgroundEvictionRunsAfter30sAndDefersWhileRendering() {
        val h = Harness()
        h.manager.start()
        val gpu = h.env.gpuBackends.single()
        h.manager.onBackground()
        assertEquals(30_000L, h.scheduler.delayMs)
        h.scheduler.fire()
        assertEquals(1, gpu.closeCount)

        h.manager.onForeground()
        assertEquals(2, h.env.gpuBackends.size)
        assertEquals(GpuState.Ready(0L, "Tiled RAW"), h.states.last())
        h.manager.close()

        val active = Harness()
        var closedDuringEvent = true
        active.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                renderAction = {
                    active.manager.onBackground()
                    active.scheduler.fire()
                    closedDuringEvent = closeCount > 0
                }
            }
        }
        active.manager.start()
        assertEquals(RendererTier.FAST_GPU, develop(active.manager))
        assertFalse(closedDuringEvent)
        assertEquals(1, active.env.gpuBackends.single().closeCount)
    }

    @Test fun foregroundRejectsStaleScheduledEvictionToken() {
        val h = Harness()
        h.manager.start()
        val gpu = h.env.gpuBackends.single()
        h.manager.onBackground()
        h.manager.onForeground()
        assertTrue(h.scheduler.cancellations >= 1)
        h.scheduler.fire()
        assertEquals(0, gpu.closeCount)
        assertEquals(1, h.env.gpuBackends.size)
        assertEquals(GpuState.Ready(0L, "Tiled RAW"), h.states.last())
    }

    @Test fun trimMemoryTrimsIdleDefersDuringRenderAndEvictsAtComplete() {
        val h = Harness()
        h.manager.start()
        val gpu = h.env.gpuBackends.single()
        h.manager.onTrimMemory(10)
        assertEquals(1, gpu.trimCount)
        assertEquals(0, gpu.closeCount)

        var trimSeenInRender = -1
        gpu.renderAction = {
            h.manager.onTrimMemory(10)
            trimSeenInRender = gpu.trimCount
        }
        assertEquals(RendererTier.FAST_GPU, develop(h.manager))
        assertEquals(1, trimSeenInRender)
        assertEquals(2, gpu.trimCount)

        h.manager.onTrimMemory(80)
        assertEquals(3, gpu.trimCount)
        assertEquals(1, gpu.closeCount)
    }

    @Test fun trimCompleteDuringRenderEvictsAfterDrain() {
        val h = Harness()
        var closedDuringRender = true
        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                renderAction = {
                    h.manager.onTrimMemory(80)
                    closedDuringRender = closeCount > 0
                }
            }
        }
        h.manager.start()
        assertEquals(RendererTier.FAST_GPU, develop(h.manager))
        assertFalse(closedDuringRender)
        val gpu = h.env.gpuBackends.single()
        assertEquals(1, gpu.closeCount)
        assertEquals(1, gpu.trimCount)
    }

    @Test fun closeReleasesGpuAndCpuBackendsAndIgnoresLateEvents() {
        val h = Harness()
        h.manager.start()
        val gpu = h.env.gpuBackends.single()
        h.manager.onBackground()
        h.manager.close()
        assertEquals(1, gpu.closeCount)
        assertTrue(h.scheduler.cancellations >= 1)
        gpu.lostCallback?.invoke("late")
        h.manager.onForeground()
        h.manager.close()
        assertEquals(1, h.env.gpuBackends.size)
        assertEquals(1, gpu.closeCount)

        val cpu = Harness()
        cpu.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                verifyAction = { error("gpu dead") }
            }
        }
        cpu.manager.start()
        assertEquals(RendererTier.CPU_FALLBACK, cpu.store.lastTier())
        cpu.manager.close()
        assertEquals(1, cpu.env.cpuBackends.single().closeCount)
    }

    @Test fun cpuVerificationFailureReportsUnavailable() {
        val h = Harness()
        h.env.gpuFactory = { _, portable ->
            FakeBackend(portable, if (portable) portableCaps else fullCaps, adapter).apply {
                verifyAction = { error("gpu dead") }
            }
        }
        h.env.cpuFactory = {
            FakeBackend(true, GpuCapabilityProfiler.Capabilities(0, 0, 0), adapter).apply {
                verifyAction = { error("cpu verify failed with a very long diagnostic message") }
            }
        }
        h.manager.start()
        val state = h.states.last()
        assertTrue(state is GpuState.Unavailable)
        val reason = (state as GpuState.Unavailable).reason
        assertTrue(reason.length <= 48)
    }
}
