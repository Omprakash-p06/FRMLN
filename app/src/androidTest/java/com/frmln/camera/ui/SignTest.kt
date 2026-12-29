package com.frmln.camera.ui

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.frmln.camera.camera.PhotoCredentials
import org.junit.Test
import java.io.File

class SignTest {
    @Test fun local() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File(cache, "sample.jpg")
        try {
            file.outputStream().use {
                Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
            PhotoCredentials.sign(file, CameraUiState())
            check(PhotoCredentials.valid(file))
            val bytes = file.readBytes()
            val index = bytes.lastIndex - 5
            bytes[index] = (bytes[index].toInt() xor 1).toByte()
            file.writeBytes(bytes)
            check(!runCatching { PhotoCredentials.valid(file) }.getOrDefault(false))
        } finally {
            file.delete()
        }
    }
}
