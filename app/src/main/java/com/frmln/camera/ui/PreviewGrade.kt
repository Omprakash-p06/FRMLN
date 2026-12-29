@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.TextureView
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RequiresApi(33)
internal class PreviewGrade(view: TextureView) {
    private val shader =
        RuntimeShader(view.context.assets.open("shaders/preview.agsl").bufferedReader().use { it.readText() })
    private var base: LookId? = null
    private var last: Cube? = null
    private var effect: RenderEffect? = null
    private var options = emptyList<Any?>()

    fun apply(
        view: TextureView,
        s: CameraUiState,
    ) {
        val key = listOf(s.look, s.assists, s.focus >= 0, s.cube, s.mix)
        if (options == key)return
        if (base != s.look) {
            val dir = pack(Directions.load(view.context, s.look))
            shader.setInputBuffer("directions", BitmapShader(dir, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            base = s.look
        }
        val lut = s.cube
        if (lut !== last || effect == null) {
            val bitmap = pack(lut)
            shader.setInputBuffer("cube", BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            shader.setFloatUniform("n", lut?.n?.toFloat() ?: 2f)
            shader.setFloatUniform("lo", lut?.low ?: FloatArray(3))
            shader.setFloatUniform("hi", lut?.high ?: FloatArray(3) { 1f })
            last = lut
        }
        shader.setFloatUniform("strength", if (lut == null)0f else s.mix / 100f)
        shader.setFloatUniform("look", s.look.ordinal.toFloat())
        shader.setFloatUniform("peak", if (Tool.PEAK in s.assists && s.focus >= 0)1f else 0f)
        shader.setFloatUniform("zebra", if (Tool.ZEBRA in s.assists)1f else 0f)
        effect = RenderEffect.createRuntimeShaderEffect(shader, "feed")
        view.setRenderEffect(effect)
        options = key
    }

    // putShort writes the raw IEEE binary16 bits into the RGBA_F16 pixel buffer.
    @android.annotation.SuppressLint("HalfFloat")
    private fun pack(lut: Cube?): Bitmap {
        val nodes = lut?.data ?: FloatArray(3)
        val rows = (nodes.size / 3 + 511) / 512
        val bitmap = Bitmap.createBitmap(512, rows, Bitmap.Config.RGBA_F16)
        val buffer = ByteBuffer.allocateDirect(bitmap.byteCount).order(ByteOrder.nativeOrder())
        nodes.forEachIndexed { i, value ->
            buffer.putShort(android.util.Half.toHalf(value))
            if (i % 3 == 2)buffer.putShort(android.util.Half.toHalf(1f))
        }
        buffer.rewind()
        bitmap.copyPixelsFromBuffer(buffer)
        return bitmap
    }
}
