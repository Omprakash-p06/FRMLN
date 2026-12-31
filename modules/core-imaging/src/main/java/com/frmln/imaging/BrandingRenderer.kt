package com.frmln.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.exifinterface.media.ExifInterface as Exif

enum class BrandingTemplate { SPEC_LIGHT, SPEC_DARK, FILM_SHEET, MINIMAL_OVERLAY }

enum class WatermarkFontStyle { MONO_PRO }

enum class OverlayInk { LIGHT_INK, DARK_INK }

data class BrandingConfig(
    val template: BrandingTemplate = BrandingTemplate.SPEC_DARK,
    val fontStyle: WatermarkFontStyle = WatermarkFontStyle.MONO_PRO,
    val showExif: Boolean = true,
    val showDeviceModel: Boolean = true,
    val showDateTime: Boolean = true,
    val showLookBadge: Boolean = true,
    val showAccentDot: Boolean = true,
    val customSignature: String = "",
    val overlayInk: OverlayInk = OverlayInk.LIGHT_INK,
    val showLocation: Boolean = false,
    val scrim: Boolean = true,
)

data class Caption(
    val optics: String = "",
    val device: String = "",
    val look: String = "",
    val time: String = "",
    val location: String = "",
    val raw: Boolean = false,
)

fun caption(
    context: Context,
    uri: Uri,
    raw: Boolean = false,
): Caption =
    runCatching {
        context.contentResolver.openInputStream(uri)!!.use { input ->
            val e = Exif(input)

            fun tag(k: String) = e.getAttribute(k)?.trim()?.takeUnless { it.equals("null", true) }.orEmpty()

            fun positive(k: String) = e.getAttributeDouble(k, 0.0).takeIf { it.isFinite() && it > 0 }
            val mm = positive(Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM) ?: positive(Exif.TAG_FOCAL_LENGTH)
            val optics =
                listOfNotNull(
                    mm?.let {
                        "${it.roundToInt().coerceAtLeast(1)}MM"
                    },
                    positive(Exif.TAG_F_NUMBER)?.let {
                        "f/$it"
                    },
                    positive(Exif.TAG_EXPOSURE_TIME)?.let {
                        if (it < 1)"1/${(1 / it).roundToInt()}S" else "${it}S"
                    },
                    positive(Exif.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO ${it.toInt()}" },
                ).joinToString("  ")
            val date = tag(Exif.TAG_DATETIME_ORIGINAL)
            Caption(
                optics,
                tag(Exif.TAG_MODEL).ifBlank {
                    tag(Exif.TAG_MAKE)
                },
                Regex(
                    "NEUT|CHRM|MONO",
                ).find(
                    tag(Exif.TAG_USER_COMMENT),
                )?.value.orEmpty(),
                if (date.length >= 16) date.take(10).replace(':', '.') + "  ·  " + date.substring(11, 16) else "",
                e.latLong?.let {
                    String.format(Locale.US, "%.4f°, %.4f°", it[0], it[1])
                }.orEmpty(),
                raw,
            )
        }
    }.getOrDefault(Caption(raw = raw))

data class Mat(val side: Int, val bottom: Int)

fun mat(
    w: Int,
    h: Int,
    t: BrandingTemplate,
): Mat {
    val s = min(w, h)
    return when (t) {
        BrandingTemplate.FILM_SHEET -> Mat((s * .048).roundToInt(), (s * .14).roundToInt())
        BrandingTemplate.MINIMAL_OVERLAY -> Mat(0, 0)
        else -> Mat((s * .02).roundToInt(), (s * .115).roundToInt())
    }
}

object BrandingRenderer {
    fun render(
        context: Context,
        photo: Bitmap,
        b: BrandingConfig,
        data: Caption,
    ): Bitmap {
        val (side, foot) = mat(photo.width, photo.height, b.template)
        val out = Bitmap.createBitmap(photo.width + side * 2, photo.height + side + foot, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = min(photo.width, photo.height) / 1000f
        val w = out.width / scale
        val h = out.height / scale
        val film = b.template == BrandingTemplate.FILM_SHEET
        val overlay = b.template == BrandingTemplate.MINIMAL_OVERLAY
        val dark = b.template == BrandingTemplate.SPEC_DARK || overlay && b.overlayInk == OverlayInk.LIGHT_INK
        val ink = if (dark)0xfff2f2f0.toInt() else 0xff0d0e11.toInt()
        val gray =
            if (overlay) {
                ink
            } else if (dark) {
                0xff8c9098.toInt()
            } else {
                0xff6e737d.toInt()
            }
        val accent = if (b.showAccentDot)0xffff5a1f.toInt() else ink
        canvas.drawColor(if (dark)0xff0d0e11.toInt() else 0xfffafafa.toInt())
        canvas.drawBitmap(photo, side.toFloat(), side.toFloat(), null)
        canvas.scale(scale, scale)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val mono = context.resources.getFont(R.font.ibm_plex_mono_medium)
        val bold = context.resources.getFont(R.font.inter_semibold)

        fun line(
            s: String,
            x: Float,
            y: Float,
            size: Float,
            maxWidth: Float,
            right: Boolean = false,
            color: Int = ink,
            brand: Boolean = false,
        ): Float {
            if (s.isBlank())return 0f
            p.color = color
            p.typeface = if (brand)bold else mono
            p.textSize = size
            p.letterSpacing = if (brand).18f else 0f
            p.textAlign = if (right)Paint.Align.RIGHT else Paint.Align.LEFT
            p.textSize *= min(1f, maxWidth / p.measureText(s))
            canvas.drawText(s, x, y, p)
            return p.measureText(s)
        }

        if (overlay && b.scrim) {
            p.shader =
                LinearGradient(
                    0f, h * .88f, 0f, h, 0, if (dark)0x47000000 else 0x70ffffff, Shader.TileMode.CLAMP,
                )
            canvas.drawRect(0f, h * .88f, w, h, p)
            p.shader = null
        }
        val pad = if (film)48f else 36f
        val right = w - pad
        var left = pad
        val y =
            h -
                if (overlay) {
                    36f
                } else if (film) {
                    78f
                } else {
                    59f
                }
        if (film) {
            val d =
                generateSequence(
                    photo.width to photo.height,
                ) { (a, c) -> if (c == 0)null else c to a % c }.last().first
            line("FRMLN  /  ${photo.width / d}:${photo.height / d}", pad, 32f, 20f, w * .45f)
            line(if (data.raw)"RAW" else "JPG", right, 32f, 20f, 130f, true)
            p.color = accent
            canvas.drawRect(left, h - 22, left + 36, h - 18, p)
        }
        if (!film && !overlay) {
            p.color = ink
            repeat(2) {
                canvas.drawRect(left, y - 31, left + 20, y - 26, p)
                canvas.drawRect(left, y - 31, left + 5, y - 11, p)
                canvas.rotate(180f, left + 22.5f, y - 8.5f)
            }
            p.color = accent
            canvas.drawCircle(left + 22.5f, y - 8.5f, 6f, p)
            left += 65
        }
        val width = line("FRMLN", left, y, 40f, 240f, brand = true)
        if (b.showAccentDot) {
            p.color = accent
            canvas.drawCircle(left + width + 6, y - 6, 6f, p)
        }
        val detail =
            listOf(
                b.customSignature.take(28),
                if (b.showDeviceModel)data.device else "",
                if (b.showLookBadge)data.look else "",
            ).filter {
                it.isNotBlank()
            }.joinToString(" · ")
        val date =
            listOf(if (b.showDateTime)data.time else "", if (b.showLocation)data.location else "").filter {
                it.isNotBlank()
            }.joinToString("  /  ")
        val second = y + if (overlay)-45f else 34f
        line(detail, left, second, 22f, w * .45f - left - 14, color = gray)
        line(date, right, second, 22f, w * .53f - pad, true, gray)
        if (b.showExif && data.optics.isNotBlank()) {
            line(data.optics, right, y, 27f, w * .53f - pad, true)
        }
        if (!film && !overlay && (date.isNotBlank() || b.showExif && data.optics.isNotBlank())) {
            p.color = if (dark)0xff2a2d34.toInt() else 0xffe2e4e8.toInt()
            canvas.drawRect(w * .45f, y - 27, w * .45f + 1.5f, y + 34, p)
        }
        return out
    }
}
