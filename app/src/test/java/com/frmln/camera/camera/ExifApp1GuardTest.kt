package com.frmln.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExifApp1GuardTest {
    @Test
    fun lengthIncludesTwoBytes() {
        assertEquals(65535, ExifApp1Guard.length(65533))
        assertTrue(runCatching { ExifApp1Guard.length(65534) }.isFailure)
    }

    @Test
    fun rejectsTruncatedSegment() {
        val jpeg = File.createTempFile("exif", ".jpg")
        try {
            jpeg.writeBytes(byteArrayOf(-1, -40, -1, -31, 0, 8, 69, 120, 105, 102, 0, 0, -1, -38))
            ExifApp1Guard.verify(jpeg)
            jpeg.writeBytes(jpeg.readBytes().copyOf(10))
            assertTrue(runCatching { ExifApp1Guard.verify(jpeg) }.isFailure)
        } finally {
            jpeg.delete()
        }
    }
}
