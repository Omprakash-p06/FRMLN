package com.frmln.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntervalometerTest {
    @Test
    fun schedulesOnDriftCorrectedCadenceAndStopsAtTotalShots() {
        var now = 10_000L
        val controller = IntervalometerController(clockMs = { now })

        val started = controller.start(IntervalometerController.Config(intervalSeconds = 5, totalShots = 3))
        assertTrue(started.running)
        assertEquals(0L, controller.nextDelayMs(isCameraBusy = false))

        controller.markShotDispatched()
        assertEquals(5_000L, controller.nextDelayMs(isCameraBusy = false))

        now = 15_000L
        assertEquals(0L, controller.nextDelayMs(isCameraBusy = false))
        controller.markShotDispatched()
        assertEquals("INT 5s · 03/03", controller.currentStatus().label)

        now = 20_000L
        controller.markShotDispatched()
        assertFalse(controller.isRunning())
        assertNull(controller.nextDelayMs(isCameraBusy = false))
    }

    @Test
    fun busyOverrunDelaysWithoutOverlapAndShiftsAnchor() {
        var now = 1_000L
        val controller = IntervalometerController(clockMs = { now })
        controller.start(IntervalometerController.Config(intervalSeconds = 2, totalShots = 3))
        controller.markShotDispatched()

        now = 3_500L // 500ms late due to busy camera
        assertEquals(50L, controller.nextDelayMs(isCameraBusy = true))
        assertEquals(0L, controller.nextDelayMs(isCameraBusy = false))
        controller.markShotDispatched()

        // Next shot should be full 2000ms after 3500ms (at 5500ms), not piled up at 5000ms
        assertEquals(2_000L, controller.nextDelayMs(isCameraBusy = false))
    }

    @Test
    fun stopCancelsImmediatelyAndPreservesCompletedCount() {
        val now = 0L
        val controller = IntervalometerController(clockMs = { now })
        controller.start(IntervalometerController.Config(intervalSeconds = 5, totalShots = 10))
        controller.markShotDispatched()

        val stopped = controller.stop()
        assertFalse(stopped.running)
        assertEquals(1, stopped.completedShots)
        assertNull(controller.nextDelayMs(isCameraBusy = false))
    }
}
