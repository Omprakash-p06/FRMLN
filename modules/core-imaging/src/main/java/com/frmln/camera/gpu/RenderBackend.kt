@file:Suppress("LongParameterList")

package com.frmln.camera.gpu

import com.frmln.camera.camera.Crop
import java.io.File

/**
 * Renderer boundary used by [GpuResourceManager]. GPU implementations expose adapter
 * identity and limit pre-filters; only a passing [verify] enables rendering.
 */
interface RenderBackend : AutoCloseable {
    val portable: Boolean
    val capabilities: GpuCapabilityProfiler.Capabilities
    val adapter: GpuCapabilityProfiler.AdapterIdentity
    val deviceLost: Boolean

    fun verify()

    fun render(
        file: File,
        dimensions: Pair<Int, Int>,
        crop: Crop,
        params: FloatArray,
        target: File,
        bandRows: Int,
        onBandProgress: (Float) -> Unit = {},
    )

    fun trim() {}

    override fun close()
}
