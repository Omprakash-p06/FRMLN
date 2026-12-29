package com.frmln.camera.ui

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Standard photographic 1/3-stop and full-stop predefined value ladders for SPEED and ISO drums.
 */
object ExposureLadders {
    private const val NANOS_PER_SECOND = 1_000_000_000L

    /**
     * Standard shutter speed stops in nanoseconds, ordered from slowest (top) to fastest (bottom).
     */
    val standardShutterNs: List<Long> =
        listOf(
            8_000_000_000L,
            4_000_000_000L,
            2_000_000_000L,
            1_000_000_000L,
            500_000_000L,
            250_000_000L,
            125_000_000L,
            66_666_667L,
            33_333_333L,
            16_666_667L,
            8_000_000L,
            4_000_000L,
            2_000_000L,
            1_000_000L,
            500_000L,
            250_000L,
            125_000L,
            62_500L,
        )

    /**
     * Standard 1/3-stop photographic ISO ladder, ordered ascending.
     */
    val standardIsos: List<Int> =
        listOf(
            25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640,
            800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000,
            10000, 12800, 16000, 25600, 51200,
        )

    fun availableShutters(range: LongRange?): List<Long> {
        if (range == null) return standardShutterNs
        val filtered = standardShutterNs.filter { it in range }
        return filtered.ifEmpty { listOf(range.first, range.last).distinct() }
    }

    fun availableIsos(range: IntRange?): List<Int> {
        if (range == null) return standardIsos
        val filtered = standardIsos.filter { it in range }
        return filtered.ifEmpty { listOf(range.first, range.last).distinct() }
    }

    fun closestShutterIndex(
        values: List<Long>,
        targetNs: Long,
    ): Int {
        if (values.isEmpty()) return 0
        val logTarget = ln(targetNs.coerceAtLeast(1L).toDouble())
        return values.indices.minByOrNull { idx ->
            abs(ln(values[idx].coerceAtLeast(1L).toDouble()) - logTarget)
        } ?: 0
    }

    fun closestIsoIndex(
        values: List<Int>,
        targetIso: Int,
    ): Int {
        if (values.isEmpty()) return 0
        val logTarget = ln(targetIso.coerceAtLeast(1).toDouble())
        return values.indices.minByOrNull { idx ->
            abs(ln(values[idx].coerceAtLeast(1).toDouble()) - logTarget)
        } ?: 0
    }

    data class StepOutcome<T>(
        val value: T,
        val index: Int,
        val clamped: Boolean,
    )

    fun stepShutter(
        currentNs: Long,
        delta: Int,
        range: LongRange?,
    ): StepOutcome<Long> {
        val list = availableShutters(range)
        val currentIdx = closestShutterIndex(list, currentNs)
        val rawIdx = currentIdx + delta
        val nextIdx = rawIdx.coerceIn(0, list.lastIndex)
        return StepOutcome(value = list[nextIdx], index = nextIdx, clamped = rawIdx != nextIdx)
    }

    fun stepIso(
        currentIso: Int,
        delta: Int,
        range: IntRange?,
    ): StepOutcome<Int> {
        val list = availableIsos(range)
        val currentIdx = closestIsoIndex(list, currentIso)
        val rawIdx = currentIdx + delta
        val nextIdx = rawIdx.coerceIn(0, list.lastIndex)
        return StepOutcome(value = list[nextIdx], index = nextIdx, clamped = rawIdx != nextIdx)
    }

    /**
     * Compact tabular readout for the vertical SPEED drum (e.g., "15", "30", "60", "250", "1\"", "2\"").
     */
    fun formatDrumShutter(timeNs: Long): String {
        val clamped = timeNs.coerceAtLeast(1L)
        return if (clamped >= NANOS_PER_SECOND) {
            val sec = clamped.toDouble() / NANOS_PER_SECOND
            if (abs(sec - sec.roundToInt()) < SECONDS_EPSILON) {
                "${sec.roundToInt()}\""
            } else {
                String.format(Locale.US, "%.1f\"", sec)
            }
        } else {
            val denom = (NANOS_PER_SECOND.toDouble() / clamped).roundToInt().coerceAtLeast(1)
            denom.toString()
        }
    }

    private const val SECONDS_EPSILON = 0.05
}
