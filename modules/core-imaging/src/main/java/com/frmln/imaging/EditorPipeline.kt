package com.frmln.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import com.frmln.camera.ui.Cube
import com.frmln.camera.ui.ThumbnailCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DRAG_PREVIEW_EDGE = 640

private val SRGB_LUT =
    FloatArray(4097) { i ->
        val v = i / 4096f
        if (v <= .0031308f) 12.92f * v else 1.055f * v.pow(1f / 2.4f) - .055f
    }

/** Keeps Compose Canvas bitmaps below the 100 MB hardware draw limit and the device heap budget. */
const val MAX_INTERACTIVE_PIXELS = 16_000_000L

fun interactiveUsesPreviewSource(
    full: Boolean,
    export: Boolean,
    factor: Float,
) = full && !export && factor > 1f

data class EditorSource(val raw: List<Uri>, val jpg: Uri?, val meta: Caption)

class EditorPipeline(private val ctx: Context, private val session: ImagingSession, val source: EditorSource) {
    private var fullLinear: LinearPhoto? = null
    private var fullJpgLinear: LinearPhoto? = null
    private var fullTransfer: FloatArray? = null
    private var preview: LinearPhoto? = null
    private var dragPreview: LinearPhoto? = null
    private var jpgPreview: LinearPhoto? = null
    private var dragJpgPreview: LinearPhoto? = null
    private var transfer: FloatArray? = null
    private var dragTransfer: FloatArray? = null
    private val lookKernels = HashMap<com.frmln.camera.ui.LookId, com.frmln.camera.gpu.CpuDevelopKernel>()

    private fun downsampleLinear(
        src: LinearPhoto,
        maxEdge: Int,
    ): LinearPhoto {
        val longEdge = max(src.width, src.height)
        if (longEdge <= maxEdge) return src
        val scale = maxEdge.toFloat() / longEdge
        val dw = max(1, (src.width * scale).roundToInt())
        val dh = max(1, (src.height * scale).roundToInt())
        val out = FloatArray(dw * dh * 3)
        for (y in 0 until dh) {
            val sy = (y * src.height / dh).coerceIn(0, src.height - 1)
            val srcRow = sy * src.width
            val dstRow = y * dw
            for (x in 0 until dw) {
                val sx = (x * src.width / dw).coerceIn(0, src.width - 1)
                val si = (srcRow + sx) * 3
                val di = (dstRow + x) * 3
                out[di] = src.values[si]
                out[di + 1] = src.values[si + 1]
                out[di + 2] = src.values[si + 2]
            }
        }
        return LinearPhoto(dw, dh, out, src.turns)
    }

    suspend fun render(
        r: EditRecipe,
        full: Boolean,
        cube: Cube? = null,
        export: Boolean = false,
        previewEdge: Int = 1920,
        skipUpscale: Boolean = false,
    ): Bitmap {
        val interactive = full && !export
        val edge = if (full) 0 else previewEdge
        val isNative = full
        val isFullPreview = !full && previewEdge == 1920
        val isDragPreview = !full && previewEdge <= DRAG_PREVIEW_EDGE
        val linear =
            if (r.mode == SourceMode.JPG_ONLY) {
                when {
                    isNative ->
                        fullJpgLinear ?: DualSourceFusionEngine.jpeg(
                            ThumbnailCache.decodeHighQuality(ctx, requireNotNull(source.jpg), 0),
                        ).also { fullJpgLinear = it }
                    isFullPreview ->
                        jpgPreview ?: DualSourceFusionEngine.jpeg(
                            ThumbnailCache.decodeHighQuality(ctx, requireNotNull(source.jpg), edge),
                        ).also { jpgPreview = it }
                    isDragPreview ->
                        dragJpgPreview ?: jpgPreview?.let { downsampleLinear(it, edge) }?.also { dragJpgPreview = it }
                            ?: DualSourceFusionEngine.jpeg(
                                ThumbnailCache.decodeHighQuality(ctx, requireNotNull(source.jpg), edge),
                            ).also { dragJpgPreview = it }
                    else ->
                        DualSourceFusionEngine.jpeg(
                            ThumbnailCache.decodeHighQuality(ctx, requireNotNull(source.jpg), edge),
                        )
                }
            } else {
                when {
                    isNative ->
                        fullLinear ?: DualSourceFusionEngine.develop(ctx, source.raw, 0).also { fullLinear = it }
                    isFullPreview ->
                        preview ?: DualSourceFusionEngine.develop(ctx, source.raw, edge).also { preview = it }
                    isDragPreview ->
                        dragPreview ?: preview?.let { downsampleLinear(it, edge) }?.also { dragPreview = it }
                            ?: DualSourceFusionEngine.develop(ctx, source.raw, edge).also { dragPreview = it }
                    else -> DualSourceFusionEngine.develop(ctx, source.raw, edge)
                }
            }
        val gains =
            if (r.mode == SourceMode.DNG_JPG_FUSED) {
                when {
                    isNative ->
                        fullTransfer ?: DualSourceFusionEngine.reference(
                            ctx,
                            requireNotNull(source.jpg),
                            linear,
                        ).also { fullTransfer = it }
                    isFullPreview ->
                        transfer ?: DualSourceFusionEngine.reference(
                            ctx,
                            requireNotNull(source.jpg),
                            linear,
                        ).also { transfer = it }
                    isDragPreview ->
                        dragTransfer ?: DualSourceFusionEngine.reference(
                            ctx,
                            requireNotNull(source.jpg),
                            linear,
                        ).also { dragTransfer = it }
                    else -> DualSourceFusionEngine.reference(ctx, requireNotNull(source.jpg), linear)
                }
            } else {
                null
            }
        val image = adjust(linear, r, gains, cube)
        val cropped = geometry(image, r, linear.turns)
        if (cropped !== image)image.recycle()
        val factor = if (skipUpscale) 1f else r.factor
        val scaled = UpscalerEngine(session).scale(cropped, factor, r["Upscale sharpness"] / 100)
        if (scaled !== cropped)cropped.recycle()
        val output = if (interactive) capInteractive(scaled) else scaled
        if (!r.branded)return output
        return BrandingRenderer.render(ctx, output, r.branding, source.meta).also { output.recycle() }
    }

    private fun capInteractive(bitmap: Bitmap): Bitmap {
        val pixels = bitmap.width.toLong() * bitmap.height
        if (pixels <= MAX_INTERACTIVE_PIXELS) return bitmap
        val scale = kotlin.math.sqrt(MAX_INTERACTIVE_PIXELS.toDouble() / pixels)
        val w = max(1, (bitmap.width * scale).roundToInt())
        val h = max(1, (bitmap.height * scale).roundToInt())
        val capped = Bitmap.createScaledBitmap(bitmap, w, h, true)
        if (capped !== bitmap) bitmap.recycle()
        return capped
    }

    private fun geometry(
        image: Bitmap,
        r: EditRecipe,
        orientation: Int,
    ): Bitmap {
        val turns = (orientation + r.turns) % 4
        val angle = r["Straighten"]
        val radians = Math.toRadians(abs(angle.toDouble()))
        val rotated =
            Bitmap.createBitmap(
                image,
                0,
                0,
                image.width,
                image.height,
                Matrix().apply {
                    postRotate(turns * 90f + angle)
                },
                true,
            )
        val w = if (turns % 2 == 0)image.width else image.height
        val h = if (turns % 2 == 0)image.height else image.width
        val aspect =
            if (r.ratio == "Free") {
                w.toDouble() / h
            } else {
                r.ratio.substringBefore(':').toDouble() / r.ratio.substringAfter(':').toDouble()
            }
        val height =
            min(
                w / (aspect * cos(radians) + sin(radians)), h / (cos(radians) + aspect * sin(radians)),
            ) * (1 - r["Crop"] / 100)
        val cw = (height * aspect).roundToInt().coerceIn(1, rotated.width)
        val ch = height.roundToInt().coerceIn(1, rotated.height)

        fun offset(
            space: Int,
            pan: Float,
        ) = (space * (.5f + pan / 200)).roundToInt().coerceIn(0, space)
        val left = offset(rotated.width - cw, r["Pan X"])
        val top = offset(rotated.height - ch, r["Pan Y"])
        return Bitmap.createBitmap(
            rotated,
            if (angle == 0f)left else (rotated.width - cw) / 2,
            if (angle == 0f)top else (rotated.height - ch) / 2,
            cw,
            ch,
        ).also {
            if (rotated !== it && rotated !== image)rotated.recycle()
        }
    }

    private suspend fun adjust(
        src: LinearPhoto,
        r: EditRecipe,
        gains: FloatArray?,
        cube: Cube?,
    ): Bitmap =
        coroutineScope {
            val w = src.width
            val h = src.height
            val v = src.values
            val outPixels = IntArray(w * h)
            val ev = 2f.pow(r["Exposure"])
            val contrast = 1 + r["Contrast"] * .008f
            val shadow = r["Shadows"] * .007f
            val highlight = r["Highlights"] * .007f
            val sat = 1 + r["Saturation"] * .01f
            val balance =
                floatArrayOf(1 + r["Temperature"] * .003f, 1 - r["Tint"] * .003f, 1 - r["Temperature"] * .003f)
            val nr = r["Noise reduction"] * .01f
            val chroma = r["Color NR"] * .01f
            val vibrance = r["Vibrance"] * .01f
            val sharp = r["Sharpening"] * .01f
            val grain = r["Grain"] * .00055f
            val amount = r["Fusion"] * .01f
            val intensity = r["Look intensity"] * .01f
            val grade =
                com.frmln.camera.ui.LookId.entries.firstOrNull { it.name == r.look }?.let { look ->
                    lookKernels.getOrPut(look) {
                        val packed = FloatArray(46) + com.frmln.camera.ui.Directions.load(ctx, look).data
                        packed[13] = 1f
                        packed[27] = look.ordinal.toFloat()
                        com.frmln.camera.gpu.CpuDevelopKernel(1, 1, packed) { _, _, _ -> }
                    }
                }
            val hasDenoise = nr > 0f || chroma > 0f
            val sigmaY = 0.015f + nr * 0.14f
            val sigmaC = 0.03f + chroma * 0.22f
            val invSigmaY2 = 1f / (2f * sigmaY * sigmaY)
            val invSigmaC2 = 1f / (2f * sigmaC * sigmaC)
            val applyFusion = gains != null && amount > 0f
            val invW = 1f / w
            val invH = 1f / h
            val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
            val bandHeight = max(1, (h + workers - 1) / workers)
            (0 until h step bandHeight).map { startRow ->
                async(Dispatchers.Default) {
                    val endRow = min(h, startRow + bandHeight)
                    val rgb = FloatArray(3)
                    val mean = FloatArray(3)
                    val random = kotlin.random.Random(13 + startRow)
                    for (row in startRow until endRow) {
                        if ((row and 31) == 0) currentCoroutineContext().ensureActive()
                        val fy = row * invH
                        val outOffset = row * w
                        for (x in 0 until w) {
                            val i = (outOffset + x) * 3
                            val r0 = v[i]
                            val g0 = v[i + 1]
                            val b0 = v[i + 2]
                            val l = .2126f * r0 + .7152f * g0 + .0722f * b0
                            var baseR = r0
                            var baseG = g0
                            var baseB = b0
                            if (hasDenoise) {
                                var sumY = 0f
                                var wY = 0f
                                var sumCr = 0f
                                var sumCb = 0f
                                var wC = 0f
                                for (dy in -2..2) {
                                    val yy = (row + dy).coerceIn(0, h - 1)
                                    val rowBase = yy * w
                                    val d2y = dy * dy
                                    for (dx in -2..2) {
                                        val j = (rowBase + (x + dx).coerceIn(0, w - 1)) * 3
                                        val rj = v[j]
                                        val gj = v[j + 1]
                                        val bj = v[j + 2]
                                        val ly = .2126f * rj + .7152f * gj + .0722f * bj
                                        val diffY = ly - l
                                        val spatial = 1f / (1f + (d2y + dx * dx) * 0.25f)
                                        val diff2 = diffY * diffY
                                        val wy = spatial * kotlin.math.exp(-diff2 * invSigmaY2)
                                        sumY += wy * ly
                                        wY += wy
                                        val wc = spatial * kotlin.math.exp(-diff2 * invSigmaC2)
                                        sumCr += wc * (rj - ly)
                                        sumCb += wc * (bj - ly)
                                        wC += wc
                                    }
                                }
                                val denY = sumY / wY
                                val outY = l + nr * (denY - l)
                                val cr0 = r0 - l
                                val cb0 = b0 - l
                                val outCr = cr0 + chroma * (sumCr / wC - cr0)
                                val outCb = cb0 + chroma * (sumCb / wC - cb0)
                                val recR = outY + outCr
                                val recB = outY + outCb
                                val recG = (outY - .2126f * recR - .0722f * recB) / .7152f
                                val detail =
                                    if (sharp > 0f) {
                                        val residual = l - denY
                                        val edge = ((abs(residual) - .002f) / .025f).coerceIn(0f, 1f)
                                        residual * sharp * edge * (1f - nr * 0.5f)
                                    } else {
                                        0f
                                    }
                                baseR = recR + detail
                                baseG = recG + detail
                                baseB = recB + detail
                            } else if (sharp > 0f) {
                                mean.fill(0f)
                                var total = 0f
                                for (dy in -1..1) {
                                    val rowBase = (row + dy).coerceIn(0, h - 1) * w
                                    for (dx in -1..1) {
                                        val j = (rowBase + (x + dx).coerceIn(0, w - 1)) * 3
                                        val ly = .2126f * v[j] + .7152f * v[j + 1] + .0722f * v[j + 2]
                                        val weight = 1f / (1 + abs(ly - l) * 40)
                                        mean[0] += weight * v[j]
                                        mean[1] += weight * v[j + 1]
                                        mean[2] += weight * v[j + 2]
                                        total += weight
                                    }
                                }
                                val invTotal = 1f / total
                                val residual =
                                    l - (.2126f * mean[0] + .7152f * mean[1] + .0722f * mean[2]) * invTotal
                                val edge = ((abs(residual) - .002f) / .025f).coerceIn(0f, 1f)
                                val detail = residual * sharp * edge
                                baseR = r0 + detail
                                baseG = g0 + detail
                                baseB = b0 + detail
                            }
                            val gain =
                                ev * (1 + shadow * (1 - l * 4).coerceIn(0f, 1f) + highlight * l.coerceIn(0f, 1f))
                            val mR: Float
                            val mG: Float
                            val mB: Float
                            if (applyFusion) {
                                val fx = x * invW
                                mR = DualSourceFusionEngine.match(baseR, fx, fy, 0, gains, amount)
                                mG = DualSourceFusionEngine.match(baseG, fx, fy, 1, gains, amount)
                                mB = DualSourceFusionEngine.match(baseB, fx, fy, 2, gains, amount)
                            } else {
                                mR = baseR
                                mG = baseG
                                mB = baseB
                            }
                            val rLin = (mR * balance[0] * gain - .18f) * contrast + .18f
                            val gLin = (mG * balance[1] * gain - .18f) * contrast + .18f
                            val bLin = (mB * balance[2] * gain - .18f) * contrast + .18f
                            val lum = .2126f * rLin + .7152f * gLin + .0722f * bLin
                            val noise = if (grain > 0f) (random.nextFloat() - .5f) * grain else 0f
                            val spread = maxOf(rLin, gLin, bLin) - minOf(rLin, gLin, bLin)
                            val saturation = sat * (1 + vibrance * (1 - spread.coerceIn(0f, 1f)))
                            rgb[0] = lum + (rLin - lum) * saturation
                            rgb[1] = lum + (gLin - lum) * saturation
                            rgb[2] = lum + (bLin - lum) * saturation
                            val graded = grade?.gradeLinear(rgb[0], rgb[1], rgb[2])
                            rgb[0] = SRGB_LUT[(rgb[0].coerceIn(0f, 1f) * 4096f).toInt()]
                            rgb[1] = SRGB_LUT[(rgb[1].coerceIn(0f, 1f) * 4096f).toInt()]
                            rgb[2] = SRGB_LUT[(rgb[2].coerceIn(0f, 1f) * 4096f).toInt()]
                            val mapped = if (r.look == "Imported") cube?.sample(rgb) else null
                            var pixel = -16777216
                            for (k in 0..2) {
                                val value = rgb[k]
                                val look =
                                    if (graded != null) {
                                        ((graded ushr ((2 - k) * 8)) and 255) / 255f
                                    } else {
                                        mapped?.get(k) ?: value
                                    }
                                val code =
                                    ((value + (look - value) * intensity + noise) * 255)
                                        .roundToInt()
                                        .coerceIn(0, 255)
                                pixel = pixel or (code shl ((2 - k) * 8))
                            }
                            outPixels[outOffset + x] = pixel
                        }
                    }
                }
            }.awaitAll()
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(outPixels, 0, w, 0, 0, w, h)
            }
        }
}
