@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import kotlin.math.roundToInt
import kotlin.math.sqrt

data class Meter(val stop: Float, val iso: Int, val clipped: Boolean)

fun advise(
    stops: List<Float>,
    baseIso: Double,
    bounds: IntRange,
    manual: Float?,
): Meter {
    val wide = stops.minOrNull() ?: 1f
    val required = wide * sqrt(bounds.first / baseIso)
    val stop = manual ?: stops.filter { it >= required }.minOrNull() ?: stops.maxOrNull() ?: wide
    val raw = baseIso * stop * stop / (wide * wide)
    return Meter(stop, raw.roundToInt().coerceIn(bounds), raw < bounds.first || raw > bounds.last)
}

enum class Recipe(val title: String, val time: Long, val look: LookId, val ratio: FramelineRatio) {
    WATER("Slow shutter / Water", 250000000, LookId.NEUT, FramelineRatio.THREE_TWO),
    TRAILS("Light trails", 1000000000, LookId.CHRM, FramelineRatio.SIXTEEN_NINE),
    ACTION("Action freeze", 1000000, LookId.NEUT, FramelineRatio.THREE_TWO),
    STREET("Street mono", 0, LookId.MONO, FramelineRatio.ONE_ONE),
    DOCUMENT("Neutral document", 0, LookId.NEUT, FramelineRatio.FOUR_THREE),
    ;

    fun applyTo(s: CameraUiState): CameraUiState {
        val caps = s.capabilities
        val t = time.coerceIn(caps?.exposureTimeRangeNs ?: 1L..Long.MAX_VALUE)
        val fixed = if (this == TRAILS)100.coerceIn(caps?.sensitivityRange ?: 1..Int.MAX_VALUE) else null
        return s.copy(
            mode = if (time == 0L) CameraMode.P else CameraMode.S, shutter = t,
            shutterDisplay =
                shutterText(
                    t,
                ),
            fixedIso = fixed,
            sensitivity = fixed ?: s.sensitivity, isoDisplay = fixed?.toString() ?: s.isoDisplay,
            evIndex = 0, evDisplay = "0",
            focus = -1f, focusDisplay = "AUTO", autoStop = true, stop = 0, look = look, ratio = ratio,
            gridEnabled = this == DOCUMENT, assists = emptySet(), settingsOpen = false, recipe = this,
        )
    }
}

enum class Tool { WB, GRID, PRESET, AP, HISTO, PEAK, ZEBRA }

fun List<Tool>.swapSlot(
    slot: Int,
    tool: Tool,
) = toMutableList().also {
    val old = indexOf(tool)
    if (old >= 0)it[old] = this[slot]
    it[slot] = tool
}.toList()
