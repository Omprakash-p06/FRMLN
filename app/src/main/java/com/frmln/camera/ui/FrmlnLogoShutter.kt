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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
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

internal typealias LogoShutterState = FrmlnLogoShutterState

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
 * Hero shutter control built from FRMLN's 3-primitive Diagonal Frameline + Capture Dot mark.
 *
 * - Top-left bracket (`┌`) animates live capture progress (precapture -> exposure -> RAW handoff).
 * - Bottom-right bracket (`┘`) animates live processing/saving progress (DNG -> WebGPU -> JPEG).
 * - Center dot (`●`) compresses mechanically on press and pulses gently while active.
 */
@Composable
internal fun FrmlnLogoShutter(
    spec: LogoShutterState,
    onProgressSettled: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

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
                .clickable(
                    enabled = spec.enabled,
                    interactionSource = interactionSource,
                    indication = null,
                ) {
                    HapticFeedbackController.shutter(view)
                    onClick()
                }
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

@Composable
private fun rememberShutterAnimations(
    spec: LogoShutterState,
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
    val pulseTransition = rememberInfiniteTransition(label = "shutter_pulse")
    val pulse =
        pulseTransition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.08f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 480, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "dot_pulse",
        )
    return ShutterAnimations(pressScale, capture, processing, pulse)
}

private fun DrawScope.drawFrmlnLogoShutter(
    spec: LogoShutterState,
    animations: ShutterAnimations,
    paths: LogoShutterPaths,
) {
    val side = size.minDimension * animations.pressScale.value
    val left = (size.width - side) * 0.5f
    val top = (size.height - side) * 0.5f
    val radius = CornerRadius(side * 0.08f, side * 0.08f)

    // Machined recessed housing plate giving the square FRMLN mark strong physical presence
    drawRoundRect(
        color = FrmlnColors.ModuleSurface,
        topLeft = Offset(left, top),
        size = Size(side, side),
        cornerRadius = radius,
    )
    drawRoundRect(
        color = if (spec.isActivePipeline) spec.accentColor.copy(alpha = 0.55f) else FrmlnColors.GridLine,
        topLeft = Offset(left, top),
        size = Size(side, side),
        cornerRadius = radius,
        style = Stroke(width = 1.dp.toPx()),
    )

    populateBracketPaths(paths = paths, left = left, top = top, side = side)
    val strokePx = (side * 0.075f).coerceAtLeast(3.dp.toPx())
    val idleColor = if (spec.enabled) FrmlnColors.TextPrimary else FrmlnColors.TextMuted

    // Line 1 (Top-Left `┌`): Capture progress
    val capColor = if (spec.isComplete) FrmlnColors.AccentSignal else spec.accentColor
    drawBracketProgress(
        fullPath = paths.topLeftFull,
        trimPath = paths.topLeftTrim,
        measure = paths.measure,
        style = BracketPaint(animations.capture.value, spec.isActivePipeline, idleColor, capColor, strokePx),
    )

    // Line 2 (Bottom-Right `┘`): Processing & saving progress
    val procProgress = animations.processing.value
    val procColor =
        if (spec.isComplete) {
            FrmlnColors.AccentSignal
        } else {
            lerp(FrmlnColors.AccentAmber, FrmlnColors.AccentSignal, procProgress)
        }
    drawBracketProgress(
        fullPath = paths.bottomRightFull,
        trimPath = paths.bottomRightTrim,
        measure = paths.measure,
        style = BracketPaint(procProgress, spec.isActivePipeline, idleColor, procColor, strokePx),
    )

    drawCenterDot(spec = spec, pulse = animations.pulse.value, left = left, top = top, side = side)
}

private fun populateBracketPaths(
    paths: LogoShutterPaths,
    left: Float,
    top: Float,
    side: Float,
) {
    val pad = side * 0.20f
    val arm = side * 0.30f
    val x0 = left + pad
    val y0 = top + pad
    val x1 = left + side - pad
    val y1 = top + side - pad

    paths.topLeftFull.reset()
    paths.topLeftFull.moveTo(x0, y0 + arm)
    paths.topLeftFull.lineTo(x0, y0)
    paths.topLeftFull.lineTo(x0 + arm, y0)

    paths.bottomRightFull.reset()
    paths.bottomRightFull.moveTo(x1, y1 - arm)
    paths.bottomRightFull.lineTo(x1, y1)
    paths.bottomRightFull.lineTo(x1 - arm, y1)
}

private fun DrawScope.drawCenterDot(
    spec: LogoShutterState,
    pulse: Float,
    left: Float,
    top: Float,
    side: Float,
) {
    val baseRadius = side * 0.135f
    val dotRadius = if (spec.isActivePipeline && !spec.isComplete) baseRadius * pulse else baseRadius
    val dotColor =
        when {
            !spec.enabled -> FrmlnColors.TextMuted
            spec.isComplete -> FrmlnColors.AccentSignal
            else -> spec.accentColor
        }
    val center = Offset(left + side * 0.5f, top + side * 0.5f)
    if (spec.isActivePipeline) {
        drawCircle(
            color = dotColor.copy(alpha = 0.24f),
            radius = dotRadius * 1.48f,
            center = center,
        )
    }
    drawCircle(color = dotColor, radius = dotRadius, center = center)
}

private data class BracketPaint(
    val progress: Float,
    val isActivePipeline: Boolean,
    val idleColor: Color,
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
    drawPath(path = fullPath, color = FrmlnColors.GridLine, style = stroke)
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
