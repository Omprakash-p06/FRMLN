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
        val ow = out.width
        val oh = out.height
        val resampled = IntArray(ow * oh)
        val strip = IntArray(w * 6)
        val coeff =
            Array(ow) { x ->
                val u = (x + .5) * w / ow - .5
                DoubleArray(6) { kernel(it - 2 - (u - floor(u))) }
            }
        for (y in 0 until oh) {
            val v = (y + .5) * h / oh - .5
            val iy = floor(v).toInt()
            val vertical = DoubleArray(6) { kernel(it - 2 - (v - iy)) }
            repeat(6) { input.getPixels(strip, it * w, w, 0, (iy + it - 2).coerceIn(0, h - 1), w, 1) }
            for (x in 0 until ow) {
                val u = (x + .5) * w / ow - .5
                val ix = floor(u).toInt()
                var color = -16777216
                for (shift in 0..16 step 8) {
                    var sum = 0.0
                    var weight = 0.0
                    var lo = 255
                    var hi = 0
                    for (j in 0..5)for (i in 0..5) {
                        val value = (strip[j * w + (ix + i - 2).coerceIn(0, w - 1)] ushr shift) and 255
                        val k = vertical[j] * coeff[x][i]
                        sum += k * value
                        weight += k
                        if (i in 2..3 && j in 2..3) {
                            lo = min(lo, value)
                            hi = max(hi, value)
                        }
                    }
                    val channel = (sum / weight).roundToInt().coerceIn(lo, hi)
                    color = color or (channel shl shift)
                }
                resampled[y * ow + x] = color
            }
            if (y and (UPSCALE_YIELD_ROWS - 1) == UPSCALE_YIELD_ROWS - 1 && y + 1 < oh) {
                android.os.SystemClock.sleep(UPSCALE_YIELD_MS)
            }
        }
        val row = IntArray(ow)
        val gain = 0.35 + 1.15 * amount
        for (y in 0 until oh) {
            val ym = max(0, y - 1)
            val yp = min(oh - 1, y + 1)
            for (x in 0 until ow) {
                val xm = max(0, x - 1)
                val xp = min(ow - 1, x + 1)
                val c = resampled[y * ow + x]
                val n = resampled[ym * ow + x]
                val s = resampled[yp * ow + x]
                val e = resampled[y * ow + xp]
                val wPx = resampled[y * ow + xm]
                var color = -16777216
                for (shift in 0..16 step 8) {
                    val cv = (c ushr shift) and 255
                    val nv = (n ushr shift) and 255
                    val sv = (s ushr shift) and 255
                    val ev = (e ushr shift) and 255
                    val wv = (wPx ushr shift) and 255
                    val lo = min(min(nv, sv), min(ev, wv))
                    val hi = max(max(nv, sv), max(ev, wv))
                    val avg = (nv + sv + ev + wv) * 0.25
                    val gate = ((hi - lo - 2) / 14.0).coerceIn(0.0, 1.0)
                    val sharpened = cv + gain * gate * (cv - avg)
                    val pad = ((hi - lo) * 0.14 * amount).roundToInt()
                    val channel = sharpened.roundToInt().coerceIn(max(0, lo - pad), min(255, hi + pad))
                    color = color or (channel shl shift)
                }
                row[x] = color
            }
            out.setPixels(row, 0, ow, 0, y, ow, 1)
            if (y and (UPSCALE_YIELD_ROWS - 1) == UPSCALE_YIELD_ROWS - 1 && y + 1 < oh) {
                android.os.SystemClock.sleep(UPSCALE_YIELD_MS)
            }
        }
    }
}
