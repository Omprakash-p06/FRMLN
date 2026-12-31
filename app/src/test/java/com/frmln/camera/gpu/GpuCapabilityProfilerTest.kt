package com.frmln.camera.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuCapabilityProfilerTest {
    private val full =
        GpuCapabilityProfiler.Capabilities(
            maxInvocationsPerWorkgroup = 256,
            maxStorageBuffersPerShaderStage = 7,
            maxWorkgroupStorageSize = 16_384,
        )
    private val weak =
        GpuCapabilityProfiler.Capabilities(
            maxInvocationsPerWorkgroup = 128,
            maxStorageBuffersPerShaderStage = 3,
            maxWorkgroupStorageSize = 4096,
        )
    private val adapter =
        GpuCapabilityProfiler.AdapterIdentity(
            vendor = "Vendor",
            architecture = "Arch",
            device = "Device",
            description = "Description",
            vendorId = 1,
            deviceId = 2,
            backendType = 3,
        )
    private val identity =
        GpuCapabilityProfiler.Identity(
            driverVersion = "driver-1",
            osBuildFingerprint = "os-build",
            appVersionCode = 6,
            gpuRuntimeVersion = "webgpu-alpha06",
        )

    @Test fun tiledRequiresAllThreeWorkgroupLimits() {
        assertTrue(full.supportsTiled())
        assertTrue(full.supportsPortable())
        assertFalse(full.copy(maxInvocationsPerWorkgroup = 128).supportsTiled())
        assertFalse(full.copy(maxStorageBuffersPerShaderStage = 6).supportsTiled())
        assertFalse(full.copy(maxWorkgroupStorageSize = 16_383).supportsTiled())
    }

    @Test fun portablePrefilterIsWeakerThanTiled() {
        assertFalse(weak.supportsTiled())
        assertTrue(weak.supportsPortable())
        assertFalse(weak.copy(maxStorageBuffersPerShaderStage = 2).supportsPortable())
        assertFalse(weak.copy(maxInvocationsPerWorkgroup = 32).supportsPortable())
    }

    @Test fun bandBindingLimitChecksLargestStorageBuffer() {
        val limited = full.copy(maxStorageBufferBindingSize = 2_000_000)
        assertTrue(limited.supportsBand(1000, 64, 1000))
        assertFalse(limited.supportsBand(4096, 256, 1000))
        assertNotNull(adapter)
    }

    @Test fun cacheKeyChangesForEveryCompatibilityInput() {
        val shader = GpuCapabilityProfiler.shaderHash(listOf("a", "b"))
        val key = GpuCapabilityProfiler.cacheKey(adapter, identity, shader)
        assertNotNull(key)
        assertEquals(key, GpuCapabilityProfiler.cacheKey(adapter.copy(), identity.copy(), shader))
        assertNotEquals(key, GpuCapabilityProfiler.cacheKey(adapter.copy(device = "Other"), identity, shader))
        assertNotEquals(key, GpuCapabilityProfiler.cacheKey(adapter, identity.copy(driverVersion = "driver-2"), shader))
        assertNotEquals(
            key,
            GpuCapabilityProfiler.cacheKey(adapter, identity.copy(osBuildFingerprint = "os-2"), shader),
        )
        assertNotEquals(key, GpuCapabilityProfiler.cacheKey(adapter, identity.copy(appVersionCode = 7), shader))
        assertNotEquals(key, GpuCapabilityProfiler.cacheKey(adapter, identity.copy(gpuRuntimeVersion = "next"), shader))
        assertNotEquals(
            key,
            GpuCapabilityProfiler.cacheKey(adapter, identity, GpuCapabilityProfiler.shaderHash(listOf("a", "c"))),
        )
    }

    @Test fun incompleteIdentityYieldsNoCacheKey() {
        assertNull(
            GpuCapabilityProfiler.cacheKey(
                adapter.copy(vendor = ""),
                identity,
                GpuCapabilityProfiler.shaderHash(listOf("a")),
            ),
        )
        assertNull(
            GpuCapabilityProfiler.cacheKey(
                adapter,
                identity.copy(osBuildFingerprint = ""),
                GpuCapabilityProfiler.shaderHash(listOf("a")),
            ),
        )
        assertNull(
            GpuCapabilityProfiler.cacheKey(
                adapter,
                identity.copy(appVersionCode = 0),
                GpuCapabilityProfiler.shaderHash(listOf("a")),
            ),
        )
        assertNull(GpuCapabilityProfiler.cacheKey(adapter, identity, ""))
    }
}
