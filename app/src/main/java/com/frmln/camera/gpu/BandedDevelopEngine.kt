package com.frmln.camera.gpu

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.webgpu.BackendType
import androidx.webgpu.BufferUsage
import androidx.webgpu.ErrorFilter
import androidx.webgpu.FeatureLevel
import androidx.webgpu.GPU
import androidx.webgpu.GPUAdapter
import androidx.webgpu.GPUBindGroupDescriptor
import androidx.webgpu.GPUBindGroupEntry
import androidx.webgpu.GPUBufferDescriptor
import androidx.webgpu.GPUCommandEncoder
import androidx.webgpu.GPUComputePipelineDescriptor
import androidx.webgpu.GPUComputeState
import androidx.webgpu.GPUDevice
import androidx.webgpu.GPUInstance
import androidx.webgpu.GPURequestAdapterOptions
import androidx.webgpu.GPURequestCallback
import androidx.webgpu.GPUShaderModuleDescriptor
import androidx.webgpu.GPUShaderSourceWGSL
import androidx.webgpu.MapMode
import androidx.webgpu.PowerPreference
import com.frmln.camera.camera.Crop
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs
import kotlin.math.min

@Suppress("MagicNumber")
class BandedDevelopEngine(context: Context, val portable: Boolean = false) : AutoCloseable {
    private val direct = Executor { it.run() }
    private val instance: GPUInstance
    private val adapter: GPUAdapter
    private val device: GPUDevice

    init {
        System.loadLibrary("webgpu_c_bundled")
        instance = GPU.createInstance()
        adapter = requestCompatibleAdapter()
        device = waitFor { adapter.requestDevice(direct, null, it) }
    }

    private fun requestCompatibleAdapter(): GPUAdapter {
        val attempts =
            listOf(
                "Core/Vulkan" to
                    GPURequestAdapterOptions().apply {
                        featureLevel = FeatureLevel.Core
                        powerPreference = PowerPreference.HighPerformance
                        backendType = BackendType.Vulkan
                    },
                "Compat/Vulkan" to
                    GPURequestAdapterOptions().apply {
                        featureLevel = FeatureLevel.Compatibility
                        powerPreference = PowerPreference.HighPerformance
                        backendType = BackendType.Vulkan
                    },
                "Compat/OpenGLES" to
                    GPURequestAdapterOptions().apply {
                        featureLevel = FeatureLevel.Compatibility
                        powerPreference = PowerPreference.HighPerformance
                        backendType = BackendType.OpenGLES
                    },
                "Default" to null,
                "Fallback" to
                    GPURequestAdapterOptions().apply {
                        featureLevel = FeatureLevel.Compatibility
                        forceFallbackAdapter = true
                    },
            )
        var lastError: Throwable? = null
        for ((label, options) in attempts) {
            val candidate = runCatching { waitFor { instance.requestAdapter(direct, options, it) } }
            if (candidate.isSuccess) {
                android.util.Log.i("FRMLN", "WebGPU adapter acquired via $label")
                return candidate.getOrThrow()
            }
            lastError = candidate.exceptionOrNull()
            android.util.Log.w("FRMLN", "WebGPU adapter attempt $label failed: ${lastError?.message}")
        }
        throw IllegalStateException("No WebGPU adapter (${lastError?.message ?: "unknown"})", lastError)
    }

    private fun <T> waitFor(start: (GPURequestCallback<T>) -> Unit): T {
        val result = CompletableFuture<T>()
        start(
            object : GPURequestCallback<T> {
                override fun onResult(value: T) {
                    result.complete(value)
                }

                override fun onError(error: Exception) {
                    result.completeExceptionally(error)
                }
            },
        )
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!result.isDone) {
            check(System.nanoTime() < deadline) { "GPU timeout" }
            instance.processEvents()
            LockSupport.parkNanos(200_000)
        }
        return result.get()
    }

    private fun <T> checked(block: () -> T): T {
        val scopes = listOf(ErrorFilter.Validation, ErrorFilter.OutOfMemory, ErrorFilter.Internal)
        scopes.forEach(device::pushErrorScope)
        try {
            return block()
        } finally {
            val errors = scopes.map { runCatching { waitFor<Int> { device.popErrorScope(direct, it) } } }
            errors.forEach { it.getOrThrow() }
        }
    }

    private val stages = if (portable) listOf("calibrate", "filterBand", "finishBand") else listOf("main")
    private val shaders =
        listOf("develop", "tone", "grade") +
            if (portable) listOf("portable") else listOf("spatial", "tiled")
    private val pipelines =
        checked {
            val source =
                shaders.joinToString("\n") {
                    context.assets.open("shaders/$it.wgsl").bufferedReader().use { reader -> reader.readText() }
                }
            val descriptor =
                GPUShaderModuleDescriptor.Builder().setShaderSourceWGSL(
                    GPUShaderSourceWGSL(source),
                ).build()
            device.createShaderModule(descriptor).use { module ->
                stages.map { stage ->
                    val compute = GPUComputeState.Builder(module).setEntryPoint(stage).build()
                    device.createComputePipeline(GPUComputePipelineDescriptor.Builder(compute).build())
                }
            }
        }
    private val queue = device.getQueue()
    private val layouts = pipelines.map { it.getBindGroupLayout(0) }

    private fun buffer(
        flags: Int,
        n: Int,
    ) = device.createBuffer(GPUBufferDescriptor.Builder(flags, n.toLong()).build())

    private fun bytes(n: Int) = ByteBuffer.allocateDirect(n).order(ByteOrder.LITTLE_ENDIAN)

    private inner class Bands(val width: Int, val params: FloatArray) : AutoCloseable {
        val bandRows = if (!portable && width in 2048..5000) 192 else 64
        val input = bytes(width * (bandRows + 20) * 2)
        private var uploaded = false
        private val header = bytes(40 * 4)
        val constants = bytes(params.size * 4)
        val size = width * bandRows * 4
        val raw = buffer(BufferUsage.Storage or BufferUsage.CopyDst, input.capacity())
        val config = buffer(BufferUsage.Storage or BufferUsage.CopyDst, constants.capacity())
        val output = buffer(BufferUsage.Storage or BufferUsage.CopySrc, size)
        val read = buffer(BufferUsage.MapRead or BufferUsage.CopyDst, size)
        private val scratch =
            if (portable) {
                listOf(
                    buffer(BufferUsage.Storage or BufferUsage.CopySrc, width * (bandRows + 16) * 16),
                    buffer(BufferUsage.Storage, (width + 8) * (bandRows + 8) * 24),
                )
            } else {
                emptyList()
            }
        private val chain = listOf(raw) + scratch + output
        private val groups =
            layouts.mapIndexed { index, layout ->
                device.createBindGroup(
                    GPUBindGroupDescriptor.Builder(layout).setEntries(
                        arrayOf(chain[index], config, chain[index + 1]).mapIndexed {
                                i,
                                b,
                            ->
                            GPUBindGroupEntry.Builder(i).setBuffer(b).build()
                        }.toTypedArray(),
                    ).build(),
                )
            }

        fun load(
            io: RandomAccessFile,
            row: ByteArray,
            y: Int,
            count: Int,
            height: Int,
        ) {
            input.clear()
            if (y >= 10 && y + count + 10 <= height) {
                io.seek((y - 10) * width * 2L)
                input.limit((count + 20) * width * 2)
                while (input.hasRemaining())check(io.channel.read(input) > 0)
                return
            }
            repeat(count + 20) { index ->
                val line = abs(y + index - 10)
                io.seek(min(line, 2 * height - 2 - line) * width * 2L)
                io.readFully(row)
                input.put(row)
            }
        }

        fun anchors(
            io: RandomAccessFile,
            row: ByteArray,
            height: Int,
        ) {
            params[37] = Math.round(min(width, height) / 512f).coerceIn(2, 4).toFloat()
            params[38] = height.toFloat()
            params[39] = 1f
            val samples = ArrayList<Float>()
            for (y in 0 until height step bandRows) {
                val count = min(bandRows, height - y)
                load(io, row, y, count, height)
                execute(y, count) { bytes ->
                    val values = bytes.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    for (j in 0 until count step 16) {
                        for (x in 0 until width step 16) {
                            val v = values.get((j / 16) * ((width + 15) / 16) + x / 16)
                            if (v.isFinite() && v > 0f)samples.add(v)
                        }
                    }
                }
            }
            ToneAnchors.calculate(samples).copyInto(params, 34)
            params[39] = 0f
        }

        private fun dispatch(
            encoder: GPUCommandEncoder,
            rows: Int,
            sampling: Boolean,
        ) {
            val count = if (sampling) 1 else pipelines.size
            for (stage in 0 until count) {
                val x = if (sampling) (width + 15) / 16 else width + if (stage == 1) 8 else 0
                val y = if (sampling) (rows + 15) / 16 else rows + 16 - stage * 8
                val dispatchX = if (portable) (x + 7) / 8 else (width + 15) / 16
                val dispatchY = if (portable) (y + 7) / 8 else (rows + 15) / 16
                encoder.beginComputePass().use {
                    it.setPipeline(pipelines[stage])
                    it.setBindGroup(0, groups[stage])
                    it.dispatchWorkgroups(dispatchX, dispatchY)
                    it.end()
                }
            }
        }

        fun execute(
            y: Int,
            rows: Int,
            consume: (ByteBuffer) -> Unit,
        ) {
            params[0] = width.toFloat()
            params[1] = rows.toFloat()
            params[2] = y.toFloat()
            val sampling = params[39] > 0
            val groupsX = (width + 15) / 16
            val groupsY = (rows + 15) / 16
            val length = if (sampling) groupsX * groupsY * 4L else width * rows * 4L
            if (!uploaded) {
                constants.asFloatBuffer().put(params)
                queue.writeBuffer(config, 0, constants)
                uploaded = true
            } else {
                header.asFloatBuffer().put(params, 0, 40)
                queue.writeBuffer(config, 0, header)
            }
            input.rewind()
            queue.writeBuffer(raw, 0, input)

            device.createCommandEncoder().use { encoder ->
                dispatch(encoder, rows, sampling)
                // Anchor sampling stops after calibration, before the final output pass.
                val source = if (sampling) chain[1] else output
                encoder.copyBufferToBuffer(source, 0, read, 0, length)
                encoder.finish().use { queue.submit(arrayOf(it)) }
            }
            waitFor<Unit> { read.mapAsync(MapMode.Read, 0, length, direct, it) }
            try {
                consume(read.getConstMappedRange(0, length))
            } finally {
                read.unmap()
            }
        }

        override fun close() {
            groups.forEach { it.close() }
            (scratch + listOf(read, output, config, raw)).forEach {
                it.destroy()
                it.close()
            }
        }
    }

    fun verify() =
        checked {
            val p = FloatArray(44)
            for (i in listOf(8, 9, 10, 11, 12, 13, 16, 17, 18, 22, 26, 28, 40, 41, 42, 43))p[i] = 1f
            p[8] = 1000f
            p[33] = 0.00001f
            p[35] = kotlin.math.log2(0.18f)
            p[37] = 2f
            p[38] = 16f
            Bands(64, p).use { bands ->
                repeat(4) { pattern ->
                    p[3] = pattern.toFloat()
                    val mosaic =
                        ShortArray(64 * 36) { i ->
                            val site = (i % 2) + 2 * ((i / 64) % 2)
                            if (i % 64 >= 32 && site == pattern) 350 else 180
                        }
                    bands.input.asShortBuffer().put(mosaic)
                    p[39] = 1f
                    bands.execute(0, 16) { data ->
                        val anchor = data.order(ByteOrder.LITTLE_ENDIAN).getFloat(0)
                        check(kotlin.math.abs(anchor - 0.18f) < 0.001f) { "anchor $anchor CFA$pattern" }
                    }
                    p[39] = 0f
                    bands.execute(0, 16) { data ->
                        repeat(1024) { index ->
                            val b = data.get().toInt() and 255
                            val g = data.get().toInt() and 255
                            val r = data.get().toInt() and 255
                            check(data.get().toInt() == -1)
                            if (index % 64 < 26) {
                                check(b in 114..122 && g in 114..122 && r in 114..122) {
                                    "gray $r/$g/$b CFA$pattern pixel $index"
                                }
                            }
                            if (index % 64 >= 34) check(r > b && r > g) { "GPU CFA mismatch" }
                        }
                    }
                }
            }
        }

    @Suppress("LongParameterList")
    fun render(
        file: File,
        dimensions: Pair<Int, Int>,
        crop: Crop,
        params: FloatArray,
        target: File,
        onBandProgress: (Float) -> Unit = {},
    ) = checked {
        val (width, height) = dimensions
        val started = android.os.SystemClock.elapsedRealtime()
        val bitmap = createBitmap(crop.width, crop.height)
        try {
            RandomAccessFile(file, "r").use { io ->
                Bands(width, params).use { bands ->
                    val row = ByteArray(width * 2)
                    bands.anchors(io, row, height)
                    val colors = IntArray(crop.width * bands.bandRows)
                    for (top in 0 until crop.height step bands.bandRows) {
                        val count = min(bands.bandRows, crop.height - top)
                        val y = top + crop.y
                        bands.load(io, row, y, count, height)
                        bands.execute(y, count) { data ->
                            val words = data.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                            repeat(count) { j ->
                                words.position(j * width + crop.x)
                                words.get(colors, j * crop.width, crop.width)
                            }
                        }
                        bitmap.setPixels(colors, 0, crop.width, 0, top, crop.width, count)
                        onBandProgress(((top + count).toFloat() / crop.height).coerceIn(0f, 1f))
                    }
                }
            }
            val ready = android.os.SystemClock.elapsedRealtime()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            val encoded = android.os.SystemClock.elapsedRealtime()
            android.util.Log.i("FRMLN", "develop ms=" + (ready - started) + " encode ms=" + (encoded - ready))
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() {
        layouts.forEach { it.close() }
        queue.close()
        pipelines.forEach { it.close() }
        device.destroy()
        device.close()
        adapter.close()
        instance.close()
    }
}
