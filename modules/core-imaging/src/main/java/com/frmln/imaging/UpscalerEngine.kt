package com.frmln.imaging
import android.graphics.Bitmap
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class UpscalerBackend { EASU_RCAS, RAISR_LUT }

interface Upscaler {
    suspend fun scale(
        input: Bitmap,
        factor: Float,
        sharpness: Float,
    ): Bitmap
}

fun dimensions(
    w: Int,
    h: Int,
    factor: Float,
): Pair<Int, Int> {
    require(factor in listOf(1f, 1.5f, 2f))
    return (w * factor).roundToInt() to (h * factor).roundToInt()
}

class UpscalerEngine(private val session: ImagingSession) : Upscaler {
    override suspend fun scale(
        input: Bitmap,
        factor: Float,
        sharpness: Float,
    ): Bitmap {
        if (factor == 1f)return input
        val (w, h) = dimensions(input.width, input.height, factor)
        require(w.toLong() * h <= 64000000)
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val strength = sharpness.coerceIn(0f, 1f)
        val gpu = withContext(session.thread.dispatcher) { session.manager.upscale(input, result, strength) }
        val backend = if (gpu) "GPU EASU+RCAS" else "CPU Lanczos"
        android.util.Log.i("FRMLN", "Upscale $backend ${input.width}x${input.height} -> ${w}x$h")
        if (!gpu) {
            CpuUpscalerFallback.render(input, result, strength)
        }
        return result
    }
}

private const val UPSCALE_YIELD_ROWS = 16
private const val UPSCALE_YIELD_MS = 1L

object CpuUpscalerFallback {
    private fun kernel(x: Double): Double {
        val a = abs(x) * PI
        return if (a < 1e-8) {
            1.0
        } else if (a >= 3 * PI) {
            0.0
        } else {
            3 * sin(a) * sin(a / 3) / (a * a)
        }
    }

    fun render(
        input: Bitmap,
        out: Bitmap,
        amount: Float,
    ) {
        val w = input.width
        val h = input.height
        val row = IntArray(out.width)
        val strip = IntArray(w * 6)
        val coeff =
            Array(out.width) { x ->
                val u = (x + .5) * w / out.width - .5
                DoubleArray(6) { kernel(it - 2 - (u - floor(u))) }
            }
        for (y in 0 until out.height) {
            val v = (y + .5) * h / out.height - .5
            val iy = floor(v).toInt()
            val vertical = DoubleArray(6) { kernel(it - 2 - (v - iy)) }
            repeat(6) { input.getPixels(strip, it * w, w, 0, (iy + it - 2).coerceIn(0, h - 1), w, 1) }
            for (x in row.indices) {
                val u = (x + .5) * w / out.width - .5
                val ix = floor(u).toInt()
                val fx = u - ix
                val fy = v - iy
                var color = -16777216
                for (shift in 0..16 step 8) {
                    var sum = 0.0
                    var weight = 0.0
                    var lo = 255
                    var hi = 0
                    var base = 0.0
                    for (j in 0..5)for (i in 0..5) {
                        val value = (strip[j * w + (ix + i - 2).coerceIn(0, w - 1)] ushr shift) and 255
                        val k = vertical[j] * coeff[x][i]
                        sum += k * value
                        weight += k
                        if (i in 2..3 && j in 2..3) {
                            lo = min(lo, value)
                            hi = max(hi, value)
                            base += value * (if (i == 2) 1 - fx else fx) * (if (j == 2) 1 - fy else fy)
                        }
                    }
                    val mix = sum / weight
                    val gate = ((hi - lo - 4) / 20.0).coerceIn(0.0, 1.0)
                    val channel = (mix + amount * gate * (mix - base)).roundToInt().coerceIn(lo, hi)
                    color = color or (channel shl shift)
                }
                row[x] = color
            }
            out.setPixels(row, 0, out.width, 0, y, out.width, 1)
            if (y and (UPSCALE_YIELD_ROWS - 1) == UPSCALE_YIELD_ROWS - 1 && y + 1 < out.height) {
                android.os.SystemClock.sleep(UPSCALE_YIELD_MS)
            }
        }
    }
}
