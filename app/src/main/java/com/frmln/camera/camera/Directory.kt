@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.location.Location
import java.io.RandomAccessFile
import kotlin.math.roundToInt
import androidx.exifinterface.media.ExifInterface as Exif

internal fun Directory.identity(
    io: RandomAccessFile,
    metadata: CaptureMetadata,
    location: Location?,
) {
    val tags = metadata.tags
    ascii(271, tags[Exif.TAG_MAKE])
    ascii(272, tags[Exif.TAG_MODEL])
    ascii(305, metadata.software)
    ascii(270, tags[Exif.TAG_IMAGE_DESCRIPTION])
    val packet = metadata.xmp.toByteArray()
    field(700, 1, packet.size, packet)
    run {
        val exif = Directory(io, value(34665) ?: 0)
        exif.rational(33434, tags[Exif.TAG_EXPOSURE_TIME]?.toDouble())
        exif.rational(33437, tags[Exif.TAG_F_NUMBER]?.toDouble())
        exif.rational(37386, tags[Exif.TAG_FOCAL_LENGTH]?.toDouble())
        exif.ascii(42035, tags[Exif.TAG_LENS_MAKE])
        exif.ascii(42036, tags[Exif.TAG_LENS_MODEL])
        exif.ascii(36881, tags[Exif.TAG_OFFSET_TIME_ORIGINAL])
        exif.ascii(37521, tags[Exif.TAG_SUBSEC_TIME_ORIGINAL])
        exif.ascii(36867, tags[Exif.TAG_DATETIME_ORIGINAL])
        exif.ascii(36868, tags[Exif.TAG_DATETIME_DIGITIZED])
        exif.rational(37377, tags[Exif.TAG_SHUTTER_SPEED_VALUE]?.toDouble(), true)
        exif.rational(37378, tags[Exif.TAG_APERTURE_VALUE]?.toDouble())
        exif.rational(37380, tags[Exif.TAG_EXPOSURE_BIAS_VALUE]?.toDouble(), true)
        val comment = ("ASCII\u0000\u0000\u0000" + tags[Exif.TAG_USER_COMMENT]).toByteArray()
        exif.field(37510, 7, comment.size, comment)
        mapOf(
            34855 to Exif.TAG_PHOTOGRAPHIC_SENSITIVITY,
            41989 to Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            34850 to Exif.TAG_EXPOSURE_PROGRAM,
            37383 to Exif.TAG_METERING_MODE,
            37385 to Exif.TAG_FLASH,
            41987 to Exif.TAG_WHITE_BALANCE,
        ).forEach { (id, key) ->
            tags[key]?.let { v -> exif.field(id, 3, 1, little(2).putShort(v.toShort()).array()) }
        }
        number(34665, exif.append())
    }
    if (location != null) {
        value(34853)?.let {
            val gps = Directory(io, it)
            gps.position(location)
            number(34853, gps.append())
        }
    }
}

private fun Directory.position(location: Location) {
    if (location.hasAltitude()) {
        field(5, 1, 1, byteArrayOf(if (location.altitude < 0) 1 else 0))
        rational(6, kotlin.math.abs(location.altitude))
    }
    val method = ("ASCII\u0000\u0000\u0000" + location.provider.orEmpty().uppercase()).toByteArray()
    field(27, 7, method.size, method)
    location.extras?.let {
        if (it.containsKey("hdop")) rational(11, it.getDouble("hdop"))
        if (it.containsKey("magnetic")) {
            ascii(16, "M")
            rational(17, it.getFloat("magnetic").toDouble())
        }
    }
}
