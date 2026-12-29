package com.frmln.camera.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class C2paManifestBuilderTest {
    @Test
    fun dngManifestContainsCreatedActionWithoutGradeOrLutParameters() {
        val json =
            C2paManifestBuilder.buildJson(
                C2paManifestBuilder.ManifestSpec(
                    fileName = "FRMLN_261229_230000_000_CHRM.dng",
                    isJpeg = false,
                    lookName = "CHRM",
                    ratioLabel = "3:2",
                    lutTitle = "Film",
                    lutSha256 = "abc123",
                    lutMix = 80,
                    aebOffset = -1,
                ),
            )
        assertTrue(json.contains("\"c2pa.created\""))
        assertFalse(json.contains("\"c2pa.adjustedColor\""))
        assertFalse(json.contains("\"frmln.lut\""))
        assertFalse(json.contains("\"frmln.aeb\""))
    }

    @Test
    fun jpegManifestIncludesLookRatioLutAebAndCombinedFlagsWhenActive() {
        val json =
            C2paManifestBuilder.buildJson(
                C2paManifestBuilder.ManifestSpec(
                    fileName = "FRMLN_261229_230000_000_CHRM_AEB+1.jpg",
                    isJpeg = true,
                    lookName = "CHRM",
                    ratioLabel = "3:2",
                    lutTitle = "WarmNeg",
                    lutSha256 = "deadbeef",
                    lutMix = 65,
                    aebOffset = 1,
                    combinedRawJpg = true,
                ),
            )
        assertTrue(json.contains("\"c2pa.created\""))
        assertTrue(json.contains("\"c2pa.adjustedColor\""))
        assertTrue(json.contains("\"frmln.look\":\"CHRM\""))
        assertTrue(json.contains("\"frmln.ratio\":\"3:2\""))
        assertTrue(json.contains("\"frmln.lut\""))
        assertTrue(json.contains("\"frmln.lutMix\":65"))
        assertTrue(json.contains("\"frmln.aeb\":1"))
        assertTrue(json.contains("\"frmln.combined\":true"))
    }

    @Test
    fun jpegManifestOmitsLutWhenMixIsZero() {
        val json =
            C2paManifestBuilder.buildJson(
                C2paManifestBuilder.ManifestSpec(
                    fileName = "FRMLN_test_NEUT.jpg",
                    isJpeg = true,
                    lookName = "NEUT",
                    ratioLabel = "4:3",
                    lutTitle = "WarmNeg",
                    lutSha256 = "deadbeef",
                    lutMix = 0,
                ),
            )
        assertFalse(json.contains("\"frmln.lut\""))
        assertFalse(json.contains("\"frmln.lutMix\""))
        assertFalse(json.contains("\"frmln.combined\""))
    }
}
