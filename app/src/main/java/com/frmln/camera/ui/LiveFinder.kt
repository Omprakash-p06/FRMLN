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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.frmln.camera.audio.HapticFeedbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

private class PreviewFeed(private val vm: CameraViewModel) : TextureView.SurfaceTextureListener {
    private var lastSampleNs = 0L
    var view: TextureView? = null
    private var cropX = 1f
    private var cropY = 1f
    private var transformWidth = 0
    private var transformHeight = 0

    fun focus(
        u: Float,
        v: Float,
    ) = vm.focus(uncropTap(u, cropX), uncropTap(v, cropY))

    override fun onSurfaceTextureAvailable(
        texture: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        transformWidth = 0
        vm.attach(texture)
        applyCenterCrop(width, height)
    }

    override fun onSurfaceTextureSizeChanged(
        texture: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        vm.previewDimensions()?.let { texture.setDefaultBufferSize(it.first, it.second) }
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
        if (tv == null || buffer == null) return
        if (minOf(viewWidth, viewHeight, buffer.first, buffer.second) <= 0) return
        val sensorPortraitW = minOf(buffer.first, buffer.second).toFloat()
        val sensorPortraitH = maxOf(buffer.first, buffer.second).toFloat()
        val bufferAspect = sensorPortraitW / sensorPortraitH
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()

        val scaleX = if (viewAspect > bufferAspect) 1f else bufferAspect / viewAspect
        val scaleY = if (viewAspect > bufferAspect) viewAspect / bufferAspect else 1f
        val sameSize = transformWidth == viewWidth && transformHeight == viewHeight
        if (!sameSize || cropX != scaleX || cropY != scaleY) {
            transformWidth = viewWidth
            transformHeight = viewHeight
            cropX = scaleX
            cropY = scaleY
            val matrix = Matrix().apply { setScale(scaleX, scaleY, viewWidth * 0.5f, viewHeight * 0.5f) }
            tv.setTransform(matrix)
        }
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
    val density = LocalDensity.current
    val targetHeight = CurtainLayoutMath.heightForRatio(state.ratio, bounds.widthPx, bounds.maxHeightPx)
    val curtainHeight = remember { Animatable(targetHeight) }
    var dragging by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    val animatedFlash = rememberShutterFlashAlpha(state.capturePulseId)

    LiveFinderEffects(targetHeight, dragging, curtainHeight, focusPoint, state.notice, { focusPoint = null }, vm)

    val feed = remember(vm) { PreviewFeed(vm) }
    DisposableEffect(vm) { onDispose { vm.detach() } }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .curtainStageDrag(
                    bounds = bounds,
                    currentRatio = state.ratio,
                    onStart = { dragging = true },
                    onDelta = { dy -> updateCurtainDrag(curtainHeight, dy, bounds, state.ratio, vm, view, scope) },
                    onEnd = { dragging = false.also { settleCurtainDrag(curtainHeight, bounds, vm, view, scope) } },
                ),
    ) {
        LiveFinderViewport(
            state = state,
            vm = vm,
            feed = feed,
            bounds = bounds,
            curtainHeight = curtainHeight,
            focusPoint = focusPoint,
            animatedFlash = animatedFlash,
            onFocusTap = { pos -> focusPoint = pos },
            modifier = Modifier.align(Alignment.TopCenter),
        )
        CurtainDragBar(
            state = state,
            dragging = dragging,
            onTapStatus = { vm.setSettingsOpen(true) },
            onTapBadge = { HapticFeedbackController.ratioDetent(view).also { vm.stepRatio(1) } },
            onDragStart = { dragging = true },
            onDragDelta = { dy -> updateCurtainDrag(curtainHeight, dy, bounds, state.ratio, vm, view, scope) },
            onDragEnd = { dragging = false.also { settleCurtainDrag(curtainHeight, bounds, vm, view, scope) } },
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .offset {
                        val renderedH =
                            max(curtainHeight.value, CurtainLayoutMath.minDragHeightPx(bounds.widthPx))
                                .coerceAtMost(bounds.maxHeightPx)
                        val seamAnchorPx = with(density) { 44.dp.roundToPx() }
                        IntOffset(0, (renderedH.roundToInt() - seamAnchorPx).coerceAtLeast(0))
                    },
        )
    }
}

private fun Modifier.curtainStageDrag(
    bounds: CurtainBounds,
    currentRatio: FramelineRatio,
    onStart: () -> Unit,
    onDelta: (Float) -> Unit,
    onEnd: () -> Unit,
): Modifier =
    pointerInput(bounds, currentRatio) {
        detectVerticalDragGestures(
            onDragStart = { onStart() },
            onDragEnd = { onEnd() },
            onDragCancel = { onEnd() },
        ) { change, dy ->
            change.consume()
            onDelta(dy)
        }
    }

@Composable
@Suppress("LongParameterList")
private fun LiveFinderViewport(
    state: CameraUiState,
    vm: CameraViewModel,
    feed: PreviewFeed,
    bounds: CurtainBounds,
    curtainHeight: Animatable<Float, *>,
    focusPoint: Offset?,
    animatedFlash: Float,
    onFocusTap: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val targetPx =
                        max(curtainHeight.value, CurtainLayoutMath.minDragHeightPx(bounds.widthPx))
                            .roundToInt()
                            .coerceIn(1, constraints.maxHeight.coerceAtLeast(1))
                    val placeable =
                        measurable.measure(constraints.copy(minHeight = targetPx, maxHeight = targetPx))
                    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                }
                .clipToBounds()
                .background(Color.Black)
                .rollGesture(vm)
                .pointerInput(vm) {
                    detectTapGestures { pos ->
                        onFocusTap(pos)
                        feed.focus(pos.x / size.width, pos.y / size.height)
                    }
                },
    ) {
        PreviewTextureLayer(feed, state)
        ViewfinderGuidesCanvas(
            state.ratio,
            state.gridEnabled,
            focusPoint,
            Color(state.accentTheme.colorArgb),
            animatedFlash,
        )
        if (Tool.HISTO in state.assists) {
            Histogram(vm, Modifier.align(Alignment.BottomEnd))
        }
        NoticeChip(state.notice, Modifier.align(Alignment.BottomStart))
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
        val transient =
            notice.endsWith("saved") || notice.endsWith("queued") ||
                notice.startsWith("Switch MODE") || notice.startsWith("LENS ")
        if (transient) {
            delay(1400)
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
private fun PreviewTextureLayer(
    feed: PreviewFeed,
    state: CameraUiState,
) {
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = feed
                feed.view = this
            }
        },
        update = { tv ->
            feed.applyCenterCrop(tv.width, tv.height)
            if (android.os.Build.VERSION.SDK_INT >= 33 && tv.tag != false) {
                runCatching {
                    val grade = tv.tag as? PreviewGrade ?: PreviewGrade(tv).also { tv.tag = it }
                    grade.apply(tv, state)
                }.onFailure {
                    tv.tag = false
                    tv.setRenderEffect(null)
                    android.util.Log.w("FRMLN", "Preview effect unavailable", it)
                }
            }
        },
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
    val maxH = max(bounds.maxHeightPx, bounds.widthPx * FramelineRatio.THREE_TWO.portraitHeightRatio)
    val nextH = (curtainHeight.value + dy).coerceIn(minH, maxH)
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

@Composable
private fun Histogram(
    vm: CameraViewModel,
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.Canvas(
        modifier.then(Modifier.padding(bottom = 56.dp)).size(110.dp, 48.dp),
    ) {
        val bins = vm.bins
        val peak = kotlin.math.ln(1f + bins.max().coerceAtLeast(1))
        drawRect(Color.Black.copy(alpha = 0.55f))
        bins.forEachIndexed { i, count ->
            val x = size.width * i / bins.size
            drawLine(
                Color.White,
                Offset(x, size.height),
                Offset(x, size.height * (1f - kotlin.math.ln(1f + count) / peak)),
            )
        }
    }
}

private fun Modifier.rollGesture(vm: CameraViewModel) =
    this.pointerInput(vm) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = if (it.x < 24.dp.toPx())0f else Float.NEGATIVE_INFINITY },
            onDragEnd = { if (distance >= 64.dp.toPx())vm.panel("ROLL") },
        ) { _, dx -> distance += dx }
    }
