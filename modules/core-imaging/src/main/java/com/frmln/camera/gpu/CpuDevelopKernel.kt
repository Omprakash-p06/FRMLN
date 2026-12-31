package com.frmln.camera.gpu

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

fun interface RawStripLoader {
    /**
     * Fills [out] with width * (rows + 32) RAW16 samples covering absolute rows
     * [top - 16, top + rows + 15], reflecting rows outside [0, height).
     */
    fun load(
        top: Int,
        rows: Int,
        out: IntArray,
    )
}

/**
 * Bounded 32-row CPU port of the tiled develop kernel.
 *
 * Processes the same normalization, Malvar demosaic, bilateral chroma restore, two-stage
 * guided filter, tone curve, grade, user LUT and 8-bit packing as the WGSL pipeline with
 * clamp-to-edge spatial filtering and reflected raw sampling. Used only when GPU rendering
 * is unavailable after retry and verification.
 */
@Suppress(
    "MagicNumber",
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "NestedBlockDepth",
)
class CpuDevelopKernel(
    private val width: Int,
    private val height: Int,
    private val params: FloatArray,
    private val raw: RawStripLoader,
) {
    private val maxWorkingRows = BAND_ROWS + 2 * MAX_HALO
    private val rawRows = BAND_ROWS + RAW_HALO
    private val rawBuffer = IntArray(width * rawRows)
    private val corrected = IntArray(rawBuffer.size)
    private val work = FloatArray(maxWorkingRows * width)
    private val lineR = FloatArray(maxWorkingRows * width)
    private val lineB = FloatArray(maxWorkingRows * width)
    private val logBuf = FloatArray(maxWorkingRows * width)
    private val rowMean = FloatArray(maxWorkingRows * width)
    private val rowMeanSq = FloatArray(maxWorkingRows * width)
    private val coefA = FloatArray(maxWorkingRows * width)
    private val coefB = FloatArray(maxWorkingRows * width)
    private val rgb = FloatArray(3)
    private val tetraOut = FloatArray(3)
    private val shadeColIx = IntArray(width)
    private val shadeColBx = IntArray(width)
    private val shadeColFx = FloatArray(width)
    private val shadeRowIx = IntArray(rawRows)
    private val shadeRowBx = IntArray(rawRows)
    private val shadeRowFy = FloatArray(rawRows)
    private val spatialWeights =
        FloatArray(49) { i ->
            val dx = i % 7 - 3
            val dy = i / 7 - 3
            exp(-(dx * dx + dy * dy) / 6.0).toFloat()
        }
    private var baseRow = 0
    private var pattern = 0
    private var cols = 1
    private var limitX = 0
    private var limitY = 0

    private fun refreshDerived() {
        pattern = params[3].toInt()
        cols = params[12].toInt()
        limitX = (params[12] - 1f).toInt()
        limitY = (params[13] - 1f).toInt()
        for (x in 0 until width) {
            val ux = ((x - params[14]) / params[16]).coerceIn(0f, 1f) * limitX
            val ix = ux.toInt()
            shadeColIx[x] = ix
            shadeColBx[x] = min(ix + 1, limitX)
            shadeColFx[x] = ux - ix
        }
    }

    private fun prepareRowShading(
        top: Int,
        rows: Int,
    ) {
        for (r in 0 until rows + RAW_HALO) {
            val ay = top + r - 16
            val uy = ((ay - params[15]) / params[17]).coerceIn(0f, 1f) * limitY
            val iy = uy.toInt()
            shadeRowIx[r] = iy
            shadeRowBx[r] = min(iy + 1, limitY)
            shadeRowFy[r] = uy - iy
        }
    }

    private fun gain(
        i: Int,
        j: Int,
        c: Int,
    ): Float = params[40 + 4 * (i + j * cols) + c]

    private fun loadGuarded(
        top: Int,
        rows: Int,
    ) {
        raw.load(top, rows, rawBuffer)
        for (y in 2 until rows + RAW_HALO - 2) {
            for (x in 0 until width) {
                val i = y * width + x
                val site = (x and 1) + 2 * ((y + top) and 1)
                var lo = 65535
                var hi = 0
                var sum = 0
                for (dy in -2..2 step 2) {
                    for (dx in -2..2 step 2) {
                        if (dx == 0 && dy == 0) continue
                        val ax = abs(x + dx)
                        val sample = rawBuffer[(y + dy) * width + min(ax, 2 * width - 2 - ax)]
                        sum += sample
                        lo = min(lo, sample)
                        hi = max(hi, sample)
                    }
                }
                val black = params[4 + site]
                val span = params[8] - black
                val noise = params[32] * max((sum / 8f - black) / span, 0f) + params[33]
                val limit = 6 * sqrt(max(noise, 1e-8f)) * span
                val v = rawBuffer[i]
                corrected[i] = if (v > hi + limit || v < lo - limit) (sum + 4) / 8 else v
            }
        }
    }

    private fun sensorAt(
        x0: Int,
        ay: Int,
    ): Float {
        val ax = abs(x0)
        val x = min(ax, 2 * width - 2 - ax)
        val r = ay - baseRow
        val s = (x and 1) + 2 * (ay and 1)
        val color = s xor pattern
        val c = if (color == 1 || color == 2) 1 + (s ushr 1) else color
        val v = corrected[r * width + x].toFloat()
        val ix = shadeColIx[x]
        val bx = shadeColBx[x]
        val fx = shadeColFx[x]
        val iy = shadeRowIx[r]
        val by = shadeRowBx[r]
        val fy = shadeRowFy[r]
        val g00 = gain(ix, iy, c)
        val g10 = gain(bx, iy, c)
        val g01 = gain(ix, by, c)
        val g11 = gain(bx, by, c)
        val gx0 = g00 + (g10 - g00) * fx
        val gx1 = g01 + (g11 - g01) * fx
        val g = gx0 + (gx1 - gx0) * fy
        val black = params[4 + s]
        return (v - black) / (params[8] - black) * g
    }

    private fun develop(
        px: Int,
        py: Int,
        site: Int,
    ) {
        val z = sensorAt(px, py)
        val h = sensorAt(px - 1, py) + sensorAt(px + 1, py)
        val v = sensorAt(px, py - 1) + sensorAt(px, py + 1)
        val a = sensorAt(px - 2, py) + sensorAt(px + 2, py)
        val b = sensorAt(px, py - 2) + sensorAt(px, py + 2)
        val d =
            sensorAt(px - 1, py - 1) + sensorAt(px + 1, py - 1) +
                sensorAt(px - 1, py + 1) + sensorAt(px + 1, py + 1)
        val g = (8f * z + 4f * (h + v) - 2f * (a + b)) / 16f
        val opposite = (12f * z + 4f * d - 3f * (a + b)) / 16f
        val l = (10f * z + 8f * h + b - 2f * (d + a)) / 16f
        val t = (10f * z + 8f * v + a - 2f * (d + b)) / 16f
        val rr: Float
        val gg: Float
        val bb: Float
        when (site) {
            3 -> {
                rr = opposite
                gg = g
                bb = z
            }
            1 -> {
                rr = l
                gg = z
                bb = t
            }
            2 -> {
                rr = t
                gg = z
                bb = l
            }
            else -> {
                rr = z
                gg = g
                bb = opposite
            }
        }
        val wr = params[9]
        val wg = params[10]
        val wb = params[11]
        val nr = rr / wr
        val ng = gg / wg
        val nb = bb / wb
        val maxRgb = max(rr, max(gg, bb))
        val minN = min(nr, min(ng, nb))
        val guard = smoothstep(0.98f, 1f, maxRgb) * smoothstep(0.95f, 1f, minN)
        val ar = rr - guard * max(rr - wr, 0f)
        val ag = gg - guard * max(gg - wg, 0f)
        val ab = bb - guard * max(bb - wb, 0f)
        rgb[0] = ar * params[18] + ag * params[19] + ab * params[20]
        rgb[1] = ar * params[21] + ag * params[22] + ab * params[23]
        rgb[2] = ar * params[24] + ag * params[25] + ab * params[26]
    }

    private fun smoothstep(
        low: Float,
        high: Float,
        value: Float,
    ): Float {
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun anchorValue(
        x: Int,
        y: Int,
    ): Float {
        develop(x, y, pattern)
        return rgb[0] * LUMA_R + rgb[1] * LUMA_G + rgb[2] * LUMA_B
    }

    /** Runs the anchor pass and writes radius, height and tone anchors into [params]. */
    fun prepareAnchors() {
        refreshDerived()
        val radius = (min(width, height) / 512f).roundToInt().coerceIn(2, 4)
        params[37] = radius.toFloat()
        params[38] = height.toFloat()
        params[39] = 1f
        val samples = ArrayList<Float>()
        var top = 0
        while (top < height) {
            val rows = min(BAND_ROWS, height - top)
            loadGuarded(top, rows)
            baseRow = top - 16
            prepareRowShading(top, rows)
            var offset = 0
            while (offset < rows) {
                val y = top + offset
                var x = 0
                while (x < width) {
                    val value = anchorValue(x, y)
                    if (value.isFinite() && value > 0f) samples.add(value)
                    x += ANCHOR_STEP
                }
                offset += ANCHOR_STEP
            }
            top += BAND_ROWS
        }
        ToneAnchors.calculate(samples).copyInto(params, 34)
        params[39] = 0f
    }

    /** Renders rows [top, top + rows) into [out] as packed 0xFFRRGGBB pixels. */
    fun renderStrip(
        top: Int,
        rows: Int,
        out: IntArray,
    ) {
        val r = params[37].roundToInt().coerceIn(1, 4)
        val halo = MAX_HALO
        val wRows = rows + 2 * halo
        loadGuarded(top, rows)
        baseRow = top - 16
        prepareRowShading(top, rows)
        computeWorking(top, wRows, halo)
        computeLogMeans(wRows, r)
        computeCoefficients(r, halo, rows)
        for (t in 0 until rows) {
            shadeRow(halo + t, r, out, t * width)
        }
    }

    private fun computeWorking(
        top: Int,
        wRows: Int,
        halo: Int,
    ) {
        for (wi in 0 until wRows) {
            val cy = (top - halo + wi).coerceIn(0, height - 1)
            val rowBase = wi * width
            val parity = cy and 1
            for (x in 0 until width) {
                val site = ((x and 1) + 2 * parity) xor pattern
                develop(x, cy, site)
                val rr = rgb[0]
                val gg = rgb[1]
                val bb = rgb[2]
                val y = rr * LUMA_R + gg * LUMA_G + bb * LUMA_B
                val index = rowBase + x
                work[index] = y
                lineR[index] = rr - y
                lineB[index] = bb - y
            }
        }
    }

    private fun computeLogMeans(
        wRows: Int,
        r: Int,
    ) {
        val inv = 1f / (2 * r + 1)
        for (wi in 0 until wRows) {
            val base = wi * width
            for (x in 0 until width) {
                logBuf[base + x] = log2(max(work[base + x], 1e-4f))
            }
            for (x in 0 until width) {
                var sum = 0f
                var sumSq = 0f
                for (dx in -r..r) {
                    val v = logBuf[base + (x + dx).coerceIn(0, width - 1)]
                    sum += v
                    sumSq += v * v
                }
                rowMean[base + x] = sum * inv
                rowMeanSq[base + x] = sumSq * inv
            }
        }
    }

    private fun computeCoefficients(
        r: Int,
        halo: Int,
        rows: Int,
    ) {
        val inv = 1f / (2 * r + 1)
        val from = r
        val to = halo + rows - 1 + r
        for (wy in from..to) {
            val base = wy * width
            for (x in 0 until width) {
                var sum = 0f
                var sumSq = 0f
                for (dy in -r..r) {
                    val nb = (wy + dy) * width + x
                    sum += rowMean[nb]
                    sumSq += rowMeanSq[nb]
                }
                val mean = sum * inv
                val variance = max(sumSq * inv - mean * mean, 0f)
                val a = variance / (variance + 0.01f)
                coefA[base + x] = a
                coefB[base + x] = (1f - a) * mean
            }
        }
        for (wy in from..to) {
            val base = wy * width
            for (x in 0 until width) {
                var sumA = 0f
                var sumB = 0f
                for (dx in -r..r) {
                    val nx = (x + dx).coerceIn(0, width - 1)
                    sumA += coefA[base + nx]
                    sumB += coefB[base + nx]
                }
                rowMean[base + x] = sumA * inv
                rowMeanSq[base + x] = sumB * inv
            }
        }
    }

    private fun restore(
        index: Int,
        x: Int,
        src: Float,
        variance: Float,
    ): Float {
        val level = params.getOrNull(40 + 4 * cols * params[13].toInt()) ?: 0f
        val strength = noiseStrength(level, variance, src)
        var red = lineR[index]
        var blue = lineB[index]
        var correction = 0f
        var coverage = 0f
        for (pass in 0..1) {
            val stride = if (pass == 0) 1 else 6
            val radius = if (pass == 0) 3 else 2
            var sumR = 0f
            var sumB = 0f
            var norm = 0f
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    val ni = index - x + dy * stride * width + (x + dx * stride).coerceIn(0, width - 1)
                    val d = work[ni] - src
                    val spatial = spatialWeights[(dy + 3) * 7 + dx + 3]
                    val weight = spatial * exp(-d * d / (128f * variance))
                    sumR += weight * lineR[ni]
                    sumB += weight * lineB[ni]
                    norm += weight
                    if (pass == 0 && abs(dx) <= 2 && abs(dy) <= 2) {
                        val w = spatial * exp(-d * d / (6f * max(variance, 0.000045f)))
                        correction += w * d
                        coverage += w
                    }
                }
            }
            val baseline = min(0.85f, (if (pass == 0) 22f else 15f) * sqrt(variance))
            val target = if (pass == 0) 0.98f else 0.65f
            val blend = baseline + max(0f, target - baseline) * strength
            red += (sumR / norm - red) * blend
            blue += (sumB / norm - blue) * blend
        }
        rgb[0] = red
        rgb[2] = blue
        return src + strength * correction / coverage
    }

    private fun shadeRow(
        iy: Int,
        r: Int,
        out: IntArray,
        outBase: Int,
    ) {
        val inv = 1f / (2 * r + 1)
        val p34 = params[34]
        val p35 = params[35]
        val p36 = params[36]
        for (x in 0 until width) {
            val index = iy * width + x
            val src = work[index]
            val variance = max(1e-8f, params[32] * max(src, 0f) + params[33])
            val lum = restore(index, x, src, variance)
            val rbR = rgb[0]
            val rbB = rgb[2]
            val solved = -(rbR * LUMA_R + rbB * LUMA_B) / LUMA_G + lum
            var meanA = 0f
            var meanB = 0f
            for (dy in -r..r) {
                val nb = (iy + dy) * width + x
                meanA += rowMean[nb]
                meanB += rowMeanSq[nb]
            }
            meanA *= inv
            meanB *= inv
            val v = logBuf[index]
            val q = meanA * v + meanB
            val delta =
                smoothstep(0f, 0.015f, src) * 0.25f * roll(max(p35 - q, 0f), p35 - p34) -
                    0.5f * roll(max(q - p35, 0f), p36 - p35) +
                    0.15f * (v - q)
            val factor = if (params[27] < 0f) 1f else 2.0.pow(delta.toDouble()).toFloat()
            out[outBase + x] = gradeAndPack((rbR + lum) * factor, solved * factor, (rbB + lum) * factor)
        }
    }

    private fun roll(
        v: Float,
        h: Float,
    ): Float = v * v / (max(h, 0.25f) + v)

    var linearSink: ((Int, Float, Float, Float) -> Unit)? = null
    private var linearIndex = 0

    private fun gradeAndPack(
        w0: Float,
        w1: Float,
        w2: Float,
    ): Int {
        val boost = params[28]
        val r = (2.034075868f * w0 - 0.727334153f * w1 - 0.306741715f * w2) * boost
        val g = (-0.228813164f * w0 + 1.23173013f * w1 - 0.002916965f * w2) * boost
        val b = (-0.008569786f * w0 - 0.153286654f * w1 + 1.16185644f * w2) * boost
        linearSink?.let {
            it(linearIndex++, r, g, b)
            return 0
        }
        return gradeLinear(r, g, b)
    }

    fun gradeLinear(
        red: Float,
        green: Float,
        blue: Float,
    ): Int {
        var r = red
        var g = green
        var b = blue
        if (params[27] < 0f) {
            fun code(c: Float) = (encode(c.coerceIn(0f, 1f)) * 255f).roundToInt()
            return (255 shl 24) or (code(r) shl 16) or (code(g) shl 8) or code(b)
        }
        var y = 0.2126729f * r + 0.7151522f * g + 0.0721749f * b
        var cx1 = 1.24f
        var cx2 = 0.18f
        if (params[27] == 2f) {
            y = 0.34f * r + 0.56f * g + 0.10f * b
            cx1 = 1.43f
            cx2 = 0.16f
        }
        if (params[27] == 1f) {
            cx1 = 1.13f
            cx2 = 0.205f
        }
        if (y <= 0f) {
            r = 0f
            g = 0f
            b = 0f
        } else {
            val dr = r - y
            val dg = g - y
            val db = b - y
            val denom = max(y, max(abs(dr), max(abs(dg), abs(db))))
            val nx = dr / denom
            val ny = dg / denom
            val nz = db / denom
            val tRaw =
                (1.0 / (1.0 + (1.0 - cx2) / cx2 * (0.18 / y).toDouble().pow(cx1.toDouble()))).toFloat()
            val base = 40 + 4 * cols * params[13].toInt()
            var dirR = 0.98f * nx
            var dirG = 0.98f * ny
            var dirB = 0.98f * nz
            if (params.size > base) {
                tetra(base, DIRECTION_SIZE, 16f * (1f + nx), 16f * (1f + ny), 16f * (1f + nz))
                dirR = tetraOut[0]
                dirG = tetraOut[1]
                dirB = tetraOut[2]
            }
            val k = tRaw * (1f - tRaw)
            r = encode((tRaw + k * dirR).coerceIn(0f, 1f))
            g = encode((tRaw + k * dirG).coerceIn(0f, 1f))
            b = encode((tRaw + k * dirB).coerceIn(0f, 1f))
        }
        if (params[31] != 0f) {
            val ubase = params[29].toInt()
            val n = params[30].toInt()
            val lowR = params[ubase]
            val lowG = params[ubase + 1]
            val lowB = params[ubase + 2]
            val highR = params[ubase + 3]
            val highG = params[ubase + 4]
            val highB = params[ubase + 5]
            val sr = ((r - lowR) / (highR - lowR)).coerceIn(0f, 1f) * (n - 1)
            val sg = ((g - lowG) / (highG - lowG)).coerceIn(0f, 1f) * (n - 1)
            val sb = ((b - lowB) / (highB - lowB)).coerceIn(0f, 1f) * (n - 1)
            tetra(ubase, n, sr, sg, sb)
            val mix = params[31]
            r = (r + (tetraOut[0] - r) * mix).coerceIn(0f, 1f)
            g = (g + (tetraOut[1] - g) * mix).coerceIn(0f, 1f)
            b = (b + (tetraOut[2] - b) * mix).coerceIn(0f, 1f)
        }
        val qr = floor(r * 255f + 0.5f).toInt().coerceIn(0, 255)
        val qg = floor(g * 255f + 0.5f).toInt().coerceIn(0, 255)
        val qb = floor(b * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (255 shl 24) or (qr shl 16) or (qg shl 8) or qb
    }

    private fun encode(c: Float): Float =
        if (c <= 0.0031308f) {
            12.92f * c
        } else {
            (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
        }

    private fun node(
        base: Int,
        index: Int,
        channel: Int,
    ): Float = params[base + 6 + 3 * index + channel]

    private fun tetra(
        base: Int,
        n: Int,
        sx: Float,
        sy: Float,
        sz: Float,
    ) {
        val ix = sx.toInt().coerceIn(0, n - 2)
        val iy = sy.toInt().coerceIn(0, n - 2)
        val iz = sz.toInt().coerceIn(0, n - 2)
        val fx = sx - ix
        val fy = sy - iy
        val fz = sz - iz
        val a = ix + n * (iy + n * iz)
        var ux = fx
        var uy = 1f
        var vx = fy
        var vy = n.toFloat()
        var wx = fz
        var wy = (n * n).toFloat()
        if (ux < vx) {
            val tx = ux
            ux = vx
            vx = tx
            val ty = uy
            uy = vy
            vy = ty
        }
        if (vx < wx) {
            val tx = vx
            vx = wx
            wx = tx
            val ty = vy
            vy = wy
            wy = ty
        }
        if (ux < vx) {
            val tx = ux
            ux = vx
            vx = tx
            val ty = uy
            uy = vy
            vy = ty
        }
        val n0 = a
        val n1 = a + uy.toInt()
        val n2 = a + (uy + vy).toInt()
        val n3 = a + 1 + n + n * n
        for (c in 0 until 3) {
            tetraOut[c] =
                node(base, n0, c) * (1f - ux) +
                node(base, n1, c) * (ux - vx) +
                node(base, n2, c) * (vx - wx) +
                node(base, n3, c) * wx
        }
    }

    companion object {
        const val BAND_ROWS = 32
        private const val RAW_HALO = 32
        private const val MAX_HALO = 12
        private const val ANCHOR_STEP = 16
        private const val DIRECTION_SIZE = 33
        private const val LUMA_R = 0.288040238f
        private const val LUMA_G = 0.711874097f
        private const val LUMA_B = 0.000085665f
    }
}
