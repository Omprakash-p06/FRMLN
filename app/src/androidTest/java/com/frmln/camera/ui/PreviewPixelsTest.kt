@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.HardwareBufferRenderer
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.view.TextureView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@SdkSuppress(minSdkVersion = 34)
class PreviewPixelsTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    private fun render(s: CameraUiState): Bitmap {
        val node = RenderNode("Preview test")
        node.setPosition(0, 0, 128, 128)
        val canvas = node.beginRecording()
        canvas.drawColor(Color.rgb(118, 118, 118))
        canvas.drawRect(64f, 0f, 128f, 128f, Paint().apply { color = Color.WHITE })
        node.endRecording()
        runner.runOnMainSync {
            val view = TextureView(runner.targetContext)
            val grade = PreviewGrade(view)
            grade.apply(view, s)
            val field = PreviewGrade::class.java.getDeclaredField("effect")
            field.isAccessible = true
            node.setRenderEffect(field.get(grade) as RenderEffect)
        }
        val flags = HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
        HardwareBuffer.create(128, 128, HardwareBuffer.RGBA_8888, 1, flags).use { buffer ->
            HardwareBufferRenderer(buffer).use { renderer ->
                renderer.setContentRoot(node)
                val ready = CompletableFuture<Boolean>()
                renderer.obtainRenderRequest().draw({ it.run() }) { result ->
                    ready.complete(result.status == 0 && result.fence.use { it.awaitForever() })
                }
                check(ready.get(5, TimeUnit.SECONDS))
                val hardware = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, null))
                return checkNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
            }
        }
    }

    @Test fun intensity() {
        val cube = Cube("Black", 17, FloatArray(3), FloatArray(3) { 1f }, FloatArray(17 * 17 * 17 * 3))
        for (mix in listOf(0, 50, 100)) {
            val image = render(CameraUiState(cube = cube, mix = mix))
            val pixel = image.getPixel(32, 32)
            assertEquals(118.0 * (1 - mix / 100.0), Color.red(pixel).toDouble(), 2.0)
            image.recycle()
        }
    }

    @Test fun previewOnly() {
        val state = CameraUiState(assists = setOf(Tool.PEAK))
        val base = render(CameraUiState())
        val auto = render(state)
        check(base.sameAs(auto))
        val manual = render(state.copy(focus = 1f))
        check(base.getPixel(63, 32) != manual.getPixel(63, 32))
        val bright = Cube("White", 17, FloatArray(3), FloatArray(3) { 1f }, FloatArray(17 * 17 * 17 * 3) { 1f })
        val zebra = render(CameraUiState(cube = bright, assists = setOf(Tool.ZEBRA)))
        check((0..7).map { zebra.getPixel(it + 32, 32) }.distinct().size == 2)
    }
}
