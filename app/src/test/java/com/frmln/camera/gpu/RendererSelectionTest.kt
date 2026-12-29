package com.frmln.camera.gpu

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RendererSelectionTest {
    private val ready = GpuState.Ready(12, "verified")
    private val mismatch = GpuState.Unavailable("gray mismatch")

    @Test fun healthyPrimarySkipsFallback() =
        runBlocking {
            val result =
                selectRenderer {
                    check(!it)
                    ready
                }
            assertEquals(ready, result)
        }

    @Test fun mismatchRequiresIndependentVerification() =
        runBlocking {
            val attempts = mutableListOf<Boolean>()
            val result =
                selectRenderer {
                    attempts.add(it)
                    if (it) ready else mismatch
                }
            assertEquals(listOf(false, true), attempts)
            assertEquals(ready, result)
        }

    @Test fun bothFailuresKeepJpegDisabled() =
        runBlocking {
            val failure = GpuState.Unavailable("portable failed")
            assertEquals(failure, selectRenderer { if (it) failure else mismatch })
        }
}
