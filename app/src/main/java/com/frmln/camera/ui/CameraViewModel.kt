package com.frmln.camera.ui

import android.app.Application
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.frmln.camera.camera.CameraCapabilityProbe
import com.frmln.camera.camera.CameraProbeResult
import com.frmln.camera.camera.CameraSessionController
import com.frmln.camera.camera.CaptureStore
import com.frmln.camera.gpu.BandedDevelopEngine
import com.frmln.camera.gpu.GpuSelfTest
import com.frmln.camera.gpu.GpuState
import com.frmln.camera.gpu.WebGpuDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds [CameraUiState] and owns the [WebGpuDispatcher] and [GpuSelfTest] gate.
 */
@Suppress("TooManyFunctions")
class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val webGpuDispatcher = WebGpuDispatcher()
    private var engine: BandedDevelopEngine? = null
    private val gpuSelfTest =
        GpuSelfTest(webGpuDispatcher.dispatcher) {
            checkNotNull(engine).verify()
            GpuSelfTest.BackendProbeOutcome.Passed("RAW shader verified")
        }

    var bins by mutableStateOf(IntArray(256))

    fun updateMeter() {
        val (time, iso) = controller?.reading ?: return
        _uiState.update { s ->
            when (s.mode) {
                CameraMode.P ->
                    s.copy(
                        shutter = time,
                        sensitivity = iso,
                        shutterDisplay = shutterText(time),
                        isoDisplay = iso.toString(),
                    )
                CameraMode.S -> s.copy(sensitivity = iso, isoDisplay = iso.toString())
                CameraMode.M -> s
            }
        }
    }

    var resumed by mutableStateOf(false)
    private val prefs = application.getSharedPreferences("capture", 0)
    private val _uiState =
        MutableStateFlow(
            CameraUiState(
                captureFormat = CaptureFormat.valueOf(checkNotNull(prefs.getString("format", "RAW_JPG"))),
                look = LookId.valueOf(checkNotNull(prefs.getString("look", "NEUT"))),
                copyrightLabel =
                    prefs.getString("copyright", null)
                        ?: android.os.Build.MODEL.uppercase(java.util.Locale.US),
            ),
        )
    private var controller: CameraSessionController? = null
    private val store = CaptureStore(application, webGpuDispatcher.dispatcher)
    private val io = CoroutineScope(Dispatchers.IO)

    fun clearNotice() {
        _uiState.update { if (it.notice.endsWith("saved")) it.copy(notice = "") else it }
    }

    fun previewDimensions(): Pair<Int, Int>? = controller?.currentPreviewSize()

    fun resetProgressIfComplete() {
        _uiState.update { state ->
            if (!state.busy && state.processingProgress >= 1f) {
                state.copy(captureProgress = 0f, processingProgress = 0f)
            } else {
                state
            }
        }
    }

    fun attach(texture: SurfaceTexture) {
        detach()
        val state = _uiState.value
        if (state.capabilities?.largestRawSize == null) return
        _uiState.update { it.copy(notice = "", captureProgress = 0f, processingProgress = 0f) }
        controller =
            CameraSessionController(
                context = getApplication<Application>(),
                initial = state,
                store = store,
                scope = io,
                onProgress = { cap, proc ->
                    _uiState.update {
                        it.copy(
                            captureProgress = cap.coerceIn(0f, 1f),
                            processingProgress = proc.coerceIn(0f, 1f),
                        )
                    }
                },
            ) { message, saved, busy ->
                android.util.Log.i("FRMLN", message)
                _uiState.update {
                    it.copy(notice = message, busy = busy, rollCount = it.rollCount + if (saved) 1 else 0)
                }
            }.also { it.start(texture) }
    }

    fun detach() {
        controller?.close()
        controller = null
        _uiState.update { it.copy(busy = false) }
    }

    fun focus(
        u: Float,
        v: Float,
    ) {
        controller?.focus(u, v)
    }

    fun controls(value: CameraUiState) {
        _uiState.value = value
        controller?.update(value)
    }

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
        prefs.edit { putString("format", _uiState.value.captureFormat.name) }
    }

    fun cycleMode() {
        if (_uiState.value.capabilities?.supportsManualSensor == true) {
            controls(
                CameraUiReducer.cycleMode(_uiState.value),
            )
        }
    }

    fun cycleLook() {
        _uiState.update(CameraUiReducer::cycleLook)
        prefs.edit { putString("look", _uiState.value.look.name) }
    }

    fun stepRatio(delta: Int = 1) {
        _uiState.update { CameraUiReducer.stepRatio(it, delta) }
    }

    fun toggleGrid() {
        _uiState.update(CameraUiReducer::toggleGrid)
    }

    fun onShutterPressed() {
        val camera = controller ?: return
        val state = _uiState.value
        if (state.isShutterEnabled) {
            _uiState.value =
                state.copy(
                    busy = true,
                    notice = "Capturing",
                    captureProgress = 0.15f,
                    processingProgress = 0f,
                    capturePulseId = state.capturePulseId + 1,
                )
            camera.shoot(state, engine)
        }
    }

    override fun onCleared() {
        detach()
        super.onCleared()
        CoroutineScope(webGpuDispatcher.dispatcher).launch {
            engine?.close()
            webGpuDispatcher.close()
        }
    }
}
