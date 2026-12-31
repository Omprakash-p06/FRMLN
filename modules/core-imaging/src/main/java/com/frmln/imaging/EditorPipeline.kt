package com.frmln.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import com.frmln.camera.ui.Cube
import com.frmln.camera.ui.ThumbnailCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val ADJUST_YIELD_ROWS = 8

/** Keeps Compose Canvas bitmaps below the 100 MB hardware draw limit and the device heap budget. */
const val MAX_INTERACTIVE_PIXELS = 16_000_000L

fun interactiveUsesPreviewSource(
    full: Boolean,
    export: Boolean,
    factor: Float,
) = full && !export && factor > 1f

data class EditorSource(val raw: List<Uri>, val jpg: Uri?, val meta: Caption)

class EditorPipeline(private val ctx: Context, private val session: ImagingSession, val source: EditorSource) {
    private var preview: LinearPhoto? = null
    private var jpgPreview: LinearPhoto? = null
    private var transfer: FloatArray? = null

    suspend fun render(
        r: EditRecipe,
        full: Boolean,
        cube: Cube? = null,
        export: Boolean = false,
    ): Bitmap {
        val interactive = full && !export
        val previewSource = !full || interactiveUsesPreviewSource(full, export, r.factor)
        val edge = if (previewSource) 1920 else 0
        val linear =
            if (r.mode == SourceMode.JPG_ONLY) {
                (if (previewSource) jpgPreview else null)
                    ?: DualSourceFusionEngine.jpeg(
                        ThumbnailCache.decodeHighQuality(ctx, requireNotNull(source.jpg), edge),
                    ).also {
                        if (previewSource)jpgPreview = it
                    }
            } else {
                (if (previewSource) preview else null)
                    ?: DualSourceFusionEngine.develop(ctx, source.raw, edge).also {
                        if (previewSource)preview = it
                    }
            }
        val gains =
            if (r.mode == SourceMode.DNG_JPG_FUSED) {
                (if (previewSource) transfer else null)
                    ?: DualSourceFusionEngine.reference(ctx, requireNotNull(source.jpg), linear).also {
                        if (previewSource)transfer = it
                    }
            } else {
                null
            }
        val image = adjust(linear, r, gains, cube)
        val cropped = geometry(image, r, linear.turns)
        if (cropped !== image)image.recycle()
        val scaled = UpscalerEngine(session).scale(cropped, r.factor, r["Upscale sharpness"] / 100)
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
    ): Bitmap {
        val w = src.width
        val h = src.height
        val v = src.values
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w)
        val ev = 2f.pow(r["Exposure"])
        val contrast = 1 + r["Contrast"] * .008f
        val shadow = r["Shadows"] * .007f
        val highlight = r["Highlights"] * .007f
        val sat = 1 + r["Saturation"] * .01f
        val balance = floatArrayOf(1 + r["Temperature"] * .003f, 1 - r["Tint"] * .003f, 1 - r["Temperature"] * .003f)
        val nr = r["Noise reduction"] * .01f
        val chroma = r["Color NR"] * .01f
        val vibrance = r["Vibrance"] * .01f
        val sharp = r["Sharpening"] * .01f
        val grain = r["Grain"] * .00055f
        val amount = r["Fusion"] * .01f
        val intensity = r["Look intensity"] * .01f
        val rgb = FloatArray(3)
        val mean = FloatArray(3)
        val random = kotlin.random.Random(13)
        val grade =
            com.frmln.camera.ui.LookId.entries.firstOrNull { it.name == r.look }?.let { look ->
                val packed = FloatArray(46) + com.frmln.camera.ui.Directions.load(ctx, look).data
                packed[13] = 1f
                packed[27] = look.ordinal.toFloat()
                com.frmln.camera.gpu.CpuDevelopKernel(1, 1, packed) { _, _, _ -> }
            }

        fun y(i: Int) = .2126f * v[i] + .7152f * v[i + 1] + .0722f * v[i + 2]
        for (row in 0 until h) {
            if ((row and (ADJUST_YIELD_ROWS - 1)) == 0) yield()
            currentCoroutineContext().ensureActive()
            for (x in 0 until w) {
                val i = (row * w + x) * 3
                val l = y(i)
                var detail = 0f
                var residual = 0f
                if (nr + sharp + chroma > 0) {
                    mean.fill(0f)
                    var total = 0f
                    for (dy in -1..1)for (dx in -1..1) {
                        val j = ((row + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)) * 3
                        val weight = 1f / (1 + abs(y(j) - l) * 40)
                        repeat(3) { mean[it] += weight * v[j + it] }
                        total += weight
                    }
                    repeat(3) { mean[it] /= total }
                    residual = l - .2126f * mean[0] - .7152f * mean[1] - .0722f * mean[2]
                    val edge = ((abs(residual) - .002f) / .025f).coerceIn(0f, 1f)
                    detail = residual * sharp * edge * (1f - nr)
                }
                val gain = ev * (1 + shadow * (1 - l * 4).coerceIn(0f, 1f) + highlight * l.coerceIn(0f, 1f))
                repeat(3) { k ->
                    val diff = mean[k] - v[i + k]
                    val base = v[i + k] + nr * diff + chroma * (1 - nr) * (diff + residual) + detail
                    val matched =
                        DualSourceFusionEngine.match(
                            base,
                            x.toFloat() / w,
                            row.toFloat() / h,
                            k,
                            gains,
                            amount,
                        )
                    rgb[k] = ((matched * balance[k] * gain - .18f) * contrast + .18f)
                }
                val lum = .2126f * rgb[0] + .7152f * rgb[1] + .0722f * rgb[2]
                val noise = (random.nextFloat() - .5f) * grain
                val spread = maxOf(rgb[0], rgb[1], rgb[2]) - minOf(rgb[0], rgb[1], rgb[2])
                val saturation = sat * (1 + vibrance * (1 - spread.coerceIn(0f, 1f)))
                repeat(3) { k -> rgb[k] = lum + (rgb[k] - lum) * saturation }
                val graded = grade?.gradeLinear(rgb[0], rgb[1], rgb[2])
                repeat(3) { k ->
                    val value = rgb[k].coerceIn(0f, 1f)
                    rgb[k] = if (value <= .0031308f)12.92f * value else 1.055f * value.pow(1f / 2.4f) - .055f
                }
                val mapped = if (r.look == "Imported")cube?.sample(rgb) else null
                var pixel = -16777216
                repeat(3) { k ->
                    val value = rgb[k]
                    val look =
                        if (graded != null) ((graded ushr ((2 - k) * 8)) and 255) / 255f else mapped?.get(k) ?: value
                    val code = ((value + (look - value) * intensity + noise) * 255).roundToInt().coerceIn(0, 255)
                    pixel = pixel or (code shl ((2 - k) * 8))
                }
                pixels[x] = pixel
            }
            image.setPixels(pixels, 0, w, 0, row, w, 1)
        }
        return image
    }
}
