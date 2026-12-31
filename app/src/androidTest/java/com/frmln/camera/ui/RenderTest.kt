@file:Suppress("MagicNumber", "TooManyFunctions", "LongMethod")

package com.frmln.camera.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import androidx.test.platform.app.InstrumentationRegistry
import com.frmln.camera.camera.Crop
import com.frmln.camera.camera.PhotoCredentials
import com.frmln.camera.gpu.AndroidGpuEnvironment
import com.frmln.camera.gpu.BandedDevelopEngine
import com.frmln.camera.gpu.CpuDevelopBackend
import com.frmln.camera.gpu.EvictionScheduler
import com.frmln.camera.gpu.GpuCapabilityProfiler
import com.frmln.camera.gpu.GpuEnvironment
import com.frmln.camera.gpu.GpuExecutor
import com.frmln.camera.gpu.GpuResourceManager
import com.frmln.camera.gpu.GpuState
import com.frmln.camera.gpu.MemoryBudgetPlanner
import com.frmln.camera.gpu.RenderBackend
import com.frmln.camera.gpu.RendererCompatibilityStore
import com.frmln.camera.gpu.RendererTier
import com.frmln.camera.gpu.SharedPreferencesStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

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
                    gpu.render(raw, 128 to 130, Crop(0, 0, 128, 130), params, out, 0)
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

    @Test fun cpuMatchesGpuPixelsWithToneAndLutMix() {
        val width = 128
        val height = 96
        val raw = syntheticRaw(width, height)
        val gpuOut = File.createTempFile("gpu-parity", ".jpg", context.cacheDir)
        val cpuOut = File.createTempFile("cpu-parity", ".jpg", context.cacheDir)
        try {
            val cpu = CpuDevelopBackend()
            cpu.verify()
            BandedDevelopEngine(context, false).use { gpu ->
                gpu.verify()
                for (mix in listOf(0, 50)) {
                    val params = renderParams(mix)
                    gpu.render(raw, width to height, Crop(0, 0, width, height), params.copyOf(), gpuOut, 64)
                    cpu.render(raw, width to height, Crop(0, 0, width, height), params.copyOf(), cpuOut, 32)
                    compareBitmaps(gpuOut, cpuOut, width, height, "mix=$mix")
                }
            }
        } finally {
            raw.delete()
            gpuOut.delete()
            cpuOut.delete()
        }
    }

    @Test fun cpuSignedOutputParity() {
        val width = 128
        val height = 96
        val raw = syntheticRaw(width, height)
        val out = File.createTempFile("cpu-signed", ".jpg", context.cacheDir)
        try {
            val cpu = CpuDevelopBackend()
            cpu.verify()
            cpu.render(raw, width to height, Crop(0, 0, width, height), renderParams(0), out, 32)
            val before = BitmapFactory.decodeFile(out.path)
            checkNotNull(before)
            val state = CameraUiState(look = LookId.NEUT)
            val badge = PhotoCredentials.sign(out, state)
            assertTrue(badge == C2paBadgeStatus.KEYSTORE_LOCAL || badge == C2paBadgeStatus.STRONGBOX_LOCAL)
            assertTrue(PhotoCredentials.valid(out))
            assertNotNull(PhotoCredentials.signerIdentity(out))
            val after = BitmapFactory.decodeFile(out.path)
            checkNotNull(after)
            assertEquals(before.width, after.width)
            assertEquals(before.height, after.height)
            for (y in 0 until height step 8) {
                for (x in 0 until width step 8) {
                    assertEquals(before.getPixel(x, y), after.getPixel(x, y))
                }
            }
            before.recycle()
            after.recycle()
        } finally {
            raw.delete()
            out.delete()
        }
    }

    @Test fun managerStartCacheRetestAndDevelop() {
        val prefs = context.getSharedPreferences("rc5-manager-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val raw = syntheticRaw(128, 96)
        val out = File.createTempFile("manager-out", ".jpg", context.cacheDir)
        val env = CountingEnvironment(AndroidGpuEnvironment(context))
        val states = mutableListOf<GpuState>()
        val manager = manager(env, prefs, states)
        try {
            manager.start()
            val state = states.last()
            assertTrue("state=$state", state is GpuState.Ready)
            val tier = RendererCompatibilityStore(SharedPreferencesStorage(prefs)).lastTier()
            assertTrue("tier=$tier", tier != RendererTier.CPU_FALLBACK)
            assertEquals(tier.label, (state as GpuState.Ready).detail)
            assertEquals(1, env.verifyCount)
            val records = RendererCompatibilityStore(SharedPreferencesStorage(prefs)).records()
            assertTrue(records.any { it.tier == tier })

            val developed = manager.develop(raw, 128 to 96, Crop(0, 0, 128, 96), renderParams(0), out)
            assertTrue(developed == tier || developed == RendererTier.CPU_FALLBACK)
            val bitmap = BitmapFactory.decodeFile(out.path)
            checkNotNull(bitmap)
            assertTrue(Color.red(bitmap.getPixel(64, 48)) > 0)
            bitmap.recycle()

            manager.retest()
            assertTrue(states.last() is GpuState.Ready)
            assertEquals(tier, RendererCompatibilityStore(SharedPreferencesStorage(prefs)).lastTier())

            manager.close()
            val secondStates = mutableListOf<GpuState>()
            val second = manager(env, prefs, secondStates)
            try {
                second.start()
                assertTrue(secondStates.last() is GpuState.Ready)
                assertEquals(tier, RendererCompatibilityStore(SharedPreferencesStorage(prefs)).lastTier())
                assertEquals("cached verdict should skip verify", 2, env.verifyCount)
            } finally {
                second.close()
            }
        } finally {
            runCatching { manager.close() }
            raw.delete()
            out.delete()
            prefs.edit().clear().commit()
        }
    }

    @Test fun renderLatencyAndMemorySamples() {
        val width = 128
        val height = 96
        val raw = syntheticRaw(width, height)
        val gpuOut = File.createTempFile("gpu-perf", ".jpg", context.cacheDir)
        val cpuOut = File.createTempFile("cpu-perf", ".jpg", context.cacheDir)
        try {
            val cpu = CpuDevelopBackend()
            cpu.verify()
            val cpuTimes = mutableListOf<Long>()
            for (i in 0 until 4) {
                val params = renderParams(0)
                val start = SystemClock.elapsedRealtime()
                cpu.render(raw, width to height, Crop(0, 0, width, height), params, cpuOut, 32)
                if (i > 0) cpuTimes += SystemClock.elapsedRealtime() - start
            }
            val memBefore = memorySample()
            BandedDevelopEngine(context, false).use { gpu ->
                gpu.verify()
                val gpuTimes = mutableListOf<Long>()
                for (i in 0 until 4) {
                    val params = renderParams(0)
                    val start = SystemClock.elapsedRealtime()
                    gpu.render(raw, width to height, Crop(0, 0, width, height), params, gpuOut, 64)
                    if (i > 0) gpuTimes += SystemClock.elapsedRealtime() - start
                }
                Log.i(
                    "FRMLN",
                    "rc5 perf gpu=${gpuTimes.joinToString(",")}ms cpu=${cpuTimes.joinToString(",")}ms " +
                        "memBefore=$memBefore memAfter=${memorySample()}",
                )
            }
        } finally {
            raw.delete()
            gpuOut.delete()
            cpuOut.delete()
        }
    }

    private fun manager(
        env: GpuEnvironment,
        prefs: android.content.SharedPreferences,
        states: MutableList<GpuState>,
    ): GpuResourceManager =
        GpuResourceManager(
            environment = env,
            store = RendererCompatibilityStore(SharedPreferencesStorage(prefs)),
            executor = GpuExecutor { it() },
            scheduler = EvictionScheduler { _, _ -> {} },
            onState = { states += it },
            log = { Log.i("FRMLN", it) },
        )

    private fun memorySample(): String {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val availKb = mem.availMem / 1024
        return "pss=${info.totalPss}KB dirty=${info.totalPrivateDirty}KB avail=${availKb}KB low=${mem.lowMemory}"
    }

    private fun syntheticRaw(
        width: Int,
        height: Int,
    ): File {
        val file = File.createTempFile("synthetic", ".raw", context.cacheDir)
        val bytes = ByteArray(width * height * 2)
        var i = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val site = (x and 1) + 2 * (y and 1)
                val dx = x - width / 2
                val dy = y - height / 2
                val window = (dx * dx + dy * dy).coerceAtMost(2000)
                val base = 110 + ((x * 5 + y * 3) / 4)
                val color =
                    when (site) {
                        0 -> 80 - window / 60
                        1 -> 10
                        else -> 0
                    }
                val v = (base + color).coerceIn(10, 900)
                bytes[i++] = (v and 255).toByte()
                bytes[i++] = ((v shr 8) and 255).toByte()
            }
        }
        file.writeBytes(bytes)
        return file
    }

    @Test fun compareShadowNoise() {
        val raw = syntheticRaw(256, 192)
        val target = File.createTempFile("shadow", ".jpg", context.cacheDir)
        val random = java.util.Random(42)
        val data = java.nio.ByteBuffer.allocate(256 * 192 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(256 * 192) {
            val signal = if (it % 256 < 128) 60 else 500
            data.putShort((signal + random.nextGaussian() * 12).toInt().toShort())
        }
        raw.writeBytes(data.array())
        try {
            BandedDevelopEngine(context, false).use { gpu ->
                gpu.verify()
                val noise = mutableMapOf<Float, Double>()
                for (k in listOf(0f, 0.45f, 0.75f, 0.75f, 0.45f, 0f)) {
                    val p = renderParams(0)
                    p[33] = 0.000144f
                    p[44] = k
                    val start = SystemClock.elapsedRealtimeNanos()
                    gpu.render(raw, 256 to 192, Crop(0, 0, 256, 192), p, target, 64)
                    val ns = SystemClock.elapsedRealtimeNanos() - start
                    val bitmap = requireNotNull(android.graphics.BitmapFactory.decodeFile(target.path))
                    val values = List(96 * 160) { bitmap.getPixel(16 + it % 96, 16 + it / 96) shr 8 and 255 }
                    val mean = values.average()
                    val sd = kotlin.math.sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
                    val edge =
                        List(160) {
                            val a = bitmap.getPixel(129, it + 16) shr 8 and 255
                            val b = bitmap.getPixel(126, it + 16) shr 8 and 255
                            a - b
                        }.average()
                    bitmap.recycle()
                    Log.i("FRMLN", "shadow k=$k ns=$ns mean=$mean sd=$sd edge=$edge")
                    check(edge > 30 && sd > 0)
                    noise[k] = sd
                }
                check(noise.getValue(0f) > noise.getValue(0.45f))
                check(noise.getValue(0.45f) > noise.getValue(0.75f))
            }
        } finally {
            raw.delete()
            target.delete()
        }
    }

    private fun renderParams(mix: Int): FloatArray {
        val p = FloatArray(50) + Directions.load(context, LookId.NEUT).data
        listOf(9, 10, 11, 12, 13, 16, 17, 18, 22, 26, 28, 40, 41, 42, 43).forEach { p[it] = 1f }
        p[8] = 1000f
        p[33] = 0.00001f
        return table.pack(p, mix)
    }

    private fun compareBitmaps(
        gpuOut: File,
        cpuOut: File,
        width: Int,
        height: Int,
        label: String,
    ) {
        val a = BitmapFactory.decodeFile(gpuOut.path)
        val b = BitmapFactory.decodeFile(cpuOut.path)
        checkNotNull(a)
        checkNotNull(b)
        var sum = 0L
        var count = 0
        var max = 0
        for (y in 0 until height step 2) {
            for (x in 0 until width step 2) {
                val pa = a.getPixel(x, y)
                val pb = b.getPixel(x, y)
                for (shift in intArrayOf(16, 8, 0)) {
                    val diff = abs(((pa shr shift) and 255) - ((pb shr shift) and 255))
                    sum += diff
                    count += 1
                    if (diff > max) max = diff
                }
            }
        }
        val mean = sum.toDouble() / count
        Log.i("FRMLN", "rc5 parity $label meanAbs=$mean max=$max")
        check(mean < 2.0) { "CPU/GPU $label mean difference $mean" }
        check(max <= 24) { "CPU/GPU $label max difference $max" }
        a.recycle()
        b.recycle()
    }

    private class CountingEnvironment(private val delegate: GpuEnvironment) : GpuEnvironment {
        var verifyCount = 0

        override fun memorySnapshot(): MemoryBudgetPlanner.MemorySnapshot = delegate.memorySnapshot()

        override fun identity(): GpuCapabilityProfiler.Identity = delegate.identity()

        override fun shaderHash(): String = delegate.shaderHash()

        override fun createGpuBackend(
            portable: Boolean,
            onDeviceLost: (String) -> Unit,
        ): RenderBackend = Counted(delegate.createGpuBackend(portable, onDeviceLost))

        override fun createCpuBackend(): RenderBackend = delegate.createCpuBackend()

        private inner class Counted(private val inner: RenderBackend) : RenderBackend by inner {
            override fun verify() {
                verifyCount += 1
                inner.verify()
            }
        }
    }
}
