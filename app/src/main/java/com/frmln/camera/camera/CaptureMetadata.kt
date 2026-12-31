@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.os.Build
import com.frmln.camera.BuildConfig
import com.frmln.camera.ui.CameraMode
import com.frmln.camera.ui.CameraUiState
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.roundToInt
import androidx.exifinterface.media.ExifInterface as Exif

private fun fraction(value: Double) = "${(value * 100000).roundToInt()}/100000"

internal fun equivalent(
    focal: Double,
    width: Double,
    height: Double,
): Int = (focal * hypot(36.0, 24.0) / hypot(width, height)).roundToInt()

internal class CaptureMetadata(
    val tags: Map<String, String>,
    val software: String = "FRMLN ${BuildConfig.VERSION_NAME}",
) {
    val xmp =
        """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
        <rdf:Description rdf:about="" xmlns:xmp="http://ns.adobe.com/xap/1.0/"
        xmp:CreatorTool="FRMLN Camera ${BuildConfig.VERSION_NAME}"/></rdf:RDF></x:xmpmeta>"""

    fun write(
        jpg: File,
        state: CameraUiState,
    ) {
        val exif = Exif(jpg)
        tags.forEach { (key, value) ->
            val rational =
                key == Exif.TAG_FOCAL_LENGTH ||
                    key in setOf(Exif.TAG_SHUTTER_SPEED_VALUE, Exif.TAG_APERTURE_VALUE, Exif.TAG_EXPOSURE_BIAS_VALUE)
            exif.setAttribute(key, if (rational) fraction(value.toDouble()) else value)
        }
        exif.setAttribute(Exif.TAG_SOFTWARE, software)
        exif.setAttribute(Exif.TAG_XMP, xmp)
        state.gps?.let { fix ->
            exif.setGpsInfo(fix)
            exif.setAttribute(Exif.TAG_GPS_PROCESSING_METHOD, fix.provider?.uppercase(Locale.ROOT))
            val extras = fix.extras
            if (extras?.containsKey("hdop") == true) {
                exif.setAttribute(Exif.TAG_GPS_DOP, fraction(extras.getDouble("hdop")))
            }
            if (extras?.containsKey("magnetic") == true) {
                exif.setAttribute(Exif.TAG_GPS_IMG_DIRECTION, fraction(extras.getFloat("magnetic").toDouble()))
                exif.setAttribute(Exif.TAG_GPS_IMG_DIRECTION_REF, "M")
            }
        }
        exif.saveAttributes()
        ExifApp1Guard.verify(jpg)
    }

    fun assertion(): Map<String, String> =
        tags.mapNotNull { (key, value) ->
            when (key) {
                Exif.TAG_MAKE, Exif.TAG_MODEL -> "tiff:$key" to value
                Exif.TAG_LENS_MODEL -> "exifEX:$key" to value
                Exif.TAG_FOCAL_LENGTH, Exif.TAG_EXPOSURE_TIME, Exif.TAG_F_NUMBER,
                Exif.TAG_PHOTOGRAPHIC_SENSITIVITY, Exif.TAG_DATETIME_ORIGINAL,
                -> "exif:$key" to value
                else -> null
            }
        }.toMap() + ("tiff:Software" to software)
}

internal fun captureMetadata(
    shot: CaptureStore.Shot,
    result: CaptureResult,
    now: ZonedDateTime = ZonedDateTime.now(),
): CaptureMetadata {
    val state = shot.state
    val make = Build.MANUFACTURER.trim().lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
    val summary = "FRMLN | ${state.look.label} | ${state.ratio.label}"
    val date = now.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US))
    val tags =
        mutableMapOf(
            Exif.TAG_MAKE to make,
            Exif.TAG_MODEL to Build.MODEL,
            Exif.TAG_ORIENTATION to shot.orientation.toString(),
            Exif.TAG_IMAGE_DESCRIPTION to summary,
            Exif.TAG_USER_COMMENT to summary,
            Exif.TAG_DATETIME to date,
            Exif.TAG_DATETIME_ORIGINAL to date,
            Exif.TAG_DATETIME_DIGITIZED to date,
            Exif.TAG_SUBSEC_TIME_ORIGINAL to now.format(DateTimeFormatter.ofPattern("SSS", Locale.US)),
            Exif.TAG_OFFSET_TIME_ORIGINAL to now.format(DateTimeFormatter.ofPattern("xxx", Locale.US)),
            Exif.TAG_FLASH to "16",
            Exif.TAG_COLOR_SPACE to "1",
            Exif.TAG_METERING_MODE to if (result.get(CaptureResult.CONTROL_AE_REGIONS).isNullOrEmpty()) "0" else "3",
            Exif.TAG_WHITE_BALANCE to if (result.get(CaptureResult.CONTROL_AWB_MODE) == 1) "0" else "1",
        )
    tags[Exif.TAG_EXPOSURE_PROGRAM] =
        when (state.mode) {
            CameraMode.M -> "1"
            CameraMode.S -> "4"
            CameraMode.P -> "2"
        }
    if (state.copyrightLabel.isNotBlank()) tags[Exif.TAG_COPYRIGHT] = state.copyrightLabel
    optics(tags, shot.characteristics, result, make)
    return CaptureMetadata(tags)
}

private fun optics(
    tags: MutableMap<String, String>,
    c: CameraCharacteristics,
    r: CaptureResult,
    make: String,
) {
    r.get(CaptureResult.SENSOR_SENSITIVITY)?.let { tags[Exif.TAG_PHOTOGRAPHIC_SENSITIVITY] = it.toString() }
    r.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.takeIf { it > 0 }?.let {
        val seconds = it / 1e9
        tags[Exif.TAG_EXPOSURE_TIME] = seconds.toString()
        tags[Exif.TAG_SHUTTER_SPEED_VALUE] = (-log2(seconds)).toString()
    }
    val step = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toDouble()
    r.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)?.let {
        if (step != null) tags[Exif.TAG_EXPOSURE_BIAS_VALUE] = (it * step).toString()
    }
    val aperture = r.get(CaptureResult.LENS_APERTURE)?.takeIf { it > 0 }
    aperture?.let {
        tags[Exif.TAG_F_NUMBER] = it.toString()
        tags[Exif.TAG_APERTURE_VALUE] = (2 * log2(it)).toString()
    }
    r.get(CaptureResult.LENS_FOCAL_LENGTH)?.let { focal ->
        tags[Exif.TAG_FOCAL_LENGTH] = focal.toString()
        tags[Exif.TAG_LENS_MAKE] = make
        tags[Exif.TAG_LENS_MODEL] = "$make ${Build.MODEL} ${focal}mm" + (aperture?.let { " f/$it" } ?: "")
        c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.takeIf { it.width > 0 && it.height > 0 }?.let {
            val mm = equivalent(focal.toDouble(), it.width.toDouble(), it.height.toDouble())
            tags[Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM] = mm.toString()
        }
    }
}
