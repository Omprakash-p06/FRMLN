@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.view.TextureView
import androidx.test.platform.app.InstrumentationRegistry
import com.frmln.camera.camera.Crop
import com.frmln.camera.gpu.BandedDevelopEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class RenderTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val table = Cube("Black", 17, FloatArray(3), FloatArray(3) { 1f }, FloatArray(17 * 17 * 17 * 3))

    @Test fun preview() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrument.runOnMainSync {
                val view = TextureView(context)
                val grade = PreviewGrade(view)
                LookId.entries.forEach { look ->
                    val s =
                        CameraUiState(look = look, cube = table, focus = 1f, assists = setOf(Tool.PEAK, Tool.ZEBRA))
                    grade.apply(view, s)
                }
            }
        }
    }

    @Test fun storage() {
        val root = File(context.cacheDir, "cube-test")
        val store = CubeStore(root)
        val src = "TITLE \"Test\"\nLUT_3D_SIZE 17\n" + "1 0 0\n".repeat(17 * 17 * 17)
        val id = store.save(src.byteInputStream(), "test")
        try {
            assertEquals("Test", CubeStore(root).read(id).title)
            assertEquals(id, store.save(src.byteInputStream(), "test"))
            File(root, "luts/$id/rgb").writeBytes(byteArrayOf(0))
            check(runCatching { store.read(id) }.isFailure)
        } finally {
            store.delete(id)
        }
        check(store.ids().isEmpty())
    }

    @Test fun strips() = checkStrips(false)

    @Test fun portableStrips() = checkStrips(true)

    private fun checkStrips(portable: Boolean) {
        val raw = File.createTempFile("synthetic", ".raw", context.cacheDir)
        val out = File.createTempFile("render", ".jpg", context.cacheDir)
        try {
            raw.writeBytes(ByteArray(128 * 130 * 2) { if (it % 2 == 0)180.toByte() else 0 })
            BandedDevelopEngine(context, portable).use { gpu ->
                gpu.verify()
                val p = FloatArray(50) + Directions.load(context, LookId.NEUT).data
                listOf(9, 10, 11, 12, 13, 16, 17, 18, 22, 26, 28, 40, 41, 42, 43).forEach { p[it] = 1f }
                p[8] = 1000f
                p[33] = 0.00001f
                for (mix in listOf(0, 50, 100)) {
                    val params = table.pack(p, mix)
                    gpu.render(raw, 128 to 130, Crop(0, 0, 128, 130), params, out)
                    val bitmap = BitmapFactory.decodeFile(out.path)
                    repeat(130) { y ->
                        val pixel = bitmap.getPixel(64, y)
                        assertEquals(118.0 * (1 - mix / 100.0), Color.red(pixel).toDouble(), 2.0)
                        assertEquals(Color.blue(pixel), Color.red(pixel))
                    }
                    bitmap.recycle()
                }
            }
        } finally {
            raw.delete()
            out.delete()
        }
    }
}
