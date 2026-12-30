package com.frmln.camera.camera

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMetadataTest {
    @Test
    fun identityAndOptics() {
        val metadata = CaptureMetadata(mapOf("Make" to "Example", "FocalLength" to "6.0"))
        assertTrue(metadata.software.startsWith("FRMLN 1."))
        assertTrue(metadata.xmp.contains("FRMLN Camera"))
        assertEquals(26, equivalent(6.0, 8.0, 6.0))
        val spec = C2paManifestBuilder.ManifestSpec("shot.jpg", true, "NEUT", "3:2", exif = metadata.assertion())
        val json = JSONObject(C2paManifestBuilder.buildJson(spec))
        val agent = json.getJSONArray("claim_generator_info").getJSONObject(0)
        assertEquals("FRMLN Camera", agent.getString("name"))
        assertEquals(spec.appVersion, agent.getString("version"))
        val exif = json.getJSONArray("assertions").getJSONObject(1)
        assertEquals("stds.exif", exif.getString("label"))
        assertEquals(metadata.software, exif.getJSONObject("data").getString("tiff:Software"))
    }
}
