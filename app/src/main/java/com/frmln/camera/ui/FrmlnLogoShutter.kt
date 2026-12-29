@file:Suppress("MagicNumber", "MatchingDeclarationName")

package com.frmln.camera.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.frmln.camera.audio.HapticFeedbackController
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnMotion
import kotlinx.coroutines.delay

internal data class FrmlnLogoShutterState(
    val enabled: Boolean,
    val accentColor: Color,
    val captureProgress: Float,
    val processingProgress: Float,
) {
    val isActivePipeline: Boolean get() = captureProgress > 0f || processingProgress > 0f
    val isComplete: Boolean get() = captureProgress >= 1f && processingProgress >= 1f
}

private class LogoShutterPaths {
    val measure = PathMeasure()
    val topLeftFull = Path()
    val topLeftTrim = Path()
    val bottomRightFull = Path()
    val bottomRightTrim = Path()
}

private data class ShutterAnimations(
    val pressScale: State<Float>,
    val capture: State<Float>,
    val processing: State<Float>,
    val pulse: State<Float>,
)

/**
 * Integrated circular FRMLN shutter control flush within the hairline modular grid.
 *
 * - Solid active-accent circular disc with FRMLN's 3-primitive mark (`┌ ● ┘`) engraved in matte obsidian.
 * - Top-left engraved bracket (`┌`) sweeps bright Bone White for live capture progress.
 * - Bottom-right engraved bracket (`┘`) sweeps Bone White -> Signal Green for live processing/saving progress.
 * - Strict tap-slop + bottom system-gesture exclusion prevents accidental captures on Home/Recents swipes.
 */
@Composable
internal fun FrmlnLogoShutter(
    spec: FrmlnLogoShutterState,
    onProgressSettled: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    var isPressed by remember { mutableStateOf(false) }
    val currentEnabled by rememberUpdatedState(spec.enabled)
    val currentClick by rememberUpdatedState(onClick)

    LaunchedEffect(spec.isComplete) {
        if (spec.isComplete) {
            delay(COMPLETION_HOLD_MS)
            onProgressSettled()
        }
    }

    val animations = rememberShutterAnimations(spec = spec, isPressed = isPressed)
    val paths = remember { LogoShutterPaths() }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(FrmlnColors.DeepBlack)
                .shutterTapGuard(
                    isEnabled = { currentEnabled },
                    onPressedChange = { isPressed = it },
                    onConfirmedTap = {
                        HapticFeedbackController.shutter(view)
                        currentClick()
                    },
                )
                .semantics {
                    contentDescription = "FRMLN Shutter"
                    stateDescription =
                        when {
                            spec.isActivePipeline -> "capturing and processing"
                            spec.enabled -> "ready"
                            else -> "disabled"
                        }
                }
                .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawFrmlnLogoShutter(spec = spec, animations = animations, paths = paths)
        }
    }
}

/**
 * Fires only on a deliberate stationary single-finger tap inside the circular shutter,
 * rejecting bottom-edge system Home/Recents swipes and drags exceeding 12dp.
 */
private fun Modifier.shutterTapGuard(
    isEnabled: () -> Boolean,
    onPressedChange: (Boolean) -> Unit,
    onConfirmedTap: () -> Unit,
): Modifier =
    pointerInput(Unit) {
        val maxSlopPx = 12.dp.toPx()
        val bottomGuardPx = 22.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val hitRadius = minOf(size.width, size.height) * 0.48f
            val canStart =
                isEnabled() &&
                    down.position.y <= size.height - bottomGuardPx &&
                    (down.position - center).getDistance() <= hitRadius
            if (!canStart) return@awaitEachGesture

            onPressedChange(true)
            var confirmed = false
            var done = false
            while (!done) {
                val event = awaitPointerEvent()
                val active = event.changes.firstOrNull { it.id == down.id }
                if (active == null || !isTapStillValid(event.changes.size, down, active, maxSlopPx)) {
                    done = true
                } else if (!active.pressed) {
                    confirmed = (active.position - center).getDistance() <= hitRadius
                    active.consume()
                    done = true
                }
            }
            onPressedChange(false)
            if (confirmed && isEnabled()) {
                onConfirmedTap()
            }
        }
    }

private fun isTapStillValid(
    pointerCount: Int,
    down: androidx.compose.ui.input.pointer.PointerInputChange,
    active: androidx.compose.ui.input.pointer.PointerInputChange,
    maxSlopPx: Float,
): Boolean {
    val withinSlop = (active.position - down.position).getDistance() <= maxSlopPx
    val withinTime = (active.uptimeMillis - down.uptimeMillis) <= MAX_TAP_DURATION_MS
    return pointerCount == 1 && !active.isConsumed && withinSlop && withinTime
}

@Composable
private fun rememberShutterAnimations(
    spec: FrmlnLogoShutterState,
    isPressed: Boolean,
): ShutterAnimations {
    val pressScale =
        animateFloatAsState(
            targetValue = if (isPressed && spec.enabled) FrmlnMotion.SHUTTER_PRESS_SCALE else 1f,
            animationSpec = tween(durationMillis = FrmlnMotion.SHUTTER_PRESS_DURATION_MS),
            label = "shutter_press_scale",
        )
    val capture =
        animateFloatAsState(
            targetValue = spec.captureProgress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
            label = "capture_bracket_progress",
        )
    val processing =
        animateFloatAsState(
            targetValue = spec.processingProgress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            label = "processing_bracket_progress",
        )
    val pulse =
        if (spec.isActivePipeline && !spec.isComplete) {
            val pulseTransition = rememberInfiniteTransition(label = "shutter_pulse")
            pulseTransition.animateFloat(
                initialValue = 0.88f,
                targetValue = 1.12f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 460, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                label = "dot_pulse",
            )
        } else {
            remember { mutableStateOf(1f) }
        }
    return ShutterAnimations(pressScale, capture, processing, pulse)
}

private fun DrawScope.drawFrmlnLogoShutter(
    spec: FrmlnLogoShutterState,
    animations: ShutterAnimations,
    paths: LogoShutterPaths,
) {
    val diameter = size.minDimension * 0.92f * animations.pressScale.value
    val radius = diameter * 0.5f
    val center = Offset(size.width * 0.5f, size.height * 0.5f)
    val discColor = if (spec.enabled) spec.accentColor else FrmlnColors.TextGhost

    // Subtle machined outer bezel ring echoing FRMLN's optical instrument language
    drawCircle(
        color = FrmlnColors.GridLine,
        radius = (size.minDimension * 0.49f),
        center = center,
        style = Stroke(width = 1.dp.toPx()),
    )

    // Solid flush circular shutter disc matching the hairline grid aesthetic
    drawCircle(color = discColor, radius = radius, center = center)

    // Engraved FRMLN 3-primitive mark centered cleanly inside the shutter disc
    val markSpan = diameter * 0.48f
    val left = center.x - markSpan * 0.5f
    val top = center.y - markSpan * 0.5f
    populateBracketPaths(paths = paths, left = left, top = top, span = markSpan)

    val strokePx = (markSpan * 0.115f).coerceAtLeast(2.6.dp.toPx())
    val engravedIdle = FrmlnColors.DeepBlack
    val engravedTrack = FrmlnColors.DeepBlack.copy(alpha = 0.42f)

    // Line 1 (Top-Left `┌`): Capture progress
    val capStyle =
        BracketPaint(
            progress = animations.capture.value,
            isActivePipeline = spec.isActivePipeline,
            idleColor = engravedIdle,
            trackColor = engravedTrack,
            activeColor = FrmlnColors.TextPrimary,
            strokeWidth = strokePx,
        )
    drawBracketProgress(paths.topLeftFull, paths.topLeftTrim, paths.measure, capStyle)

    // Line 2 (Bottom-Right `┘`): Processing / saving progress
    val procProgress = animations.processing.value
    val procMix = if (spec.isComplete) 1f else procProgress * 0.65f
    val procColor = lerp(FrmlnColors.TextPrimary, FrmlnColors.AccentSignal, procMix)
    val procStyle =
        BracketPaint(
            progress = procProgress,
            isActivePipeline = spec.isActivePipeline,
            idleColor = engravedIdle,
            trackColor = engravedTrack,
            activeColor = procColor,
            strokeWidth = strokePx,
        )
    drawBracketProgress(paths.bottomRightFull, paths.bottomRightTrim, paths.measure, procStyle)

    // Engraved center capture dot (`●`)
    val baseDot = markSpan * 0.135f
    val dotRadius = if (spec.isActivePipeline && !spec.isComplete) baseDot * animations.pulse.value else baseDot
    val dotColor = if (spec.isActivePipeline) FrmlnColors.TextPrimary else FrmlnColors.DeepBlack
    drawCircle(color = dotColor, radius = dotRadius, center = center)
}

private fun populateBracketPaths(
    paths: LogoShutterPaths,
    left: Float,
    top: Float,
    span: Float,
) {
    val arm = span * 0.44f
    val x0 = left
    val y0 = top
    val x1 = left + span
    val y1 = top + span

    paths.topLeftFull.reset()
    paths.topLeftFull.moveTo(x0, y0 + arm)
    paths.topLeftFull.lineTo(x0, y0)
    paths.topLeftFull.lineTo(x0 + arm, y0)

    paths.bottomRightFull.reset()
    paths.bottomRightFull.moveTo(x1, y1 - arm)
    paths.bottomRightFull.lineTo(x1, y1)
    paths.bottomRightFull.lineTo(x1 - arm, y1)
}

private data class BracketPaint(
    val progress: Float,
    val isActivePipeline: Boolean,
    val idleColor: Color,
    val trackColor: Color,
    val activeColor: Color,
    val strokeWidth: Float,
)

private fun DrawScope.drawBracketProgress(
    fullPath: Path,
    trimPath: Path,
    measure: PathMeasure,
    style: BracketPaint,
) {
    val stroke = Stroke(width = style.strokeWidth, cap = StrokeCap.Square, join = StrokeJoin.Miter)
    if (!style.isActivePipeline) {
        drawPath(path = fullPath, color = style.idleColor, style = stroke)
        return
    }
    drawPath(path = fullPath, color = style.trackColor, style = stroke)
    if (style.progress > 0f) {
        measure.setPath(fullPath, false)
        trimPath.reset()
        measure.getSegment(
            startDistance = 0f,
            stopDistance = measure.length * style.progress.coerceIn(0f, 1f),
            destination = trimPath,
            startWithMoveTo = true,
        )
        drawPath(path = trimPath, color = style.activeColor, style = stroke)
    }
}

private const val COMPLETION_HOLD_MS = 480L
private const val MAX_TAP_DURATION_MS = 750L
