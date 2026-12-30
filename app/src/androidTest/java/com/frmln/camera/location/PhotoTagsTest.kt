package com.frmln.camera.location

import android.graphics.Bitmap
import android.location.Location
import android.os.Bundle
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.frmln.camera.camera.CaptureMetadata
import com.frmln.camera.camera.PhotoCredentials
import com.frmln.camera.ui.CameraUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

class PhotoTagsTest {
    @Test
    fun signedGpsRoundTrip() {
        val gps =
            Location("gps").apply {
                latitude = -12.5
                longitude = 34.5
                altitude = -23.0
                time = 1_700_000_000_000L
                accuracy = 4f
                extras =
                    Bundle().apply {
                        putDouble("hdop", 1.3)
                        putFloat("magnetic", 123.5f)
                    }
            }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val jpg = File.createTempFile("geo", ".jpg", context.cacheDir)
        try {
            val state = CameraUiState(geo = true, gps = gps)
            val metadata = CaptureMetadata(mapOf(ExifInterface.TAG_MAKE to "Example"))
            jpg.outputStream().use {
                Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
            metadata.write(jpg, state)
            PhotoCredentials.sign(jpg, state, exif = metadata.assertion())
            check(PhotoCredentials.valid(jpg))
            val exif = ExifInterface(jpg)
            assertEquals(metadata.software, exif.getAttribute(ExifInterface.TAG_SOFTWARE))
            assertNotNull(exif.getAttribute(ExifInterface.TAG_XMP))
            assertEquals(-12.5, requireNotNull(exif.latLong)[0], 0.0001)
            assertEquals(34.5, requireNotNull(exif.latLong)[1], 0.0001)
            assertEquals(-23.0, exif.getAltitude(0.0), 0.01)
            assertEquals(gps.time, exif.gpsDateTime)
            assertEquals("M", exif.getAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF))
            assertEquals(123.5, exif.getAttributeDouble(ExifInterface.TAG_GPS_IMG_DIRECTION, 0.0), 0.01)
            assertEquals(1.3, exif.getAttributeDouble(ExifInterface.TAG_GPS_DOP, 0.0), 0.01)
            assertNotNull(exif.getAttribute(ExifInterface.TAG_GPS_PROCESSING_METHOD))
        } finally {
            jpg.delete()
        }
    }
}
