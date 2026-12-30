package com.frmln.camera.gpu

import java.security.MessageDigest

/**
 * Adapter limit pre-filters and compatibility-cache key derivation.
 *
 * Limits only rule out dispatches that cannot run. A renderer is enabled only after the
 * pixel-verified self-test in [BandedDevelopEngine.verify] succeeds.
 */
@Suppress("MagicNumber", "ComplexCondition", "ReturnCount")
object GpuCapabilityProfiler {
    const val TILED_MIN_INVOCATIONS = 256
    const val TILED_MIN_STORAGE_BUFFERS = 7
    const val TILED_MIN_WORKGROUP_STORAGE = 16_384
    const val PORTABLE_MIN_INVOCATIONS = 64
    const val PORTABLE_MIN_STORAGE_BUFFERS = 3

    data class Capabilities(
        val maxInvocationsPerWorkgroup: Int,
        val maxStorageBuffersPerShaderStage: Int,
        val maxWorkgroupStorageSize: Int,
        val maxBufferSize: Long = Long.MAX_VALUE,
        val maxStorageBufferBindingSize: Long = Long.MAX_VALUE,
    ) {
        fun supportsTiled(): Boolean =
            maxInvocationsPerWorkgroup >= TILED_MIN_INVOCATIONS &&
                maxStorageBuffersPerShaderStage >= TILED_MIN_STORAGE_BUFFERS &&
                maxWorkgroupStorageSize >= TILED_MIN_WORKGROUP_STORAGE

        fun supportsPortable(): Boolean =
            maxInvocationsPerWorkgroup >= PORTABLE_MIN_INVOCATIONS &&
                maxStorageBuffersPerShaderStage >= PORTABLE_MIN_STORAGE_BUFFERS

        fun supportsBand(
            width: Int,
            bandRows: Int,
            paramBytes: Long,
        ): Boolean {
            val rawBytes = width.toLong() * (bandRows + 20L) * 2L
            val configBytes = paramBytes
            val outputBytes = width.toLong() * bandRows * 4L
            val largest = listOf(rawBytes, configBytes, outputBytes).max()
            return largest <= maxStorageBufferBindingSize
        }
    }

    data class AdapterIdentity(
        val vendor: String,
        val architecture: String,
        val device: String,
        val description: String,
        val vendorId: Int = 0,
        val deviceId: Int = 0,
        val backendType: Int = 0,
    ) {
        val complete: Boolean
            get() = vendor.isNotBlank() && (device.isNotBlank() || description.isNotBlank())
    }

    data class Identity(
        val driverVersion: String,
        val osBuildFingerprint: String,
        val appVersionCode: Long,
        val gpuRuntimeVersion: String,
    )

    fun adapterFingerprint(adapter: AdapterIdentity): String =
        sha256(
            listOf(
                adapter.vendor.trim(),
                adapter.architecture.trim(),
                adapter.device.trim(),
                adapter.description.trim(),
                adapter.vendorId.toString(),
                adapter.deviceId.toString(),
                adapter.backendType.toString(),
            ).joinToString("|"),
        )

    fun cacheKey(
        adapter: AdapterIdentity,
        identity: Identity,
        shaderHash: String,
    ): String? {
        if (!adapter.complete) return null
        if (identity.driverVersion.isBlank() ||
            identity.osBuildFingerprint.isBlank() ||
            identity.gpuRuntimeVersion.isBlank() ||
            identity.appVersionCode <= 0L ||
            shaderHash.isBlank()
        ) {
            return null
        }
        return sha256(
            listOf(
                adapterFingerprint(adapter),
                identity.driverVersion.trim(),
                identity.osBuildFingerprint.trim(),
                identity.appVersionCode.toString(),
                identity.gpuRuntimeVersion.trim(),
                shaderHash.trim(),
            ).joinToString("\n"),
        )
    }

    fun shaderHash(sources: List<String>): String = sha256(sources.joinToString("\n"))

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
