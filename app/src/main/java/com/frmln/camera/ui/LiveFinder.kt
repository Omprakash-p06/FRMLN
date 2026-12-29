@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.frmln.camera.ui.theme.FrmlnColors
import kotlinx.coroutines.delay
import kotlin.math.abs

private class Feed(private val vm: CameraViewModel) : TextureView.SurfaceTextureListener {
    private var last = 0L

    override fun onSurfaceTextureAvailable(
        t: SurfaceTexture,
        w: Int,
        h: Int,
    ) {
        vm.attach(t)
    }

    override fun onSurfaceTextureSizeChanged(
        t: SurfaceTexture,
        w: Int,
        h: Int,
    ) = Unit

    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
        vm.detach()
        return true
    }

    var view: TextureView? = null

    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {
        if (t.timestamp - last > 150_000_000) {
            last = t.timestamp
            view?.getBitmap(64, 48)?.let { image ->
                val bins = IntArray(256)
                for (i in 0 until image.width * image.height) {
                    val c = image.getPixel(i % image.width, i / image.width)
                    bins[(54 * ((c shr 16) and 255) + 183 * ((c shr 8) and 255) + 19 * (c and 255)) / 256]++
                }
                image.recycle()
                vm.bins = bins
                vm.updateMeter()
            }
        }
    }
}

@Composable
private fun Framing(
    state: CameraUiState,
    point: Offset?,
) {
    val fraction =
        androidx.compose.animation.core.animateFloatAsState(
            state.ratio.shortSide.toFloat() / state.ratio.longSide,
            label = "Ratio",
        )
    Canvas(Modifier.fillMaxSize()) {
        val w = minOf(size.width, size.height * fraction.value)
        val h = minOf(size.height, size.width / fraction.value)
        val x = (size.width - w) / 2
        val y = (size.height - h) / 2
        val matte = Color.Black.copy(alpha = 0.62f)
        drawRect(matte, size = Size(x, size.height))
        drawRect(matte, Offset(x + w, 0f), Size(x, size.height))
        drawRect(matte, size = Size(size.width, y))
        drawRect(matte, Offset(0f, y + h), Size(size.width, y))
        for (i in 0..1) for (j in 0..1) {
            val corner = Offset(x + i * w, y + j * h)
            val len = 18.dp.toPx()
            drawLine(Color.White, corner, corner + Offset(len * (1 - 2 * i), 0f), 4f)
            drawLine(Color.White, corner, corner + Offset(0f, len * (1 - 2 * j)), 4f)
        }
        if (state.gridEnabled) {
            for (i in 1..2) {
                val a = x + i * w / 3
                val b = y + i * h / 3
                drawLine(Color.White.copy(alpha = .5f), Offset(a, y), Offset(a, y + h))
                drawLine(Color.White.copy(alpha = .5f), Offset(x, b), Offset(x + w, b))
            }
        }
        point?.let { drawCircle(FrmlnColors.AccentOrange, 24.dp.toPx(), it, style = Stroke(4f)) }
    }
}

private fun Modifier.ratioDrag(
    vm: CameraViewModel,
    open: () -> Unit,
) = pointerInput(vm) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val edge = 24.dp.toPx()
        val right = down.position.x >= size.width - edge
        var steps = 0
        do {
            val change = awaitPointerEvent().changes.first()
            val delta = change.position - down.position
            if (abs(delta.x) > 1.5f * abs(delta.y) && abs(delta.x) >= 12.dp.toPx()) {
                change.consume()
                if (right) {
                    val duration = (change.uptimeMillis - down.uptimeMillis).coerceAtLeast(1)
                    val fast = -delta.x * 1000 / duration >= 600.dp.toPx()
                    if (!change.pressed && (delta.x <= -64.dp.toPx() || fast)) open()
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

@Composable
internal fun LiveFinder(
    state: CameraUiState,
    vm: CameraViewModel,
) {
    var settings by remember { mutableStateOf(false) }
    var point by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(point) {
        delay(1100)
        point = null
    }
    LaunchedEffect(state.notice) {
        if (state.notice.endsWith("saved")) {
            delay(1800)
            vm.clearNotice()
        }
    }
    val feed = remember(vm) { Feed(vm) }
    DisposableEffect(vm) { onDispose { vm.detach() } }
    Box(
        Modifier.fillMaxSize().ratioDrag(vm) { settings = true }.pointerInput(vm) {
            detectTapGestures { p ->
                point = p
                vm.focus(p.x / size.width, p.y / size.height)
            }
        },
    ) {
        AndroidView(factory = {
                ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = feed
                feed.view = this
            }
        }, modifier = Modifier.fillMaxSize())
        Framing(state, point)
        TextButton(onClick = { settings = true }, modifier = Modifier.align(Alignment.TopEnd)) {
            Text(
                "SET",
                color = Color.White,
                modifier = Modifier.background(Color.Black.copy(alpha = .55f)).padding(6.dp),
            )
        }
        if (state.notice.isNotEmpty()) {
            Text(
                state.notice,
                color = Color.White,
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .padding(12.dp).background(Color.Black.copy(alpha = .7f)).padding(6.dp),
            )
        }
    }
    if (settings) {
        QuickSettings(state, vm) { settings = false }
    }
}

@Composable
private fun QuickSettings(
    state: CameraUiState,
    vm: CameraViewModel,
    close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        containerColor = FrmlnColors.ModuleSurface,
        title = { Text("Quick settings", color = Color.White) },
        text = { Text("RAW-Only skips JPEG development", color = Color.White) },
        confirmButton = {
            TextButton(onClick = {
                vm.toggleCaptureFormat()
            }) { Text(state.captureFormat.label, color = FrmlnColors.AccentOrange) }
        },
        dismissButton = { TextButton(onClick = close) { Text("Done", color = Color.White) } },
    )
}
