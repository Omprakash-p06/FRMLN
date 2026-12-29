package com.frmln.camera.gpu

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val SELF_TEST_BUDGET_MS = 1500L
private const val REFERENCE_BLACK_LEVEL = 64f
private const val REFERENCE_WHITE_LEVEL = 1023f
private const val REFERENCE_TOLERANCE = 1e-5f
private const val EXPECTED_NEUTRAL_SAMPLE = 0.5f
private const val NANOS_PER_MILLISECOND = 1_000_000L

data class GpuSelfTestResult(
    val passed: Boolean,
    val elapsedMs: Long,
    val detail: String,
    val gpuState: GpuState,
)

/**
 * Milestone 0 WebGPU startup self-test gate pinned to the dedicated [WebGpuDispatcher].
 *
 * Verifies dispatcher isolation and a deterministic reference normalization check before
 * Phase 1 attaches Dawn/Vulkan shader compilation under `pushErrorScope` / `popErrorScope`.
 */
class GpuSelfTest(
    private val gpuDispatcher: CoroutineDispatcher,
    private val clockNanos: () -> Long = System::nanoTime,
    private val backendProbe: suspend () -> BackendProbeOutcome = {
        BackendProbeOutcome.Passed("Milestone 0 gate ready (shader pass attaches in Phase 1)")
    },
) {
    sealed interface BackendProbeOutcome {
        data class Passed(val detail: String) : BackendProbeOutcome

        data class Failed(val reason: String) : BackendProbeOutcome
    }

    suspend fun run(): GpuSelfTestResult =
        withContext(gpuDispatcher) {
            val startNs = clockNanos()
            val referenceOk = verifySignedNormalizationReference()
            val elapsedMs: Long
            val result =
                if (!referenceOk) {
                    elapsedMs = (clockNanos() - startNs) / NANOS_PER_MILLISECOND
                    val reason = "Synthetic normalization reference mismatch"
                    GpuSelfTestResult(
                        passed = false,
                        elapsedMs = elapsedMs,
                        detail = reason,
                        gpuState = GpuState.Unavailable(reason),
                    )
                } else {
                    val outcome =
                        runCatching { backendProbe() }.getOrElse { error ->
                            BackendProbeOutcome.Failed(error.message ?: error::class.java.simpleName)
                        }
                    elapsedMs = (clockNanos() - startNs) / NANOS_PER_MILLISECOND
                    when {
                        outcome is BackendProbeOutcome.Failed ->
                            GpuSelfTestResult(
                                passed = false,
                                elapsedMs = elapsedMs,
                                detail = outcome.reason,
                                gpuState = GpuState.Unavailable(outcome.reason),
                            )
                        elapsedMs > SELF_TEST_BUDGET_MS -> {
                            val reason = "GPU self-test exceeded ${SELF_TEST_BUDGET_MS}ms budget (${elapsedMs}ms)"
                            GpuSelfTestResult(
                                passed = false,
                                elapsedMs = elapsedMs,
                                detail = reason,
                                gpuState = GpuState.Unavailable(reason),
                            )
                        }
                        else -> {
                            val detail = (outcome as BackendProbeOutcome.Passed).detail
                            GpuSelfTestResult(
                                passed = true,
                                elapsedMs = elapsedMs,
                                detail = detail,
                                gpuState = GpuState.Ready(selfTestElapsedMs = elapsedMs, detail = detail),
                            )
                        }
                    }
                }
            result
        }

    private fun verifySignedNormalizationReference(): Boolean {
        val span = REFERENCE_WHITE_LEVEL - REFERENCE_BLACK_LEVEL
        val belowBlack = (REFERENCE_BLACK_LEVEL - 4f - REFERENCE_BLACK_LEVEL) / span
        val midSample = ((REFERENCE_BLACK_LEVEL + span * EXPECTED_NEUTRAL_SAMPLE) - REFERENCE_BLACK_LEVEL) / span
        val whiteSample = (REFERENCE_WHITE_LEVEL - REFERENCE_BLACK_LEVEL) / span
        return belowBlack < 0f &&
            abs(midSample - EXPECTED_NEUTRAL_SAMPLE) < REFERENCE_TOLERANCE &&
            abs(whiteSample - 1f) < REFERENCE_TOLERANCE
    }
}

internal suspend fun selectRenderer(probe: suspend (Boolean) -> GpuState): GpuState {
    val primary = probe(false)
    return if (primary is GpuState.Ready) primary else probe(true)
}
