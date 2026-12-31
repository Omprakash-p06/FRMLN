@file:Suppress("MagicNumber")

package com.frmln.camera.gpu

import com.frmln.camera.camera.Crop
import java.io.File
import kotlin.math.min

private const val RETRY_MAX_ROWS = 128
private const val FORCE_CPU_MAX_FAILURES = 6
const val TRIM_COMPLETE_LEVEL = 80

/**
 * Owns GPU and fallback CPU renderer lifecycles on the dedicated WebGPU thread.
 *
 * Startup selects a renderer from the persisted compatibility verdict, verifies it with the
 * pixel self-test, and prefilters adapter limits. Runtime failures release the failed backend,
 * clear verified verdicts, retry once at a smaller band, and fall back to a bounded CPU renderer
 * while preserving RAW output. All lifecycle entry points are serialized on the GPU executor.
 */
@Suppress("TooManyFunctions", "LongParameterList", "CyclomaticComplexMethod", "ReturnCount")
class GpuResourceManager(
    private val environment: GpuEnvironment,
    private val store: RendererCompatibilityStore,
    private val executor: GpuExecutor,
    private val scheduler: EvictionScheduler,
    private val onState: (GpuState) -> Unit = {},
    private val log: (String) -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private data class Created(
        val backend: RenderBackend,
        val token: Long,
    )

    private val policy = GpuLifecyclePolicy()
    private var backend: RenderBackend? = null
    private var backendTier: RendererTier? = null
    private var cpuBackend: RenderBackend? = null
    private var activeGeneration = 0L
    private var tokenSeq = 0L
    private var evictionCancel: (() -> Unit)? = null
    private var hardTrimPending = false
    private var closed = false

    /** Synchronous GPU-thread entry point that probes the preferred renderer. */
    fun upscale(
        source: android.graphics.Bitmap,
        target: android.graphics.Bitmap,
        strength: Float,
    ): Boolean {
        start()
        val current = backend as? BandedDevelopEngine ?: return false
        val plan =
            MemoryBudgetPlanner.plan(
                target.width, target.height, current.portable, 32L, environment.memorySnapshot(), 128,
            ) ?: return false
        return runCatching {
            current.upscale(source, target, plan.rows, strength)
            true
        }.onFailure { android.util.Log.w("FRMLN", "Upscale fallback", it) }.getOrDefault(false)
    }

    fun start() {
        if (closed) return
        if (backend != null || cpuBackend != null) return
        emit(GpuState.Testing)
        probe()
    }

    /** Manual retest from Settings: clears verdicts, releases resources and re-probes FAST GPU. */
    fun retest() {
        if (closed) return
        cancelEviction()
        closeBackend()
        hardTrimPending = false
        store.reset()
        policy.onForeground()
        emit(GpuState.Testing)
        probe()
    }

    /**
     * Develops one RAW capture to [target]. Returns the renderer tier that produced the file.
     * A budget or capability pre-flight rejection renders this capture on CPU without disturbing
     * the verified GPU backend; a runtime GPU failure is retried once at a reduced band.
     */
    @Suppress("LongMethod", "ComplexCondition")
    fun develop(
        file: File,
        dimensions: Pair<Int, Int>,
        crop: Crop,
        params: FloatArray,
        target: File,
        onProgress: (Float) -> Unit = {},
    ): RendererTier {
        check(!closed) { "Renderer manager closed" }
        policy.beginRender()
        val trail =
            Trail(
                file = file,
                dimensions = dimensions,
                crop = crop,
                params = params,
                target = target,
                onProgress = onProgress,
            )
        val tier =
            try {
                if (backend == null) probe()
                val active = backend
                if (active == null) {
                    renderCpu(trail, announce = false)
                } else {
                    val currentTier = backendTier ?: tierOf(active)
                    val paramBytes = params.size * 4L
                    val snapshot = environment.memorySnapshot()
                    val plan = planFor(active, currentTier, trail.dimensions, paramBytes, snapshot)
                    if (plan == null) {
                        log("${currentTier.name} budget/capability pre-flight rejected; CPU for capture")
                        renderCpu(trail, announce = false)
                    } else {
                        renderGpu(active, currentTier, plan.rows, trail)
                    }
                }
            } finally {
                finishRender()
            }
        if (!closed && backend == null && tier == RendererTier.CPU_FALLBACK &&
            store.lastTier() != RendererTier.CPU_FALLBACK && !policy.inBackground
        ) {
            probe()
        }
        return tier
    }

    private class Trail(
        val file: File,
        val dimensions: Pair<Int, Int>,
        val crop: Crop,
        val params: FloatArray,
        val target: File,
        val onProgress: (Float) -> Unit,
    )

    fun onBackground() {
        executor.execute {
            if (closed) return@execute
            val token = policy.onBackground()
            cancelEviction()
            evictionCancel =
                scheduler.schedule(BACKGROUND_EVICTION_DELAY_MS) {
                    executor.execute { onEvictionDue(token) }
                }
        }
    }

    fun onForeground() {
        executor.execute {
            if (closed) return@execute
            cancelEviction()
            policy.onForeground()
            if (backend == null) probe()
        }
    }

    fun onTrimMemory(level: Int) {
        executor.execute {
            if (closed) return@execute
            val idle = policy.requestTrim()
            if (idle) {
                applyCleanup(policy.onRenderEnded())
                if (level >= TRIM_COMPLETE_LEVEL) {
                    hardTrimPending = false
                    cancelEviction()
                    closeBackend()
                }
            } else if (level >= TRIM_COMPLETE_LEVEL) {
                hardTrimPending = true
            }
        }
    }

    fun onDeviceLost(message: String) {
        val token = activeGeneration
        executor.execute { handleDeviceLost(token, message) }
    }

    override fun close() {
        if (closed) return
        closed = true
        cancelEviction()
        closeBackend()
        val cpu = cpuBackend
        cpuBackend = null
        if (cpu != null) runCatching { cpu.close() }
    }

    private fun probe() {
        val started = nowMs()
        val preferred = store.lastTier()
        if (preferred == RendererTier.CPU_FALLBACK) {
            activateCpu()
            return
        }
        for (tier in tiersFor(preferred)) {
            val created = tryCreate(tier) ?: continue
            activateGpu(created, tier, started)
            return
        }
        forceCpuPreference()
        activateCpu()
    }

    private fun tiersFor(preferred: RendererTier): List<RendererTier> =
        when (preferred) {
            RendererTier.FAST_GPU -> listOf(RendererTier.FAST_GPU, RendererTier.PORTABLE_GPU)
            RendererTier.PORTABLE_GPU -> listOf(RendererTier.PORTABLE_GPU)
            RendererTier.CPU_FALLBACK -> emptyList()
        }

    @Suppress("ReturnCount")
    private fun tryCreate(
        tier: RendererTier,
        resetFailures: Boolean = true,
    ): Created? {
        val portable = tier.portable()
        val token = ++tokenSeq
        val candidate =
            runCatching {
                environment.createGpuBackend(portable) { message ->
                    executor.execute { handleDeviceLost(token, message) }
                }
            }.getOrElse { error ->
                log("${tier.name} create failed: ${error.message}")
                store.recordFailure()
                return null
            }
        val supported =
            if (portable) candidate.capabilities.supportsPortable() else candidate.capabilities.supportsTiled()
        if (!supported) {
            log("${tier.name} rejected by adapter limit pre-filter")
            runCatching { candidate.close() }
            return null
        }
        val key = cacheKey(candidate)
        if (key != null && store.verifiedTier(key) == tier && !candidate.deviceLost) {
            log("${tier.name} verified cache hit")
            store.recordSuccess()
            return Created(candidate, token)
        }
        val verified =
            runCatching {
                candidate.verify()
                if (candidate.deviceLost) error("Device lost during verify")
            }
        if (verified.isFailure) {
            log("${tier.name} verify failed: ${verified.exceptionOrNull()?.message}")
            runCatching { candidate.close() }
            store.recordFailure()
            return null
        }
        if (key != null) {
            store.storeVerified(key, tier, nowMs(), resetFailures)
        } else if (resetFailures) {
            store.recordSuccess()
        }
        return Created(candidate, token)
    }

    private fun cacheKey(candidate: RenderBackend): String? =
        runCatching {
            GpuCapabilityProfiler.cacheKey(candidate.adapter, environment.identity(), environment.shaderHash())
        }.getOrNull()

    private fun activateGpu(
        created: Created,
        tier: RendererTier,
        started: Long,
    ) {
        closeBackend()
        backend = created.backend
        backendTier = tier
        activeGeneration = created.token
        val elapsed = (nowMs() - started).coerceAtLeast(0L)
        log("${tier.name} ready in ${elapsed}ms")
        emit(GpuState.Ready(elapsed, tier.label))
    }

    private fun activateCpu() {
        activeGeneration = 0L
        val result = runCatching { getOrCreateCpu() }
        if (result.isSuccess) {
            log("CPU_RAW ready")
            emit(GpuState.Ready(0L, RendererTier.CPU_FALLBACK.label))
        } else {
            val reason = result.exceptionOrNull()?.message ?: "CPU renderer unavailable"
            log("CPU renderer unavailable: $reason")
            emit(GpuState.Unavailable(reason.take(48)))
        }
    }

    private fun getOrCreateCpu(): RenderBackend {
        cpuBackend?.let { return it }
        val created = environment.createCpuBackend()
        created.verify()
        cpuBackend = created
        return created
    }

    private fun closeBackend() {
        activeGeneration = 0L
        val old = backend
        backend = null
        backendTier = null
        if (old != null) {
            runCatching { old.close() }.onFailure { log("backend close failed: ${it.message}") }
        }
    }

    private fun forceCpuPreference() {
        var guard = 0
        while (store.lastTier() != RendererTier.CPU_FALLBACK && guard < FORCE_CPU_MAX_FAILURES) {
            store.recordFailure()
            guard += 1
        }
    }

    @Suppress("ReturnCount")
    private fun renderGpu(
        active: RenderBackend,
        tier: RendererTier,
        rows: Int,
        trail: Trail,
    ): RendererTier {
        val attempt =
            runCatching {
                active.render(
                    trail.file,
                    trail.dimensions,
                    trail.crop,
                    trail.params,
                    trail.target,
                    rows,
                    trail.onProgress,
                )
                if (active.deviceLost) error("Device lost during render")
            }
        if (attempt.isSuccess) {
            store.recordSuccess()
            return tier
        }
        log("${tier.name} render failed: ${attempt.exceptionOrNull()?.message}")
        closeBackend()
        store.recordFailure()
        val retryCap = if (rows > RETRY_MAX_ROWS) RETRY_MAX_ROWS else MemoryBudgetPlanner.nextSmaller(rows)
        if (retryCap == null) {
            store.recordFailure()
            return renderCpu(trail, announce = true)
        }
        return retryGpu(retryCap, trail)
    }

    @Suppress("ReturnCount")
    private fun retryGpu(
        cap: Int,
        trail: Trail,
    ): RendererTier {
        val started = nowMs()
        val paramBytes = trail.params.size * 4L
        val snapshot = environment.memorySnapshot()
        var retried: Pair<Created, RendererTier>? = null
        for (tier in tiersFor(store.lastTier())) {
            val created = tryCreate(tier, resetFailures = false)
            if (created != null) {
                val plan = planFor(created.backend, tier, trail.dimensions, paramBytes, snapshot, cap)
                if (plan != null) {
                    retried = created to tier
                    break
                }
                runCatching { created.backend.close() }
            }
        }
        val chosen = retried
        if (chosen == null) {
            forceCpuPreference()
            return renderCpu(trail, announce = true)
        }
        val (created, tier) = chosen
        activateGpu(created, tier, started)
        val attempt =
            runCatching {
                created.backend.render(
                    trail.file,
                    trail.dimensions,
                    trail.crop,
                    trail.params,
                    trail.target,
                    cap,
                    trail.onProgress,
                )
                if (created.backend.deviceLost) error("Device lost during retry")
            }
        if (attempt.isSuccess) {
            store.recordSuccess()
            return tier
        }
        log("${tier.name} retry render failed: ${attempt.exceptionOrNull()?.message}")
        closeBackend()
        store.recordFailure()
        return renderCpu(trail, announce = true)
    }

    private fun renderCpu(
        trail: Trail,
        announce: Boolean,
    ): RendererTier {
        val cpu = getOrCreateCpu()
        cpu.render(
            trail.file,
            trail.dimensions,
            trail.crop,
            trail.params,
            trail.target,
            CpuDevelopKernel.BAND_ROWS,
            trail.onProgress,
        )
        if (announce) emit(GpuState.Ready(0L, RendererTier.CPU_FALLBACK.label))
        return RendererTier.CPU_FALLBACK
    }

    private fun planFor(
        active: RenderBackend,
        tier: RendererTier,
        dimensions: Pair<Int, Int>,
        paramBytes: Long,
        snapshot: MemoryBudgetPlanner.MemorySnapshot,
        maxRows: Int = Int.MAX_VALUE,
    ): MemoryBudgetPlanner.BandPlan? {
        val (width, height) = dimensions
        val portable = tier.portable()
        val caps = active.capabilities
        if (portable && !caps.supportsPortable()) return null
        if (!portable && !caps.supportsTiled()) return null
        val plan =
            MemoryBudgetPlanner.plan(width, height, portable, paramBytes, snapshot, maxRows)
                ?: return null
        if (caps.supportsBand(width, plan.rows, paramBytes)) return plan
        val capped = min(maxRows, plan.rows)
        val row =
            MemoryBudgetPlanner.BAND_LADDER
                .filter { it <= capped }
                .firstOrNull { caps.supportsBand(width, it, paramBytes) }
                ?: return null
        return MemoryBudgetPlanner.BandPlan(row, plan.estimatedBytes, plan.budgetBytes)
    }

    private fun finishRender() {
        applyCleanup(policy.onRenderEnded())
        if (policy.activeRenders == 0 && hardTrimPending) {
            hardTrimPending = false
            cancelEviction()
            closeBackend()
        }
    }

    private fun applyCleanup(cleanup: DeferredCleanup) {
        when (cleanup) {
            DeferredCleanup.TRIM -> backend?.trim()
            DeferredCleanup.EVICT -> {
                cancelEviction()
                closeBackend()
            }
            DeferredCleanup.NONE -> Unit
        }
    }

    private fun onEvictionDue(token: Long) {
        if (closed) return
        if (policy.onEvictionDue(token)) {
            log("idle backend evicted")
            cancelEviction()
            closeBackend()
        }
    }

    private fun handleDeviceLost(
        token: Long,
        message: String,
    ) {
        if (closed) return
        if (token == 0L || token != activeGeneration) {
            log("stale device-lost callback ignored")
            return
        }
        if (policy.activeRenders > 0) {
            log("device lost during active render: $message")
            return
        }
        log("idle device lost: $message")
        closeBackend()
        store.recordFailure()
        if (!policy.inBackground) probe()
    }

    private fun cancelEviction() {
        evictionCancel?.invoke()
        evictionCancel = null
    }

    private fun tierOf(active: RenderBackend): RendererTier =
        if (active.portable) RendererTier.PORTABLE_GPU else RendererTier.FAST_GPU

    private fun emit(state: GpuState) {
        runCatching { onState(state) }
    }
}
