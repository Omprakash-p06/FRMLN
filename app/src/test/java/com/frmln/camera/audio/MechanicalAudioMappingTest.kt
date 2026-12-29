package com.frmln.camera.audio

import com.frmln.camera.ui.FramelineRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MechanicalAudioMappingTest {
    @Test
    fun everyFramelineRatioMapsToDistinctMechanicalCue() {
        val cues = FramelineRatio.entries.map(MechanicalAudioMapper::cueForRatio)
        assertEquals(FramelineRatio.entries.size, cues.toSet().size)
        assertEquals(MechanicalCue.RATIO_1_1, MechanicalAudioMapper.cueForRatio(FramelineRatio.ONE_ONE))
        assertEquals(MechanicalCue.RATIO_2_1, MechanicalAudioMapper.cueForRatio(FramelineRatio.TWO_ONE))
    }

    @Test
    fun dialTickIsQuieterThanFullClickUnlessClampedAtBoundary() {
        val normalTick = MechanicalAudioMapper.volumeFor(MechanicalCue.DIAL_TICK, boundary = false)
        val boundaryTick = MechanicalAudioMapper.volumeFor(MechanicalCue.DIAL_TICK, boundary = true)
        val shutterVol = MechanicalAudioMapper.volumeFor(MechanicalCue.SHUTTER)
        assertTrue(normalTick < shutterVol)
        assertEquals(shutterVol, boundaryTick, 1e-6f)
    }
}
