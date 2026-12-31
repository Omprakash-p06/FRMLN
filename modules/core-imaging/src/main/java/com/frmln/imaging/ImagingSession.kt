package com.frmln.imaging
import android.content.Context
import com.frmln.camera.gpu.AndroidGpuEnvironment
import com.frmln.camera.gpu.DevelopmentOrchestrator
import com.frmln.camera.gpu.EvictionScheduler
import com.frmln.camera.gpu.GpuExecutor
import com.frmln.camera.gpu.GpuResourceManager
import com.frmln.camera.gpu.RendererCompatibilityStore
import com.frmln.camera.gpu.SharedPreferencesStorage
import com.frmln.camera.gpu.WebGpuDispatcher

class ImagingSession(context: Context) : AutoCloseable {
    val state =
        kotlinx.coroutines.flow.MutableStateFlow<com.frmln.camera.gpu.GpuState>(
            com.frmln.camera.gpu.GpuState.Unknown,
        )
    val thread = WebGpuDispatcher()
    val manager =
        GpuResourceManager(
            AndroidGpuEnvironment(context.applicationContext),
            RendererCompatibilityStore(SharedPreferencesStorage(context.getSharedPreferences("renderer", 0))),
            GpuExecutor { thread.execute(it) },
            EvictionScheduler { ms, block ->
                val future = thread.schedule(ms, block)
                val cancel: () -> Unit = { future.cancel(false) }
                cancel
            },
            onState = { state.value = it },
            log = { android.util.Log.i("FRMLN", it) },
        )
    val developer = DevelopmentOrchestrator(context.applicationContext, manager, thread.dispatcher)

    init {
        thread.execute { manager.start() }
    }

    override fun close() {
        thread.execute {
            manager.close()
            thread.close()
        }
    }
}
