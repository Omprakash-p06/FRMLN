package com.frmln.camera.gpu

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build


/** Android implementation of the GPU manager environment seam. */
@Suppress("MagicNumber")
class AndroidGpuEnvironment(private val context: Context) : GpuEnvironment {
    private val shaderHash by lazy {
        val names = listOf("develop", "tone", "grade", "spatial", "tiled", "portable")
        val sources =
            names.map { name ->
                context.assets.open("shaders/$name.wgsl").bufferedReader().use { it.readText() }
            }
        GpuCapabilityProfiler.shaderHash(sources)
    }

    override fun memorySnapshot(): MemoryBudgetPlanner.MemorySnapshot {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        return MemoryBudgetPlanner.MemorySnapshot(info.availMem, info.lowMemory)
    }

    override fun identity(): GpuCapabilityProfiler.Identity =
        GpuCapabilityProfiler.Identity(
            driverVersion = Build.HARDWARE + " " + System.getProperty("os.version").orEmpty(),
            osBuildFingerprint = Build.FINGERPRINT,
            appVersionCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode,
            gpuRuntimeVersion = "androidx.webgpu:1.0.0-alpha06",
        )

    override fun shaderHash(): String = shaderHash

    override fun createGpuBackend(
        portable: Boolean,
        onDeviceLost: (String) -> Unit,
    ): RenderBackend = BandedDevelopEngine(context, portable, onDeviceLost)

    override fun createCpuBackend(): RenderBackend = CpuDevelopBackend()
}

/** SharedPreferences-backed storage for renderer verdicts. */
class SharedPreferencesStorage(private val preferences: SharedPreferences) : RendererCompatibilityStore.Storage {
    override fun get(key: String): String? = preferences.getString(key, null)

    override fun put(
        key: String,
        value: String?,
    ) {
        if (value == null) {
            preferences.edit().remove(key).apply()
        } else {
            preferences.edit().putString(key, value).apply()
        }
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }

    override fun keys(): Set<String> = preferences.all.keys.toSet()
}
