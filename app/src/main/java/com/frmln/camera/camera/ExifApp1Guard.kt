package com.frmln.camera.camera

import java.io.DataInputStream
import java.io.File

@Suppress("MagicNumber")
object ExifApp1Guard {
    private const val MAX_PAYLOAD = 65533
    private const val START = 0xffd8
    private const val APP1 = 0xffe1
    private const val SCAN = 0xffda
    private const val END = 0xffd9
    private const val EXIF = 0x45786966
    private const val IDENTIFIER_BYTES = 6

    fun length(payload: Int): Int {
        require(payload in 0..MAX_PAYLOAD) { "APP1 segment exceeds 64 KB" }
        return payload + 2
    }

// Validate the finished temporary JPEG before publishing any bytes.
    fun verify(jpeg: File) {
        DataInputStream(jpeg.inputStream().buffered()).use { input ->
            require(input.readUnsignedShort() == START)
            var found = false
            var marker = input.readUnsignedShort()
            while (marker != SCAN && marker != END) {
                require(marker ushr 8 == 255)
                val size = input.readUnsignedShort() - 2
                length(size)
                val signature = marker == APP1 && size >= IDENTIFIER_BYTES
                if (signature && isExif(input)) {
                    require(!found)
                    found = true
                }
                val remaining = if (signature) size - IDENTIFIER_BYTES else size
                require(input.skipBytes(remaining) == remaining)
                marker = input.readUnsignedShort()
            }
            require(found && marker == SCAN)
        }
    }

    private fun isExif(input: DataInputStream): Boolean {
        val name = input.readInt()
        val suffix = input.readUnsignedShort()
        return name == EXIF && suffix == 0
    }
}
