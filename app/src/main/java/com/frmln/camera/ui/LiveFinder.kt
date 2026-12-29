@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.frmln.camera.audio.HapticFeedbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private class PreviewFeed(private val vm: CameraViewModel) : TextureView.SurfaceTextureListener {
    private var lastSampleNs = 0L
    var view: TextureView? = null

    override fun onSurfaceTextureAvailable(
        texture: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        vm.attach(texture)
        applyCenterCrop(width, height)
    }

    override fun onSurfaceTextureSizeChanged(
        texture: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        applyCenterCrop(width, height)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        vm.detach()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        view?.let { applyCenterCrop(it.width, it.height) }
        if (texture.timestamp - lastSampleNs > HISTOGRAM_INTERVAL_NS) {
            lastSampleNs = texture.timestamp
            sampleHistogram()
        }
    }

    private fun sampleHistogram() {
        val bitmap = view?.getBitmap(64, 48) ?: return
        val bins = IntArray(256)
        val total = bitmap.width * bitmap.height
        for (i in 0 until total) {
            val c = bitmap.getPixel(i % bitmap.width, i / bitmap.width)
            val luma = (54 * ((c shr 16) and 255) + 183 * ((c shr 8) and 255) + 19 * (c and 255)) / 256
            bins[luma]++
        }
        bitmap.recycle()
        vm.bins = bins
        vm.updateMeter()
    }

    fun applyCenterCrop(
        viewWidth: Int,
        viewHeight: Int,
    ) {
        val tv = view
        val buffer = vm.previewDimensions()
        val hasSize = tv != null && buffer != null && minOf(viewWidth, viewHeight, buffer.first, buffer.second) > 0
        if (!hasSize || tv == null || buffer == null) return
        val sensorPortraitW = minOf(buffer.first, buffer.second).toFloat()
        val sensorPortraitH = maxOf(buffer.first, buffer.second).toFloat()
        val bufferAspect = sensorPortraitW / sensorPortraitH
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()

        val scaleX = if (viewAspect > bufferAspect) 1f else bufferAspect / viewAspect
        val scaleY = if (viewAspect > bufferAspect) viewAspect / bufferAspect else 1f
        val matrix = Matrix().apply { setScale(scaleX, scaleY, viewWidth * 0.5f, viewHeight * 0.5f) }
        tv.setTransform(matrix)
    }

    private companion object {
        const val HISTOGRAM_INTERVAL_NS = 150_000_000L
    }
}

internal data class CurtainBounds(
    val widthPx: Float,
    val maxHeightPx: Float,
)

@Composable
internal fun LiveFinder(
    state: CameraUiState,
    vm: CameraViewModel,
    bounds: CurtainBounds,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val targetHeight = CurtainLayoutMath.heightForRatio(state.ratio, bounds.widthPx, bounds.maxHeightPx)
    val curtainHeight = remember { Animatable(targetHeight) }
    var dragging by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    val animatedFlash = rememberShutterFlashAlpha(state.capturePulseId)

    LiveFinderEffects(targetHeight, dragging, curtainHeight, focusPoint, state.notice, { focusPoint = null }, vm)

    val feed = remember(vm) { PreviewFeed(vm) }
    DisposableEffect(vm) { onDispose { vm.detach() } }
    val clampedPx = max(curtainHeight.value, CurtainLayoutMath.minDragHeightPx(bounds.widthPx))
    val heightDp = with(LocalDensity.current) { clampedPx.toDp() }

    Box(
        modifier =
            modifier.fillMaxWidth().height(heightDp).clipToBounds().background(Color.Black)
                .horizontalRatioSwipe(vm)
                .pointerInput(vm) {
                    detectTapGestures { pos ->
                        focusPoint = pos
                        vm.focus(pos.x / size.width, pos.y / size.height)
                    }
                },
    ) {
        PreviewTextureLayer(feed = feed)
        ViewfinderGuidesCanvas(
            state.ratio,
            state.gridEnabled,
            focusPoint,
            Color(state.accentTheme.colorArgb),
            animatedFlash,
        )
        TopMicroTelemetry(
            state,
            vm.bins,
            vm::cycleLook,
            { vm.setSettingsOpen(true) },
            Modifier.align(Alignment.TopCenter),
        )
        NoticeChip(state.notice, Modifier.align(Alignment.BottomStart))
        CurtainDragBar(
            state.ratio.portraitBadgeLabel,
            { HapticFeedbackController.ratioDetent(view).also { vm.stepRatio(1) } },
            { dragging = true },
            { dy -> updateCurtainDrag(curtainHeight, dy, bounds, state.ratio, vm, view, scope) },
            { dragging = false.also { settleCurtainDrag(curtainHeight, bounds, vm, view, scope) } },
            Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun LiveFinderEffects(
    targetHeight: Float,
    dragging: Boolean,
    curtainHeight: Animatable<Float, *>,
    focusPoint: Offset?,
    notice: String,
    clearFocus: () -> Unit,
    vm: CameraViewModel,
) {
    LaunchedEffect(targetHeight, dragging) {
        if (!dragging && targetHeight > 0f) {
            curtainHeight.animateTo(targetHeight, spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium))
        }
    }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1100)
            clearFocus()
        }
    }
    LaunchedEffect(notice) {
        if (notice.endsWith("saved")) {
            delay(1600)
            vm.clearNotice()
        }
    }
}

@Composable
private fun rememberShutterFlashAlpha(pulseId: Int): Float {
    var target by remember { mutableStateOf(0f) }
    LaunchedEffect(pulseId) {
        if (pulseId > 0) {
            target = 0.55f
            delay(95)
            target = 0f
        }
    }
    val alpha by animateFloatAsState(target, tween(80), label = "shutter_flash")
    return alpha
}

@Composable
private fun PreviewTextureLayer(feed: PreviewFeed) {
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = feed
                feed.view = this
            }
        },
        update = { tv -> feed.applyCenterCrop(tv.width, tv.height) },
        modifier = Modifier.fillMaxSize(),
    )
}

@Suppress("LongParameterList")
private fun updateCurtainDrag(
    curtainHeight: Animatable<Float, *>,
    dy: Float,
    bounds: CurtainBounds,
    currentRatio: FramelineRatio,
    vm: CameraViewModel,
    view: View,
    scope: CoroutineScope,
) {
    val minH = CurtainLayoutMath.minDragHeightPx(bounds.widthPx)
    val nextH = (curtainHeight.value + dy).coerceIn(minH, bounds.maxHeightPx)
    scope.launch { curtainHeight.snapTo(nextH) }
    val live = CurtainLayoutMath.liveDetentRatio(nextH, bounds.widthPx, bounds.maxHeightPx)
    if (live != null && live != currentRatio) {
        HapticFeedbackController.ratioDetent(view)
        vm.setRatio(live)
    }
}

private fun settleCurtainDrag(
    curtainHeight: Animatable<Float, *>,
    bounds: CurtainBounds,
    vm: CameraViewModel,
    view: View,
    scope: CoroutineScope,
) {
    when (val snap = CurtainLayoutMath.resolveDragSnap(curtainHeight.value, bounds.widthPx, bounds.maxHeightPx)) {
        CurtainSnap.Settings -> {
            HapticFeedbackController.moduleClick(view)
            vm.setSettingsOpen(true)
        }
        is CurtainSnap.Ratio -> {
            vm.setRatio(snap.ratio)
            val snapHeight = CurtainLayoutMath.heightForRatio(snap.ratio, bounds.widthPx, bounds.maxHeightPx)
            scope.launch {
                curtainHeight.animateTo(snapHeight, spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium))
            }
        }
    }
}

private fun Modifier.horizontalRatioSwipe(vm: CameraViewModel): Modifier =
    pointerInput(vm) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val edge = 24.dp.toPx()
            val rightEdge = down.position.x >= size.width - edge
            var steps = 0
            do {
                val change = awaitPointerEvent().changes.first()
                val delta = change.position - down.position
                if (abs(delta.x) > 1.5f * abs(delta.y) && abs(delta.x) >= 14.dp.toPx()) {
                    change.consume()
                    if (rightEdge) {
                        val elapsed = (change.uptimeMillis - down.uptimeMillis).coerceAtLeast(1)
                        val fast = -delta.x * 1000 / elapsed >= 600.dp.toPx()
                        if (!change.pressed && (delta.x <= -64.dp.toPx() || fast)) {
                            vm.setSettingsOpen(true)
                        }
                    } else if (down.position.x > edge) {
                        val next = (-delta.x / 48.dp.toPx()).toInt()
                        if (next != steps) {
                            vm.stepRatio(next - steps)
                            steps = next
                        }
                    }
                }
            } while (change.pressed)
        }
    }
