package com.frmln.camera.ui

import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

class ShareTest {
    @Test fun untouched() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val data = listOf(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6))
        val files =
            data.map {
                    bytes ->
                File.createTempFile("photo", ".test", context.cacheDir).apply { writeBytes(bytes) }
            }
        val inputs = files.map { Uri.fromFile(it) }
        try {
            val share = OriginalShare.intent(context, inputs)
            assertEquals(Intent.ACTION_SEND_MULTIPLE, share.action)
            assertEquals(2, share.clipData?.itemCount)
            val zip = OriginalShare.archive(context, inputs, "FRMLN_test")
            try {
                ZipInputStream(checkNotNull(context.contentResolver.openInputStream(zip))).use { stream ->
                    data.forEach { expected ->
                        checkNotNull(stream.nextEntry)
                        assertArrayEquals(expected, stream.readBytes())
                    }
                }
            } finally {
                context.contentResolver.delete(zip, null, null)
            }
        } finally {
            files.forEach { it.delete() }
        }
    }
}
