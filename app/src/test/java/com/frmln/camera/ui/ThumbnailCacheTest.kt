package com.frmln.camera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ThumbnailCacheTest {
    @Test fun eviction() {
        val dir = createTempDirectory().toFile()
        try {
            val old = File(dir, ThumbnailCache.key("one", 360))
            val recent = File(dir, ThumbnailCache.key("two", 360))
            assertNotEquals(old.name, ThumbnailCache.key("one", 128))
            old.writeText("old")
            old.setLastModified(10000)
            recent.writeText("new")
            ThumbnailCache.trim(dir, 3)
            assertEquals(listOf(recent.name), dir.list().orEmpty().toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
