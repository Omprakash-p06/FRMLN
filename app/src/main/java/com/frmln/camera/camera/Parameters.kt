@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.hardware.camera2.params.ColorSpaceTransform
import com.frmln.camera.color.Profile
import com.frmln.camera.color.solve
import kotlin.math.max
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CaptureResult as R

private fun ColorSpaceTransform.rows() = Array(3) { i -> DoubleArray(3) { j -> getElement(j, i).toDouble() } }

internal fun kelvin(id: Int?) =
    when (id) {
        3, 17 -> 2856.0
        1, 4, 9, 20 -> 5500.0
        2 -> 4000.0
        11, 22 -> 7500.0
        23 -> 5003.0
        else -> 6500.0
    }

private fun C.profile(first: Boolean): Profile? {
    val cm = get(if (first)C.SENSOR_COLOR_TRANSFORM1 else C.SENSOR_COLOR_TRANSFORM2) ?: return null
    val cc = get(if (first)C.SENSOR_CALIBRATION_TRANSFORM1 else C.SENSOR_CALIBRATION_TRANSFORM2)
    val fm = get(if (first)C.SENSOR_FORWARD_MATRIX1 else C.SENSOR_FORWARD_MATRIX2)
    val id = if (first)get(C.SENSOR_REFERENCE_ILLUMINANT1) else get(C.SENSOR_REFERENCE_ILLUMINANT2)?.toInt()
    return Profile(
        kelvin(id),
        cm.rows(),
        cc?.rows()
            ?: Array(3) { i ->
                DoubleArray(3) {
                    if (i == it)1.0 else 0.0
                }
            },
        fm?.rows(),
    )
}

private fun R.neutral(): DoubleArray {
    val gains = get(R.COLOR_CORRECTION_GAINS)
    val raw = get(R.SENSOR_NEUTRAL_COLOR_POINT)?.map { it.toDouble() }?.toDoubleArray()
    val n =
        raw?.takeIf { it.size == 3 && it.all { v -> v.isFinite() && v > 0 } }
            ?: gains?.let { doubleArrayOf(1.0 / it.red, 2.0 / (it.greenEven + it.greenOdd), 1.0 / it.blue) }
            ?: doubleArrayOf(1.0, 1.0, 1.0)
    return DoubleArray(3) { n[it] / n.max() }
}

internal fun parameters(
    c: C,
    r: R,
    look: Int,
    dimensions: Pair<Int, Int>,
): FloatArray {
    val map = r.get(R.STATISTICS_LENS_SHADING_CORRECTION_MAP)
    val grid =
        map?.let { FloatArray(it.gainFactorCount).apply { it.copyGainFactors(this, 0) } }
            ?.takeIf { it.all { v -> v.isFinite() && v >= 1 } }
    val p = FloatArray(40 + (grid?.size ?: 4))
    levels(c, r, p)
    val n = r.neutral()
    repeat(3) { p[9 + it] = n[it].toFloat() }
    val area = requireNotNull(c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE))
    p[12] = if (grid == null)1f else requireNotNull(map).columnCount.toFloat()
    p[13] = if (grid == null)1f else requireNotNull(map).rowCount.toFloat()
    p[14] = if (dimensions.first == area.width())0f else area.left.toFloat()
    p[15] = if (dimensions.second == area.height())0f else area.top.toFloat()
    p[16] = max(1, area.width() - 1).toFloat()
    p[17] = max(1, area.height() - 1).toFloat()
    val first = requireNotNull(c.profile(true))
    val matrix =
        runCatching { solve(n, first, c.profile(false) ?: first) }.getOrElse {
            android.util.Log.w("FRMLN", "Using single illuminant", it)
            solve(n, first, first)
        }
    repeat(9) { p[18 + it] = matrix[it / 3][it % 3].toFloat() }
    p[27] = look.toFloat()
    p[28] = (r.get(R.CONTROL_POST_RAW_SENSITIVITY_BOOST) ?: 100) / 100f
    (grid ?: FloatArray(4) { 1f }).copyInto(p, 40)
    val profile = r.get(R.SENSOR_NOISE_PROFILE)
    repeat(4) { i ->
        val pair = profile?.getOrNull(i)
        p[32] += (pair?.first?.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0001).toFloat() / 4
        p[33] += (pair?.second?.takeIf { it.isFinite() }?.coerceAtLeast(1e-8) ?: 0.00001).toFloat() / 4
    }
    require(p.all { it.isFinite() })
    return p
}

private fun levels(
    c: C,
    r: R,
    p: FloatArray,
) {
    val site = requireNotNull(c.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
    require(site in 0..3)
    p[3] = site.toFloat()
    val fixed = c.get(C.SENSOR_BLACK_LEVEL_PATTERN)
    val dynamic = r.get(R.SENSOR_DYNAMIC_BLACK_LEVEL)
    val white = r.get(R.SENSOR_DYNAMIC_WHITE_LEVEL) ?: requireNotNull(c.get(C.SENSOR_INFO_WHITE_LEVEL))
    p[8] = white.toFloat()
    repeat(4) {
        p[4 + it] = dynamic?.getOrNull(it)?.takeIf { v -> v >= 0 && v < white }
            ?: requireNotNull(fixed).getOffsetForIndex(it % 2, it / 2).toFloat()
        require(p[4 + it] < white)
    }
}
