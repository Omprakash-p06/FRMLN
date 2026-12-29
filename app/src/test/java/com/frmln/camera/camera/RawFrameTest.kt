package com.frmln.camera.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class RawFrameTest {
    @Test fun stripsPadding() {
        val file = File.createTempFile("raw", "bin")
        try {
            spool(ByteBuffer.wrap(byteArrayOf(1, 2, 0, 0, 3, 4)), 1, 2, 4, file)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), file.readBytes())
            assertTrue(runCatching { spool(ByteBuffer.allocate(2), 1, 2, 4, file) }.isFailure)
        } finally {
            file.delete()
        }
    }

    @Test fun centeredEven() {
        for (i in 100..2100) {
            val c = crop(i, i + 1, 4, 3)
            assertTrue(
                c.width * 3 == c.height * 4 && c.x % 2 == 0 && c.y % 2 == 0 &&
                    c.x + c.width <= i && c.y + c.height <= i + 1,
            )
        }
    }
}
