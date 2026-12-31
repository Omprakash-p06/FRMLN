package com.frmln.camera.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CadenceTest {
    @Test fun scheduling() {
        val ids = listOf("a", "b")
        for (mode in DevelopScheduleMode.entries) {
            val q = Cadence()
            q.started()
            assertNull(q.next(ids, 100000))
            q.flushed(100, mode)
            q.started()
            q.flushed(300, mode)
            assertNull(q.next(ids, 299 + mode.ms))
            assertEquals("a", q.next(ids, 300 + mode.ms))
            q.started()
            q.promote("b")
            assertNull(q.next(ids, 50000))
            q.flushed(50000, mode)
            assertEquals("b", q.next(ids, 50000))
        }
    }

    @Test fun space() {
        assertFalse(enoughSpace(524287999))
        assertTrue(enoughSpace(524288000))
    }
}
