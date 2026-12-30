package com.frmln.camera.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleaseTest {
    private val digest = "a".repeat(64)

    private fun entry(version: String): String =
        """{"tag_name":"v$version","assets":[{"name":"FRMLN-v$version.apk",
            "id":7,"size":100,"digest":"sha256:$digest"}]}"""

    @Test
    fun comparesNumericCandidatesAndFinalRelease() {
        val versions = "[${entry("1.0.0-rc.10")},${entry("1.0.0-rc.9")}]"
        assertEquals("1.0.0-rc.10", latestRelease(versions, "1.0.0-rc.4")?.version)
        assertEquals("1.0.0", latestRelease("[${entry("1.0.0")}]", "1.0.0-rc.10")?.version)
        assertNull(latestRelease(versions, "1.0.0-rc.10"))
        assertNull(latestRelease(versions, "1.1.0"))
    }

    @Test
    fun stableIgnoresPreviewsDraftsAndUnknownTags() {
        val draft = entry("4.0.0").replaceFirst("{", """{"draft":true,""")
        val versions = "[$draft,${entry("2.0.0-rc.1")},${entry("nightly")},${entry("1.0.1")}]"
        assertEquals("1.0.1", latestRelease(versions, "1.0.0")?.version)
        assertNull(latestRelease("[]", "1.0.0"))
    }

    @Test
    fun rejectsWrongAssetInvalidDigestAndUnboundedSize() {
        val json = "[${entry("1.0.1")}]"
        listOf(json.replace("apk", "aab"), json.replace(digest, "bad"), json.replace("100", "999999999")).forEach {
            assertThrows(IllegalArgumentException::class.java) { latestRelease(it, "1.0.0") }
        }
    }
}
