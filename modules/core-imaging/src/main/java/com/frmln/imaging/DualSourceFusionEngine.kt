package com.frmln.imaging

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.frmln.camera.camera.MosaicBins
import com.frmln.camera.camera.SensorNegative
import com.frmln.camera.gpu.CpuDevelopBackend
import com.frmln.camera.ui.ThumbnailCache
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class SourceMode { DNG_JPG_FUSED, DNG_PURE, JPG_ONLY }

data class LinearPhoto(val width: Int, val height: Int, val values: FloatArray, val turns: Int = 0)

object DualSourceFusionEngine {
    private val decode =
        FloatArray(256) {
            val v = it / 255f
            if (v <= .04045f)v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
        }

    fun jpeg(b: Bitmap): LinearPhoto {
        val row = IntArray(b.width)
        val data = FloatArray(b.width * b.height * 3)
        var i = 0
        repeat(b.height) { y ->
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (pixel in row) {
                for (shift in 16 downTo 0 step 8)data[i++] = decode[(pixel ushr shift) and 255]
            }
        }
        return LinearPhoto(b.width, b.height, data)
    }

    fun develop(
        ctx: Context,
        uris: List<Uri>,
        edge: Int,
    ): LinearPhoto {
        val directory = kotlin.io.path.createTempDirectory(ctx.cacheDir.toPath(), "negative").toFile()
        try {
            var first: SensorNegative? = null
            var params = FloatArray(0)
            var crop: com.frmln.camera.camera.Crop? = null
            var w = 0
            var h = 0
            val planes =
                uris.mapIndexed { index, uri ->
                    val file = File(directory, "source")
                    ctx.contentResolver.openInputStream(uri)!!.use {
                            input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                    val plane = File(directory, "$index.raw")
                    RandomAccessFile(file, "r").use { io ->
                        val dng = SensorNegative(io)
                        val longest = max(dng.width, dng.height)
                        val bins =
                            MosaicBins(
                                dng.width,
                                dng.height,
                                if (edge == 0) {
                                    0
                                } else {
                                    max(
                                        1,
                                        longest / ceil(longest.toDouble() / edge).toInt(),
                                    )
                                },
                            )
                        if (index == 0) {
                            first = dng
                            params = dng.parameters()
                            crop = bins.scale(params, dng.region())
                            w = bins.columns * 2
                            h = bins.rows * 2
                        } else {
                            require(
                                w == bins.columns * 2 && h == bins.rows * 2 &&
                                    dng.parameters()[3] == params[3] && dng.orientation == first?.orientation,
                            )
                        }
                        dng.extract(plane, bins)
                    }
                    plane
                }
            val area = checkNotNull(crop)
            val file = if (planes.size == 1) planes.first() else BurstStackEngine.stack(planes, w, h, params[3].toInt())
            val result = FloatArray(area.width * area.height * 3)
            CpuDevelopBackend().linear(file, w, h, params) { index, r, g, b ->
                val x = index % w - area.x
                val y = index / w - area.y
                if (x in 0 until area.width && y in 0 until area.height) {
                    val i = 3 * (y * area.width + x)
                    result[i] = r
                    result[i + 1] = g
                    result[i + 2] = b
                }
            }
            return LinearPhoto(
                area.width,
                area.height,
                result,
                when (first?.orientation) {
                    6 -> 1
                    3 -> 2
                    8 -> 3
                    else -> 0
                },
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    fun reference(
        ctx: Context,
        uri: Uri,
        raw: LinearPhoto,
    ): FloatArray {
        val bitmap = ThumbnailCache.decodeHighQuality(ctx, uri, 512)
        val aligned =
            if (raw.turns == 0) {
                bitmap
            } else {
                Bitmap.createBitmap(
                    bitmap,
                    0,
                    0,
                    bitmap.width,
                    bitmap.height,
                    android.graphics.Matrix().apply {
                        postRotate(-90f * raw.turns)
                    },
                    true,
                )
            }
        require(abs(aligned.width.toFloat() / aligned.height - raw.width.toFloat() / raw.height) < .035f) {
            "Select the matching JPEG crop"
        }
        return transfer(raw, jpeg(aligned))
    }

    private const val GRID = 24

    fun transfer(
        raw: LinearPhoto,
        ref: LinearPhoto,
    ): FloatArray {
        val gains = FloatArray(GRID * GRID * 3)
        val counts = IntArray(gains.size)
        for (y in 0 until ref.height)for (x in 0 until ref.width) {
            val i = (y * ref.width + x) * 3
            val j = ((y * raw.height / ref.height) * raw.width + x * raw.width / ref.width) * 3
            val cell = ((y * GRID / ref.height) * GRID + x * GRID / ref.width) * 3
            for (k in 0..2) {
                val a = raw.values[j + k]
                val b = ref.values[i + k]
                if (a in .002f..0.95f && b in .002f..0.98f) {
                    gains[cell + k] += ln((b + .018f) / (a + .018f)).coerceIn(-.85f, .85f)
                    counts[cell + k]++
                }
            }
        }
        return FloatArray(gains.size) { i ->
            val x = i / 3 % GRID
            val y = i / 3 / GRID
            var sum = 0f
            var count = 4
            for (v in max(0, y - 1)..min(GRID - 1, y + 1))for (u in max(0, x - 1)..min(GRID - 1, x + 1)) {
                val idx = (v * GRID + u) * 3 + i % 3
                sum += gains[idx]
                count += counts[idx]
            }
            exp(sum / count)
        }
    }

    fun match(
        value: Float,
        x: Float,
        y: Float,
        channel: Int,
        gains: FloatArray?,
        amount: Float,
    ): Float {
        if (gains == null || amount <= 0 || value >= 1)return value
        val u = (x * GRID - .5f).coerceIn(0f, GRID - 1.001f)
        val v = (y * GRID - .5f).coerceIn(0f, GRID - 1.001f)
        val i = (v.toInt() * GRID + u.toInt()) * 3 + channel
        val f = u - u.toInt()
        val t = v - v.toInt()
        val j = i + GRID * 3
        val gain = (gains[i] * (1 - f) + gains[i + 3] * f) * (1 - t) + (gains[j] * (1 - f) + gains[j + 3] * f) * t
        return value * (1 + (gain - 1) * amount.coerceIn(0f, 1f) * ((1 - value) * 4).coerceIn(0f, 1f))
    }
}
