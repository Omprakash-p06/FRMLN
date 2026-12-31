package com.frmln.camera.gpu

import kotlin.math.max

/**
 * Heuristic RAM budget and adaptive band ladder for RAW development.
 *
 * Available system memory from [android.app.ActivityManager.MemoryInfo] is a planning hint,
 * not a reservation. Every band selection is still validated at runtime by error scopes and
 * the renderer compatibility checks.
 */
@Suppress("MagicNumber", "LongParameterList")
object MemoryBudgetPlanner {
    const val MIB = 1024L * 1024L
    const val NORMAL_HEADROOM_BYTES = 64L * MIB
    const val LOW_MEMORY_HEADROOM_BYTES = 96L * MIB
    val BAND_LADDER: List<Int> = listOf(256, 192, 128, 64, 32)

    private const val RAW_HALO_ROWS = 20
    private const val GUIDED_HALO_ROWS = 16
    private const val FIXED_OVERHEAD_BYTES = 8L * MIB
    private const val BYTES_PER_FLOAT = 4L
    private const val PORTABLE_RGB_BYTES = 16L
    private const val PORTABLE_COEFFICIENT_BYTES = 24L
    private const val IMAGE_BYTES_PER_PIXEL = 8L

    data class BandPlan(
        val rows: Int,
        val estimatedBytes: Long,
        val budgetBytes: Long,
    )

    data class MemorySnapshot(
        val availableBytes: Long,
        val lowMemory: Boolean,
    )

    fun budgetBytes(snapshot: MemorySnapshot): Long {
        val headroom = if (snapshot.lowMemory) LOW_MEMORY_HEADROOM_BYTES else NORMAL_HEADROOM_BYTES
        return max(0L, snapshot.availableBytes - headroom)
    }

    fun estimateBytes(
        width: Int,
        height: Int,
        bandRows: Int,
        portable: Boolean,
        paramBytes: Long,
    ): Long {
        val rows = minOf(height, bandRows).toLong()
        val bandRowsLong = bandRows.toLong()
        val widthLong = width.toLong()
        val rawUpload = widthLong * (bandRowsLong + RAW_HALO_ROWS) * 2L
        val bandInput = rawUpload * 2L
        val bandOutput = widthLong * bandRowsLong * BYTES_PER_FLOAT
        val readbackAndPixels = bandOutput * 2L
        val config = paramBytes * 2L
        val portableScratch =
            if (portable) {
                widthLong * (bandRowsLong + GUIDED_HALO_ROWS) * PORTABLE_RGB_BYTES +
                    (widthLong + 8L) * (bandRowsLong + GUIDED_HALO_ROWS / 2L) * PORTABLE_COEFFICIENT_BYTES
            } else {
                0L
            }
        val image = widthLong * rows.coerceAtLeast(height.toLong()) * IMAGE_BYTES_PER_PIXEL
        return bandInput + bandOutput + readbackAndPixels + config + portableScratch + image +
            FIXED_OVERHEAD_BYTES
    }

    fun plan(
        width: Int,
        height: Int,
        portable: Boolean,
        paramBytes: Long,
        snapshot: MemorySnapshot,
        maxRows: Int = Int.MAX_VALUE,
    ): BandPlan? {
        val budget = budgetBytes(snapshot)
        return BAND_LADDER
            .filter { it <= maxRows }
            .firstOrNull { rows ->
                estimateBytes(width, height, rows, portable, paramBytes) <= budget
            }?.let { rows ->
                BandPlan(
                    rows = rows,
                    estimatedBytes = estimateBytes(width, height, rows, portable, paramBytes),
                    budgetBytes = budget,
                )
            }
    }

    fun nextSmaller(rows: Int): Int? {
        val index = BAND_LADDER.indexOf(rows)
        return when {
            index < 0 -> BAND_LADDER.firstOrNull { it < rows }
            index + 1 < BAND_LADDER.size -> BAND_LADDER[index + 1]
            else -> null
        }
    }
}
