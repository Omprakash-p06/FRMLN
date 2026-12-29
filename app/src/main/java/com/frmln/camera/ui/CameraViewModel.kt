package com.frmln.camera.ui

import android.app.Application
import android.hardware.camera2.CameraManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.frmln.camera.camera.CameraCapabilityProbe
import com.frmln.camera.camera.CameraProbeResult
import com.frmln.camera.gpu.BandedDevelopEngine
import com.frmln.camera.gpu.GpuSelfTest
import com.frmln.camera.gpu.GpuState
import com.frmln.camera.gpu.WebGpuDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds [CameraUiState] and owns the Milestone 0 [WebGpuDispatcher] and [GpuSelfTest] gate.
 */
class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val webGpuDispatcher = WebGpuDispatcher()
    internal var engine: BandedDevelopEngine? = null
    private val gpuSelfTest =
        GpuSelfTest(webGpuDispatcher.dispatcher) {
            checkNotNull(engine).verify()
            GpuSelfTest.BackendProbeOutcome.Passed("RAW shader verified")
        }

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    init {
        runGpuSelfTest()
    }

    fun onPermissionResult(
        granted: Boolean,
        permanentlyDenied: Boolean,
    ) {
        _uiState.update { state ->
            state.copy(
                permissionState =
                    if (granted) {
                        PermissionState.Granted
                    } else {
                        PermissionState.Denied(permanentlyDenied = permanentlyDenied)
                    },
            )
        }
    }

    fun probeCameraCapabilities(cameraManager: CameraManager) {
        when (val result = CameraCapabilityProbe.probe(cameraManager)) {
            is CameraProbeResult.Ready -> {
                _uiState.update { state ->
                    state.copy(
                        capabilities = result.capabilities,
                        rawUnsupportedMessage = null,
                    )
                }
            }
            is CameraProbeResult.RawUnsupported -> {
                val message =
                    result.diagnostics.firstOrNull()?.message
                        ?: "RAW capture is not supported on this device"
                _uiState.update { state ->
                    state.copy(capabilities = null, rawUnsupportedMessage = message)
                }
            }
            is CameraProbeResult.ProbeError -> {
                _uiState.update { state ->
                    state.copy(capabilities = null, rawUnsupportedMessage = result.message)
                }
            }
        }
    }

    private fun runGpuSelfTest() {
        _uiState.update { it.copy(gpuState = GpuState.Testing) }
        viewModelScope.launch(webGpuDispatcher.dispatcher) {
            val initStart = System.nanoTime()
            engine =
                runCatching { BandedDevelopEngine(getApplication<Application>()) }.getOrElse { problem ->
                    android.util.Log.e("FRMLN", "GPU startup failed", problem)
                    _uiState.update { it.copy(gpuState = GpuState.Unavailable("GPU startup failed")) }
                    return@launch
                }
            android.util.Log.i("FRMLN", "GPU initialization ns=" + (System.nanoTime() - initStart))
            val result = gpuSelfTest.run()
            android.util.Log.i("FRMLN", result.toString())
            _uiState.update { it.copy(gpuState = result.gpuState) }
        }
    }

    fun toggleCaptureFormat() {
        _uiState.update(CameraUiReducer::toggleCaptureFormat)
    }

    fun cycleMode() {
        _uiState.update(CameraUiReducer::cycleMode)
    }

    fun cycleLook() {
        _uiState.update(CameraUiReducer::cycleLook)
    }

    fun stepRatio(delta: Int = 1) {
        _uiState.update { CameraUiReducer.stepRatio(it, delta) }
    }

    fun toggleGrid() {
        _uiState.update(CameraUiReducer::toggleGrid)
    }

    fun onShutterPressed() {
        _uiState.update(CameraUiReducer::onShutterPressed)
    }

    override fun onCleared() {
        super.onCleared()
        CoroutineScope(webGpuDispatcher.dispatcher).launch {
            engine?.close()
            webGpuDispatcher.close()
        }
    }
}
