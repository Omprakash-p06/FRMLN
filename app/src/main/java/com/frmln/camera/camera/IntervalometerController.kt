package com.frmln.camera.camera

import android.os.SystemClock

/**
 * Drift-corrected intervalometer scheduler (SRS §10.7) with injectable clock for deterministic JVM tests.
 */
class IntervalometerController(
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    companion object {
        const val MIN_INTERVAL_SEC = 1
        const val MAX_INTERVAL_SEC = 3600
        const val MIN_SHOTS = 1
        const val MAX_SHOTS = 999
        const val DEFAULT_INTERVAL_SEC = 5
        const val DEFAULT_SHOTS = 10
        private const val MS_PER_SECOND = 1000L
        private const val BUSY_POLL_DELAY_MS = 50L
    }

    data class Config(
        val intervalSeconds: Int = DEFAULT_INTERVAL_SEC,
        val totalShots: Int = DEFAULT_SHOTS,
    ) {
        fun clamped(): Config =
            Config(
                intervalSeconds = intervalSeconds.coerceIn(MIN_INTERVAL_SEC, MAX_INTERVAL_SEC),
                totalShots = totalShots.coerceIn(MIN_SHOTS, MAX_SHOTS),
            )
    }

    data class Status(
        val running: Boolean = false,
        val intervalSeconds: Int = DEFAULT_INTERVAL_SEC,
        val completedShots: Int = 0,
        val totalShots: Int = DEFAULT_SHOTS,
        val nextShotAtMs: Long = 0L,
    ) {
        val label: String
            get() =
                if (!running) {
                    ""
                } else {
                    val current = (completedShots + 1).coerceAtMost(totalShots)
                    "INT ${intervalSeconds}s · %02d/%02d".format(current, totalShots)
                }
    }

    private var activeConfig = Config()
    private var anchorMs = 0L
    private var firedCount = 0
    private var running = false

    fun start(config: Config): Status {
        val clean = config.clamped()
        activeConfig = clean
        anchorMs = clockMs()
        firedCount = 0
        running = true
        return currentStatus()
    }

    fun stop(): Status {
        running = false
        return currentStatus()
    }

    fun isRunning(): Boolean = running

    fun currentStatus(): Status {
        val intervalMs = activeConfig.intervalSeconds * MS_PER_SECOND
        val nextAt = if (running) anchorMs + firedCount * intervalMs else 0L
        return Status(
            running = running,
            intervalSeconds = activeConfig.intervalSeconds,
            completedShots = firedCount,
            totalShots = activeConfig.totalShots,
            nextShotAtMs = nextAt,
        )
    }

    /**
     * Returns milliseconds to wait until the next shot, or `null` if stopped/completed.
     * If a previous shot delayed execution past `t_n`, fires immediately (`0 ms`) and shifts
     * subsequent anchor by the observed overrun so shots never overlap or pile up.
     */
    fun nextDelayMs(isCameraBusy: Boolean): Long? {
        if (!running || firedCount >= activeConfig.totalShots) {
            running = false
            return null
        }
        val now = clockMs()
        val intervalMs = activeConfig.intervalSeconds * MS_PER_SECOND
        val scheduledAt = anchorMs + firedCount * intervalMs
        val remaining = scheduledAt - now
        return when {
            remaining > 0L -> remaining
            isCameraBusy -> BUSY_POLL_DELAY_MS
            else -> 0L
        }
    }

    /**
     * Marks a shot as dispatched at the current clock time, shifting future anchor if delayed.
     */
    fun markShotDispatched(): Status {
        if (!running) return currentStatus()
        val now = clockMs()
        val intervalMs = activeConfig.intervalSeconds * MS_PER_SECOND
        val scheduledAt = anchorMs + firedCount * intervalMs
        if (now > scheduledAt) {
            anchorMs += (now - scheduledAt)
        }
        firedCount++
        if (firedCount >= activeConfig.totalShots) {
            running = false
        }
        return currentStatus()
    }
}
