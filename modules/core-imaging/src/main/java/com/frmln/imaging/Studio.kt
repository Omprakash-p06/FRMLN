package com.frmln.imaging

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore.Images.Media
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.frmln.camera.ui.theme.DeckKey
import com.frmln.camera.ui.theme.GridRow
import java.io.File
import java.security.MessageDigest
import androidx.exifinterface.media.ExifInterface as Exif

@Composable
fun Studio(
    b: BrandingConfig,
    update: (BrandingConfig) -> Unit,
) {
    var writing by remember { mutableStateOf(false) }
    GridRow {
        BrandingTemplate.entries.forEachIndexed { index, template ->
            val label = listOf("Spec light", "Spec dark", "Film sheet", "Overlay")[index]
            DeckKey(label, active = b.template == template) { update(b.copy(template = template)) }
        }
    }
    GridRow {
        DeckKey("Mono pro", active = b.fontStyle == WatermarkFontStyle.MONO_PRO) {
            update(b.copy(fontStyle = WatermarkFontStyle.MONO_PRO))
        }
        DeckKey("Dot tech", active = b.fontStyle == WatermarkFontStyle.DOT_TECH) {
            update(b.copy(fontStyle = WatermarkFontStyle.DOT_TECH))
        }
        DeckKey("Accent dot", active = b.showAccentDot) { update(b.copy(showAccentDot = !b.showAccentDot)) }
        DeckKey("Signature", active = writing || b.customSignature.isNotBlank()) { writing = !writing }
    }
    GridRow {
        DeckKey("Optics", active = b.showExif) { update(b.copy(showExif = !b.showExif)) }
        DeckKey("Device", active = b.showDeviceModel) { update(b.copy(showDeviceModel = !b.showDeviceModel)) }
        DeckKey("Date", active = b.showDateTime) { update(b.copy(showDateTime = !b.showDateTime)) }
        DeckKey("Location", active = b.showLocation) { update(b.copy(showLocation = !b.showLocation)) }
    }
    GridRow {
        val overlay = b.template == BrandingTemplate.MINIMAL_OVERLAY
        DeckKey("Look", active = b.showLookBadge) { update(b.copy(showLookBadge = !b.showLookBadge)) }
        DeckKey("Light ink", active = overlay && b.overlayInk == OverlayInk.LIGHT_INK, enabled = overlay) {
            update(b.copy(overlayInk = OverlayInk.LIGHT_INK))
        }
        DeckKey("Dark ink", active = overlay && b.overlayInk == OverlayInk.DARK_INK, enabled = overlay) {
            update(b.copy(overlayInk = OverlayInk.DARK_INK))
        }
        DeckKey("Fade", active = overlay && b.scrim, enabled = overlay) { update(b.copy(scrim = !b.scrim)) }
    }
    if (writing) {
        com.frmln.camera.ui.theme.TextCell(b.customSignature, "Signature", 28) {
            update(b.copy(customSignature = it))
        }
    }
}

fun Context.digest(uri: Uri): String {
    val d = MessageDigest.getInstance("SHA-256")
    contentResolver.openInputStream(uri)!!.use { input ->
        val bytes = ByteArray(65536)
        while (true) {
            val n = input.read(bytes)
            if (n < 0)break
            d.update(bytes, 0, n)
        }
    }
    return d.digest().joinToString("") { "%02x".format(it) }
}

fun Context.editable(uri: Uri): Boolean = getSharedPreferences("exports", 0).contains(uri.toString())

fun Context.saveEdit(
    image: Bitmap,
    source: Uri,
    overrideExisting: Boolean,
    version: String,
    frame: Boolean = false,
): Uri {
    val resolver = contentResolver
    val prefs = getSharedPreferences("exports", 0)
    val tmp = File.createTempFile("export", ".jpg", cacheDir)
    val values = ContentValues()
    try {
        tmp.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
        val dest = Exif(tmp)
        runCatching { resolver.openInputStream(source)!!.use { Exif(it) } }.getOrNull()?.let { src ->
            listOf(
                Exif.TAG_MAKE,
                Exif.TAG_MODEL,
                Exif.TAG_LENS_MODEL,
                Exif.TAG_FOCAL_LENGTH,
                Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM,
                Exif.TAG_F_NUMBER,
                Exif.TAG_EXPOSURE_TIME,
                Exif.TAG_PHOTOGRAPHIC_SENSITIVITY,
                Exif.TAG_DATETIME_ORIGINAL,
                Exif.TAG_OFFSET_TIME_ORIGINAL,
                Exif.TAG_SUBSEC_TIME_ORIGINAL,
                Exif.TAG_USER_COMMENT,
                Exif.TAG_GPS_LATITUDE,
                Exif.TAG_GPS_LATITUDE_REF,
                Exif.TAG_GPS_LONGITUDE,
                Exif.TAG_GPS_LONGITUDE_REF,
                Exif.TAG_GPS_ALTITUDE,
                Exif.TAG_GPS_ALTITUDE_REF,
                Exif.TAG_GPS_TIMESTAMP,
                Exif.TAG_GPS_DATESTAMP,
            ).forEach {
                    k ->
                src.getAttribute(k)?.let { dest.setAttribute(k, it) }
            }
        }
        dest.setAttribute(Exif.TAG_SOFTWARE, version)
        dest.setAttribute(Exif.TAG_PIXEL_X_DIMENSION, image.width.toString())
        dest.setAttribute(Exif.TAG_PIXEL_Y_DIMENSION, image.height.toString())
        dest.saveAttributes()
        val backup = File(tmp.path + ".bak")
        val target =
            if (overrideExisting) {
                require(editable(source) && prefs.getString(source.toString(), null) == digest(source))
                resolver.openInputStream(source)!!.use { input -> backup.outputStream().use { input.copyTo(it) } }
                source
            } else {
                val stem =
                    runCatching {
                        resolver.query(source, arrayOf(Media.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst())it.getString(0).substringBeforeLast('.').take(65) else null
                        }
                    }.getOrNull() ?: "FRMLN"
                val prefix = if (stem.startsWith("FRMLN_"))stem else "FRMLN_$stem"
                values.put(
                    Media.DISPLAY_NAME,
                    prefix + (if (frame)"_FRAME_" else "_edit_") + System.currentTimeMillis() + ".jpg",
                )
                values.put(Media.MIME_TYPE, "image/jpeg")
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    values.put(Media.RELATIVE_PATH, "Pictures/FRMLN")
                    values.put(Media.IS_PENDING, 1)
                }
                checkNotNull(resolver.insert(Media.EXTERNAL_CONTENT_URI, values))
            }

        fun send(file: File) {
            resolver.openOutputStream(target, "wt")!!.use { output -> file.inputStream().use { it.copyTo(output) } }
        }
        try {
            send(tmp)
            if (!overrideExisting && android.os.Build.VERSION.SDK_INT >= 29) {
                values.clear()
                values.put(Media.IS_PENDING, 0)
                check(resolver.update(target, values, null, null) == 1)
            }
            prefs.edit().putString(target.toString(), digest(target)).apply()
            backup.delete()
            return target
        } catch (error: Exception) {
            if (overrideExisting) {
                send(backup)
                backup.delete()
            } else {
                resolver.delete(target, null, null)
            }
            throw error
        }
    } finally {
        tmp.delete()
    }
}
