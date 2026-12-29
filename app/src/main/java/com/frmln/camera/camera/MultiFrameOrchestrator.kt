package com.frmln.camera.camera

import com.frmln.camera.ui.CameraUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Coordinates sequential AEB brackets and intervalometer capture loops without bloating [CameraViewModel].
 */
internal class MultiFrameOrchestrator(
    private val scope: CoroutineScope,
    private val currentState: () -> CameraUiState,
    private val updateState: ((CameraUiState) -> CameraUiState) -> Unit,
    private val applyCameraState: (CameraUiState) -> Unit,
    private val fireCapture: (CameraUiState?, String?, Int?) -> Unit,
) {
    private val intervalometer = IntervalometerController()
    private var intervalJob: Job? = null
    private var aebJob: Job? = null

    fun isIntervalRunning(): Boolean = intervalometer.isRunning()

    fun cancelAll() {
        stopIntervalometer()
        aebJob?.cancel()
        aebJob = null
        updateState { it.copy(aebStatusLabel = "") }
    }

    fun startOrStopIntervalometer(
        intervalSeconds: Int,
        totalShots: Int,
    ) {
        if (intervalometer.isRunning()) {
            stopIntervalometer()
            return
        }
        aebJob?.cancel()
        val config = IntervalometerController.Config(intervalSeconds, totalShots)
        val status = intervalometer.start(config)
        updateState {
            it.copy(
                aebEnabled = false,
                intervalRunning = true,
                intervalStatusLabel = status.label,
                notice = status.label,
                panel = "",
            )
        }
        intervalJob?.cancel()
        intervalJob = scope.launch { runIntervalLoop() }
    }

    private suspend fun runIntervalLoop() {
        var nextDelay = intervalometer.nextDelayMs(currentState().busy)
        while (nextDelay != null) {
            if (nextDelay > 0L) {
                delay(nextDelay)
            } else {
                fireCapture(null, null, null)
                val updated = intervalometer.markShotDispatched()
                updateState {
                    it.copy(
                        intervalRunning = updated.running,
                        intervalStatusLabel = updated.label,
                        notice = if (updated.running) updated.label else "Interval complete",
                    )
                }
            }
            nextDelay = intervalometer.nextDelayMs(currentState().busy)
        }
    }

    fun stopIntervalometer() {
        intervalJob?.cancel()
        intervalJob = null
        if (intervalometer.isRunning()) {
            intervalometer.stop()
        }
        updateState { it.copy(intervalRunning = false, intervalStatusLabel = "") }
    }

    fun runAebBracket() {
        val base = currentState()
        if (!base.isShutterEnabled || aebJob?.isActive == true) return
        val steps = MultiFrameController.planBracket(base)
        val baseStamp = SimpleDateFormat("yyMMdd_HHmmss_SSS", Locale.US).format(Date())
        aebJob =
            scope.launch {
                try {
                    steps.forEachIndexed { idx, step ->
                        updateState { it.copy(aebStatusLabel = "AEB ${idx + 1}/${steps.size}") }
                        applyCameraState(step.state)
                        if (idx > 0) delay(AEB_SETTLE_DELAY_MS)
                        fireCapture(step.state.copy(busy = false), baseStamp, step.offsetEv)
                        awaitIdle()
                    }
                } finally {
                    applyCameraState(base.copy(busy = false))
                    updateState { it.copy(aebStatusLabel = "", notice = "AEB 3-shot saved") }
                }
            }
    }

    private suspend fun awaitIdle() {
        var waited = 0L
        while (currentState().busy && waited < AEB_SHOT_TIMEOUT_MS) {
            delay(AEB_BUSY_POLL_MS)
            waited += AEB_BUSY_POLL_MS
        }
    }

    private companion object {
        const val AEB_SETTLE_DELAY_MS = 240L
        const val AEB_BUSY_POLL_MS = 60L
        const val AEB_SHOT_TIMEOUT_MS = 6_000L
    }
}
