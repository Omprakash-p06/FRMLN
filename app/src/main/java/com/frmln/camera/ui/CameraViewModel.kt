package com.frmln.camera.ui

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.viewModelScope
import com.frmln.camera.audio.MechanicalAudioEngine
import com.frmln.camera.audio.MechanicalCue
import com.frmln.camera.camera.CameraCapabilityProbe
import com.frmln.camera.camera.CameraProbeResult
import com.frmln.camera.camera.CameraSessionController
import com.frmln.camera.camera.CaptureStore
import com.frmln.camera.gpu.AndroidGpuEnvironment
import com.frmln.camera.gpu.EvictionScheduler
import com.frmln.camera.gpu.GpuExecutor
import com.frmln.camera.gpu.GpuResourceManager
import com.frmln.camera.gpu.GpuState
import com.frmln.camera.gpu.RendererCompatibilityStore
import com.frmln.camera.gpu.SharedPreferencesStorage
import com.frmln.camera.gpu.TRIM_COMPLETE_LEVEL
import com.frmln.camera.gpu.WebGpuDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val AUTO_METER_UI_INTERVAL_MS = 400L

/**
 * Holds [CameraUiState] and owns the [WebGpuDispatcher] and [GpuSelfTest] gate.
 */
@Suppress("TooManyFunctions")
class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val webGpuDispatcher = WebGpuDispatcher()
    private val audioEngine = MechanicalAudioEngine(application)
    private val compatibilityStore =
        RendererCompatibilityStore(
            SharedPreferencesStorage(application.getSharedPreferences("renderer", 0)),
        )
    private val gpuManager =
        GpuResourceManager(
            environment = AndroidGpuEnvironment(application),
            store = compatibilityStore,
            executor = GpuExecutor { webGpuDispatcher.execute(it) },
            scheduler =
                EvictionScheduler { delayMs, block ->
                    val future = webGpuDispatcher.schedule(delayMs, block)
                    val cancel: () -> Unit = { future.cancel(false) }
                    cancel
                },
            onState = ::reportGpuState,
            log = { android.util.Log.i("FRMLN", it) },
        )
    internal val development =
        com.frmln.camera.gpu.DevelopmentOrchestrator(application, gpuManager, webGpuDispatcher.dispatcher)
    private val lifecycleObserver =
        LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> gpuManager.onForeground()
                Lifecycle.Event.ON_STOP -> gpuManager.onBackground()
                else -> Unit
            }
        }
    private val componentCallbacks =
        object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                gpuManager.onTrimMemory(level)
            }

            override fun onLowMemory() {
                gpuManager.onTrimMemory(TRIM_COMPLETE_LEVEL)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }

    var bins by mutableStateOf(IntArray(256))

    var stopLabel by mutableStateOf("")

    private var lastMeterUiMs = 0L

    fun updateMeter() {
        stopLabel = controller?.currentStop?.let { "f/$it" + if (controller?.clipped == true)" !" else "" }.orEmpty()
        val (time, iso) = controller?.reading ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastMeterUiMs < AUTO_METER_UI_INTERVAL_MS) return
        lastMeterUiMs = now
        _uiState.update { s ->
            when (s.mode) {
                CameraMode.P -> {
                    val caps = s.capabilities
                    val shutters = ExposureLadders.availableShutters(caps?.exposureTimeRangeNs)
                    val isos = ExposureLadders.availableIsos(caps?.sensitivityRange)
                    val snappedShutter = shutters[ExposureLadders.closestShutterIndex(shutters, time)]
                    val snappedIso = isos[ExposureLadders.closestIsoIndex(isos, iso)]
                    if (snappedShutter == s.shutter && snappedIso == s.sensitivity) {
                        s
                    } else {
                        s.copy(
                            shutter = snappedShutter,
                            sensitivity = snappedIso,
                            shutterDisplay = shutterText(snappedShutter),
                            isoDisplay = snappedIso.toString(),
                        )
                    }
                }
                CameraMode.S -> {
                    val isos = ExposureLadders.availableIsos(s.capabilities?.sensitivityRange)
                    val snappedIso = isos[ExposureLadders.closestIsoIndex(isos, iso)]
                    if (snappedIso == s.sensitivity) {
                        s
                    } else {
                        s.copy(
                            sensitivity = snappedIso,
                            isoDisplay = snappedIso.toString(),
                        )
                    }
                }
                CameraMode.M -> s
            }
        }
    }

    var resumed by mutableStateOf(false)
    private val prefs = application.getSharedPreferences("capture", 0)
    private val locationSettings = com.frmln.camera.location.LocationSettings(prefs)
    private val _uiState =
        MutableStateFlow(
            CameraUiState(
                deck =
                    runCatching {
                        prefs.getString("deck", "")!!.split(",").map {
                            Tool.valueOf(it)
                        }.also { require(it.size == 2 && it.distinct().size == 2) }
                    }.getOrDefault(listOf(Tool.WB, Tool.GRID)),
                noiseReduction =
                    com.frmln.camera.gpu.NoiseReduction.entries
                        .getOrNull(prefs.getInt("noiseReduction", 1)) ?: com.frmln.camera.gpu.NoiseReduction.LOW,
                geo = locationSettings.enabled,
                gridEnabled = prefs.getBoolean("grid", false),
                assists =
                    Tool.entries
                        .filter { it.name in prefs.getStringSet("assists", emptySet()).orEmpty() }.toSet(),
                ratio =
                    runCatching {
                        val saved =
                            FramelineRatio.valueOf(
                                prefs.getString("ratio", FramelineRatio.THREE_TWO.name) ?: "",
                            )
                        if (saved in FramelineRatio.curtainOrder()) saved else FramelineRatio.THREE_TWO
                    }.getOrDefault(FramelineRatio.THREE_TWO),
                captureFormat =
                    runCatching {
                        CaptureFormat.valueOf(prefs.getString("format", CaptureFormat.RAW_JPG.name) ?: "")
                    }.getOrDefault(CaptureFormat.RAW_JPG),
                look =
                    runCatching {
                        LookId.valueOf(prefs.getString("look", LookId.NEUT.name) ?: "")
                    }.getOrDefault(LookId.NEUT),
                volumeUpFunction =
                    runCatching {
                        VolumeUpFunction.valueOf(prefs.getString("vol_up", VolumeUpFunction.SHUTTER.name) ?: "")
                    }.getOrDefault(VolumeUpFunction.SHUTTER),
                accentTheme =
                    runCatching {
                        UiAccentTheme.valueOf(prefs.getString("accent", UiAccentTheme.ORANGE.name) ?: "")
                    }.getOrDefault(UiAccentTheme.ORANGE),
                copyrightLabel =
                    prefs.getString("copyright", null)
                        ?: android.os.Build.MODEL.uppercase(java.util.Locale.US),
            ),
        )
    private var controller: CameraSessionController? = null
    private var activeTexture: SurfaceTexture? = null
    private val multiFrame =
        com.frmln.camera.camera.MultiFrameOrchestrator(
            scope = viewModelScope,
            currentState = { _uiState.value },
            updateState = { block -> _uiState.update(block) },
            applyCameraState = { s -> controller?.update(s) },
            fireCapture = ::fireSingleCapture,
        )
    private val store = CaptureStore(application, webGpuDispatcher.dispatcher)
    private val io = CoroutineScope(Dispatchers.IO)

    fun clearNotice() {
        _uiState.update { state ->
            val transient =
                state.notice.endsWith("saved") ||
                    state.notice.startsWith("Switch MODE") ||
                    state.notice.startsWith("LENS ")
            if (transient) state.copy(notice = "") else state
        }
    }

    fun signalModeLocked(control: String) {
        val hint =
            when {
                control == "ISO" && _uiState.value.mode == CameraMode.S -> "Switch MODE to M for ISO"
                else -> "Switch MODE from AUTO to adjust $control"
            }
        _uiState.update {
            it.copy(
                modeHintPulseId = it.modeHintPulseId + 1,
                notice = hint,
            )
        }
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

    private val location = com.frmln.camera.location.LocationTracker(application)
    private var foreground = false

    fun locationLifecycle(started: Boolean) {
        foreground = started
        _uiState.update { it.copy(precisePermission = location.permitted()) }
        location.refresh(started && _uiState.value.geo)
    }

    fun setNoiseReduction(index: Int) {
        val level = com.frmln.camera.gpu.NoiseReduction.entries[index]
        prefs.edit { putInt("noiseReduction", index) }
        _uiState.update { it.copy(noiseReduction = level) }
    }

    fun geo(enabled: Boolean) {
        locationSettings.enabled = enabled
        _uiState.update { it.copy(geo = enabled) }
        locationLifecycle(foreground)
    }

    fun attach(texture: SurfaceTexture) {
        activeTexture = texture
        detach(keepTexture = true)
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
                    it.copy(
                        c2paStatus = store.status, notice = message, busy = busy,
                        rollCount = it.rollCount + if (saved) 1 else 0,
                    )
                }
            }.also { it.start(texture) }
    }

    fun detach(keepTexture: Boolean = false) {
        multiFrame.cancelAll()
        if (!keepTexture) activeTexture = null
        controller?.close()
        controller = null
        _uiState.update { it.copy(busy = false) }
    }

    fun cycleLens() {
        val state = _uiState.value
        if (state.busy || state.lenses.size <= 1) return
        val currentIdx = state.lenses.indexOfFirst { it.cameraId == state.capabilities?.cameraId }.coerceAtLeast(0)
        val nextLens = state.lenses[(currentIdx + 1) % state.lenses.size]
        selectLens(nextLens)
    }

    fun selectLens(lens: com.frmln.camera.camera.CameraCapabilities) {
        val state = _uiState.value
        if (state.busy || state.capabilities?.cameraId == lens.cameraId) return
        prefs.edit { putString("lens_id", lens.cameraId) }
        _uiState.update {
            it.copy(
                capabilities = lens,
                busy = true,
                focus = -1f,
                focusDisplay = "AUTO",
                evIndex = 0,
                evDisplay = "0",
                stop = 0,
                autoStop = true,
                notice = "LENS ${lens.focalLengthLabel.uppercase()}",
            )
        }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
        val texture = activeTexture
        val previous = controller
        controller = null
        if (previous != null && texture != null) {
            previous.closeAsync {
                if (activeTexture === texture) {
                    attach(texture)
                } else {
                    _uiState.update { it.copy(busy = false) }
                }
            }
        } else {
            previous?.close()
            if (texture != null) {
                attach(texture)
            } else {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun focus(
        u: Float,
        v: Float,
    ) {
        controller?.focus(u, v)
    }

    fun panel(name: String = "") {
        _uiState.update { it.copy(panel = name) }
    }

    fun applyTools(next: CameraUiState) {
        prefs.edit {
            putString("deck", next.deck.joinToString(","))
            putStringSet("assists", next.assists.map { it.name }.toSet())
            putBoolean("grid", next.gridEnabled)
            putString("ratio", next.ratio.name)
            putString("look", next.look.name)
        }
        controls(next.copy(panel = ""), true)
        playCue(MechanicalCue.MODULE_CLICK)
    }

    fun controls(
        input: CameraUiState,
        preserve: Boolean = false,
    ) {
        val value = if (preserve)input else input.copy(recipe = null, fixedIso = null)
        _uiState.value = value
        controller?.update(value)
    }

    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val cubes = CubeStore(application.filesDir)
    var lutTitles by mutableStateOf(emptyMap<String, String>())
    var lutMessage by mutableStateOf("")
    private var loading = false

    fun changeCube(action: CubeStore.() -> String) {
        if (loading)return
        loading = true
        viewModelScope.launch {
            try {
                val (id, cube) =
                    withContext(Dispatchers.IO) {
                        val id = cubes.action()
                        id to if (id.isEmpty())null else cubes.read(id)
                    }
                prefs.edit { putString("cube", id) }
                _uiState.update { it.copy(lutId = id, cube = cube) }
                lutMessage = cube?.let { it.title + " / " + it.n }.orEmpty()
            } catch (e: java.io.IOException) {
                lutMessage = e.message ?: "File unavailable"
            } catch (e: org.json.JSONException) {
                lutMessage = "Invalid metadata: " + e.message
            } catch (e: SecurityException) {
                lutMessage = "Access denied: " + e.message
            } catch (e: IllegalArgumentException) {
                lutMessage = e.message ?: "Invalid table"
            } catch (e: IllegalStateException) {
                lutMessage = e.message ?: "Cannot read LUT"
            } finally {
                lutTitles =
                    withContext(Dispatchers.IO) {
                        cubes.ids().associateWith { runCatching { cubes.title(it) }.getOrDefault("Invalid LUT") }
                    }
                loading = false
            }
        }
    }

    fun mix(value: Int) {
        prefs.edit { putInt("mix", value) }
        _uiState.update { it.copy(mix = value) }
    }

    init {
        _uiState.update { it.copy(mix = prefs.getInt("mix", it.mix)) }
        changeCube { prefs.getString("cube", "").orEmpty() }
        startGpu()
        ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
        application.registerComponentCallbacks(componentCallbacks)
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
                val savedLensId = prefs.getString("lens_id", null)
                val chosen =
                    result.availableLenses.firstOrNull { it.cameraId == savedLensId }
                        ?: result.capabilities
                android.util.Log.i(
                    "FRMLN",
                    "Lenses discovered: " +
                        result.availableLenses.joinToString { "${it.focalLengthLabel}(id=${it.cameraId})" },
                )
                _uiState.update { state ->
                    state.copy(
                        capabilities = chosen,
                        lenses = result.availableLenses,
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

    private fun reportGpuState(state: GpuState) {
        val next =
            if (state is GpuState.Unavailable) {
                state.copy(reason = state.reason.take(MAX_GPU_ERROR_LENGTH))
            } else {
                state
            }
        android.util.Log.i("FRMLN", next.toString())
        _uiState.update { it.copy(gpuState = next) }
    }

    private fun startGpu() {
        _uiState.update { it.copy(gpuState = GpuState.Testing) }
        viewModelScope.launch(webGpuDispatcher.dispatcher) {
            gpuManager.start()
        }
    }

    fun retestGpu() {
        _uiState.update { it.copy(gpuState = GpuState.Testing) }
        viewModelScope.launch(webGpuDispatcher.dispatcher) {
            gpuManager.retest()
        }
    }

    fun playCue(
        cue: MechanicalCue,
        boundary: Boolean = false,
    ) {
        audioEngine.play(cue, boundary)
    }

    fun toggleCaptureFormat() {
        _uiState.update(CameraUiReducer::toggleCaptureFormat)
        prefs.edit { putString("format", _uiState.value.captureFormat.name) }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun setCaptureFormat(format: CaptureFormat) {
        if (_uiState.value.captureFormat == format) return
        _uiState.update { CameraUiReducer.setCaptureFormat(it, format) }
        prefs.edit { putString("format", format.name) }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun cycleMode() {
        if (_uiState.value.capabilities?.supportsManualSensor == true) {
            val current = _uiState.value
            val next = CameraUiReducer.cycleMode(current)
            val cleaned =
                if (next.mode == CameraMode.P) {
                    next.copy(focus = -1f, focusDisplay = "AUTO")
                } else {
                    next
                }
            controls(cleaned)
            audioEngine.play(MechanicalCue.MODULE_CLICK)
        }
    }

    fun toggleFocusMode() {
        val state = _uiState.value
        if (!state.isFocusEditable) {
            signalModeLocked("FOCUS")
            return
        }
        val limit = state.capabilities?.minFocusDistanceDiopters?.takeIf { it > 0f } ?: return
        val next =
            if (state.focus < 0f) {
                val mid = (limit * MANUAL_FOCUS_SEED_FRACTION).coerceIn(MIN_FOCUS_SEED_DIOPTERS, limit)
                state.copy(
                    focus = mid,
                    focusDisplay = formatFocusMeters(mid),
                )
            } else {
                state.copy(focus = -1f, focusDisplay = "AUTO")
            }
        controls(next)
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun cycleLook() {
        _uiState.update(CameraUiReducer::cycleLook)
        prefs.edit { putString("look", _uiState.value.look.name) }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun setLook(look: LookId) {
        if (_uiState.value.look == look) return
        _uiState.update { CameraUiReducer.setLook(it, look) }
        prefs.edit { putString("look", look.name) }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun stepRatio(delta: Int = 1) {
        _uiState.update { CameraUiReducer.stepRatio(it, delta) }
        val ratio = _uiState.value.ratio
        prefs.edit { putString("ratio", ratio.name) }
        audioEngine.playRatio(ratio)
    }

    fun setRatio(ratio: FramelineRatio) {
        if (_uiState.value.ratio == ratio) return
        _uiState.update { CameraUiReducer.setRatio(it, ratio) }
        prefs.edit { putString("ratio", ratio.name) }
        audioEngine.playRatio(ratio)
    }

    fun setSettingsOpen(open: Boolean) {
        if (_uiState.value.settingsOpen == open) return
        _uiState.update { CameraUiReducer.setSettingsOpen(it, open) }
        audioEngine.play(MechanicalCue.DRAWER_LATCH)
    }

    fun setVolumeUpFunction(function: VolumeUpFunction) {
        if (_uiState.value.volumeUpFunction == function) return
        _uiState.update { CameraUiReducer.setVolumeUpFunction(it, function) }
        prefs.edit { putString("vol_up", function.name) }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun setAccentTheme(theme: UiAccentTheme) {
        if (_uiState.value.accentTheme == theme) return
        _uiState.update { CameraUiReducer.setAccentTheme(it, theme) }
        prefs.edit { putString("accent", theme.name) }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun setCopyrightLabel(label: String) {
        val clean = label.trim().take(MAX_COPYRIGHT_LENGTH)
        _uiState.update { it.copy(copyrightLabel = clean) }
        prefs.edit { putString("copyright", clean) }
    }

    fun toggleGrid() {
        applyTools(CameraUiReducer.toggleGrid(_uiState.value).copy(recipe = null))
    }

    fun onVolumeUpPressed() {
        when (_uiState.value.volumeUpFunction) {
            VolumeUpFunction.SHUTTER -> onShutterPressed()
            VolumeUpFunction.MODE -> cycleMode()
            VolumeUpFunction.FOCUS -> toggleFocusMode()
            VolumeUpFunction.RATIO -> stepRatio(1)
            VolumeUpFunction.LOOK -> cycleLook()
        }
    }

    fun toggleAeb() {
        val next = !_uiState.value.aebEnabled
        if (next) multiFrame.stopIntervalometer()
        _uiState.update {
            it.copy(
                aebEnabled = next,
                notice = if (next) "AEB -1 / 0 / +1 EV ON" else "AEB OFF",
                panel = "",
            )
        }
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun configureIntervalometer(
        intervalSeconds: Int,
        totalShots: Int,
    ) {
        val clean =
            com.frmln.camera.camera.IntervalometerController.Config(intervalSeconds, totalShots).clamped()
        _uiState.update {
            it.copy(intervalSeconds = clean.intervalSeconds, intervalShots = clean.totalShots)
        }
    }

    fun startIntervalometer() {
        val s = _uiState.value
        multiFrame.startOrStopIntervalometer(s.intervalSeconds, s.intervalShots)
        audioEngine.play(MechanicalCue.MODULE_CLICK)
    }

    fun onShutterPressed() {
        when {
            _uiState.value.intervalRunning -> {
                multiFrame.stopIntervalometer()
                _uiState.update { it.copy(notice = "Interval stopped") }
            }
            _uiState.value.aebEnabled -> multiFrame.runAebBracket()
            else -> fireSingleCapture()
        }
    }

    private fun fireSingleCapture(
        overrideState: CameraUiState? = null,
        baseTimestamp: String? = null,
        aebOffset: Int? = null,
    ) {
        val camera = controller ?: return
        val state = overrideState ?: _uiState.value
        if (state.isShutterEnabled) {
            audioEngine.play(MechanicalCue.SHUTTER)
            _uiState.update {
                it.copy(
                    busy = true,
                    notice = aebOffset?.let { off -> "AEB ${if (off > 0) "+$off" else "$off"} EV" } ?: "Capturing",
                    captureProgress = 0.15f,
                    processingProgress = 0f,
                    capturePulseId = it.capturePulseId + 1,
                )
            }
            camera.shoot(state.copy(gps = location.fresh()), gpuManager, baseTimestamp, aebOffset)
        }
    }

    override fun onCleared() {
        detach()
        audioEngine.close()
        ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycleObserver)
        getApplication<Application>().unregisterComponentCallbacks(componentCallbacks)
        super.onCleared()
        webGpuDispatcher.execute {
            gpuManager.close()
            webGpuDispatcher.close()
        }
    }

    private companion object {
        const val MANUAL_FOCUS_SEED_FRACTION = 0.25f
        const val MIN_FOCUS_SEED_DIOPTERS = 0.2f
        const val MAX_COPYRIGHT_LENGTH = 48
        const val MAX_GPU_ERROR_LENGTH = 48
    }
}
