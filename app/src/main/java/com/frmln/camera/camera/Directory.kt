@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.location.Location
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import androidx.exifinterface.media.ExifInterface as Exif

internal fun little(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

internal fun RandomAccessFile.block(
    offset: Int,
    size: Int,
): ByteBuffer {
    require(offset >= 0 && size in 0..16_777_216 && offset.toLong() + size <= length())
    seek(offset.toLong())
    return little(size).also { readFully(it.array()) }
}

internal class Directory(private val io: RandomAccessFile, offset: Int) {
    private val entries = sortedMapOf<Int, ByteBuffer>()
    private val next: Int

    init {
        val count = if (offset == 0) 0 else io.block(offset, 2).short.toInt()
        require(count in 0..4096)
        repeat(count) {
            val entry = io.block(offset + 2 + it * 12, 12)
            entries[entry.getShort(0).toInt() and 65535] = entry
        }
        next = if (offset == 0) 0 else io.block(offset + 2 + count * 12, 4).int
    }

    fun value(tag: Int) = entries[tag]?.getInt(8)

    fun data(tag: Int): ByteBuffer? {
        val entry = entries[tag] ?: return null
        val unit =
            when (entry.getShort(2).toInt()) {
                1, 2, 7 -> 1
                3 -> 2
                4, 9, 11 -> 4
                5, 10, 12 -> 8
                else -> error("Unsupported TIFF type")
            }
        val size = Math.multiplyExact(entry.getInt(4), unit)
        require(size > 0)
        return if (size <= 4) {
            little(size).apply {
                put(entry.array(), 8, size)
                rewind()
            }
        } else {
            io.block(entry.getInt(8), size)
        }
    }

    fun field(
        tag: Int,
        type: Int,
        count: Int,
        bytes: ByteArray,
    ) {
        val entry = little(12).putShort(tag.toShort()).putShort(type.toShort()).putInt(count)
        if (bytes.size <= 4) {
            entry.put(bytes)
        } else {
            io.seek(io.length())
            if (io.length() % 2 != 0L) io.write(0)
            entry.putInt(Math.toIntExact(io.filePointer))
            io.write(bytes)
        }
        entries[tag] = entry
    }

    fun number(
        tag: Int,
        value: Int,
    ) = field(tag, 4, 1, little(4).putInt(value).array())

    fun ascii(
        tag: Int,
        value: String?,
    ) {
        if (value == null) return
        val bytes = (value + '\u0000').toByteArray(Charsets.US_ASCII)
        field(tag, 2, bytes.size, bytes)
    }

    fun rational(
        tag: Int,
        value: Double?,
        signed: Boolean = false,
    ) {
        if (value == null || !value.isFinite()) return
        val denominator = if (kotlin.math.abs(value) > 2000) 1000 else 1_000_000
        val data = little(8).putInt((value * denominator).roundToInt()).putInt(denominator)
        field(tag, if (signed) 10 else 5, 1, data.array())
    }

    fun append(): Int {
        io.seek(io.length())
        if (io.length() % 2 != 0L) io.write(0)
        val offset = Math.toIntExact(io.filePointer)
        io.write(little(2).putShort(entries.size.toShort()).array())
        entries.values.forEach { io.write(it.array()) }
        io.write(little(4).putInt(next).array())
        return offset
    }
}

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
