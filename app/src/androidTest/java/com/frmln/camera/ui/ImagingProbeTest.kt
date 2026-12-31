@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.frmln.camera.camera.MosaicBins
import com.frmln.camera.camera.SensorNegative
import com.frmln.camera.gpu.CpuDevelopBackend
import com.frmln.camera.gpu.NoiseReduction
import com.frmln.imaging.CpuUpscalerFallback
import com.frmln.imaging.ImagingSession
import com.frmln.imaging.UpscalerEngine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class ImagingProbeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun upscaleEdgesAndRamps() {
        val input = Bitmap.createBitmap(85, 143, Bitmap.Config.ARGB_8888)
        repeat(143) { y ->
            repeat(85) { x ->
                val v =
                    if (y < 24) {
                        x * 3
                    } else if (x + 40 < y) {
                        32
                    } else {
                        210
                    }
                input.setPixel(x, y, -16777216 or (v * 65793))
            }
        }
        val output = Bitmap.createBitmap(170, 286, Bitmap.Config.ARGB_8888)
        CpuUpscalerFallback.render(input, output, .35f)
        checkPixels(output)
        ImagingSession(context).use { session ->
            runBlocking {
                val engine = UpscalerEngine(session)
                assertSame(input, engine.scale(input, 1f, .35f))
                val mid = engine.scale(input, 1.5f, .35f)
                assertEquals(128, mid.width)
                assertEquals(215, mid.height)
                output.eraseColor(0)
                val gpu = withContext(session.thread.dispatcher) { session.manager.upscale(input, output, .35f) }
                if (InstrumentationRegistry.getArguments().getString("requireGpu") == "true") {
                    assertTrue("GPU path failed", gpu)
                }
                assumeTrue("GPU unavailable", gpu)
                checkPixels(output)
            }
        }
    }

    private fun checkPixels(output: Bitmap) {
        for (y in 55 until output.height) {
            for (x in 0 until output.width) {
                val v = output.getPixel(x, y) and 255
                assertTrue(v in 32..210)
                if (y > x + 84) assertEquals(32, v)
                if (y < x + 76) assertEquals(210, v)
            }
        }
        for (x in 10..150) {
            val delta = (output.getPixel(x + 1, 10) and 255) - (output.getPixel(x, 10) and 255)
            assertTrue("ramp step $delta at $x", delta in 1..2)
        }
    }

    @Test
    fun pairGrantsReadAccessOnly() {
        val jpg = android.net.Uri.parse("content://media/images/31")
        val raw = android.net.Uri.parse("content://media/images/32")
        val intent = editorIntent(jpg, listOf(jpg, raw))
        assertEquals(jpg, intent.data)
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        val clip = requireNotNull(intent.clipData)
        assertEquals(2, clip.itemCount)
        assertEquals(jpg, clip.getItemAt(0).uri)
        assertEquals(raw, clip.getItemAt(1).uri)
    }

    @Test
    fun interruptedJobPreservesShutter() {
        val store = com.frmln.camera.queue.DevelopJobStore(context.cacheDir)
        val dir = File(store.root, "probe").apply { mkdirs() }
        val timestamp = 1798713000123L
        store.save(dir, org.json.JSONObject().put("status", "DEVELOPING").put("captureEpochMs", timestamp))
        store.recoverInterrupted(dir)
        assertEquals("PENDING", store.load(dir).getString("status"))
        assertEquals(timestamp, store.load(dir).getLong("captureEpochMs"))
    }

    @Test
    fun importNativeCrop() {
        val dir = context.filesDir
        val source = File(dir, "sample.dng")
        assumeTrue(source.exists())
        val raw = File(dir, "plane")
        val size = 512
        val tile = File(dir, "tile")
        val params =
            RandomAccessFile(source, "r").use {
                val dng = SensorNegative(it)
                dng.extract(raw, MosaicBins(dng.width, dng.height, 0))
                val left = (dng.width - size) / 4 * 2
                val top = (dng.height - size) / 4 * 2
                RandomAccessFile(raw, "r").use { io ->
                    tile.outputStream().use { out ->
                        val row = ByteArray(size * 2)
                        repeat(size) { y ->
                            io.seek(2L * ((top + y) * dng.width + left))
                            io.readFully(row)
                            out.write(row)
                        }
                    }
                }
                dng.parameters().apply {
                    this[14] -= left
                    this[15] -= top
                }
            }
        NoiseReduction.entries.forEach { mode ->
            val p = params + mode.level(8000)
            File(dir, mode.name).outputStream().buffered().use { stream ->
                val data = java.io.DataOutputStream(stream)
                CpuDevelopBackend().linear(tile, size, size, p) { _, r, g, b ->
                    val y = .2126f * r + .7152f * g + .0722f * b
                    check(y.isFinite() && r.isFinite() && b.isFinite())
                    data.writeFloat(y)
                    data.writeFloat(r - y)
                    data.writeFloat(b - y)
                }
            }
        }
    }

    @Test
    fun importJpeg() {
        val dir = context.filesDir
        val source = File(dir, "sample.jpg")
        assumeTrue(source.exists())
        val bmp = BitmapFactory.decodeFile(source.path)
        ImagingSession(context).use { session ->
            runBlocking {
                for (factor in listOf(1.5f, 2f)) {
                    val scaled = UpscalerEngine(session).scale(bmp, factor, .35f)
                    File(
                        dir,
                        "out$factor.jpg",
                    ).outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 98, it) }
                    scaled.recycle()
                }
            }
        }
    }
}
