package com.frmln.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.frmln.camera.ui.CameraViewModel
import com.frmln.camera.ui.HudActions
import com.frmln.camera.ui.PermissionState
import com.frmln.camera.ui.PlaceholderHudScreen
import com.frmln.camera.ui.theme.FrmlnTheme

class MainActivity : ComponentActivity() {
    private val viewModel: CameraViewModel by viewModels()
    private val pressedKeys = HashSet<Int>()

    private val permissions =
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            arrayOf(Manifest.permission.CAMERA)
        }
    private val cameraPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result ->
            val granted = permissions.all { result[it] == true }
            val permanentlyDenied = permissions.any { result[it] == false && !shouldShowRequestPermissionRationale(it) }
            viewModel.onPermissionResult(granted = granted, permanentlyDenied = permanentlyDenied)
            if (granted) {
                runCapabilityProbe()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        checkAndSyncCameraPermission(requestIfMissing = true)

        setContent {
            FrmlnTheme {
                val state by viewModel.uiState.collectAsState()
                PlaceholderHudScreen(
                    state = state,
                    actions =
                        HudActions(
                            vm = viewModel,
                            onRequestPermission = { cameraPermissionLauncher.launch(permissions) },
                            onOpenSettings = ::openAppSettings,
                            onDismissPermission = ::finish,
                            onCycleLook = viewModel::cycleLook,
                            onStepRatio = { viewModel.stepRatio(1) },
                            onToggleCaptureFormat = viewModel::toggleCaptureFormat,
                            onCycleMode = viewModel::cycleMode,
                            onToggleGrid = viewModel::toggleGrid,
                            onShutterPressed = viewModel::onShutterPressed,
                        ),
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.resumed = true
        hideSystemBars()
        checkAndSyncCameraPermission(requestIfMissing = false)
    }

    override fun onPause() {
        viewModel.resumed = false
        viewModel.detach()
        super.onPause()
        pressedKeys.clear()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == STILL_IMAGE_CAMERA_ACTION) {
            hideSystemBars()
        }
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean {
        val isHandled =
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_CAMERA,
                -> {
                    if (event?.repeatCount == 0 && pressedKeys.add(keyCode)) {
                        viewModel.onShutterPressed()
                    }
                    true
                }
                KeyEvent.KEYCODE_ZOOM_IN -> {
                    if (event?.repeatCount == 0 && pressedKeys.add(keyCode)) {
                        viewModel.stepRatio(1)
                    }
                    true
                }
                KeyEvent.KEYCODE_ZOOM_OUT -> {
                    if (event?.repeatCount == 0 && pressedKeys.add(keyCode)) {
                        viewModel.stepRatio(-1)
                    }
                    true
                }
                else -> false
            }
        return if (isHandled) true else super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_CAMERA,
            KeyEvent.KEYCODE_ZOOM_IN,
            KeyEvent.KEYCODE_ZOOM_OUT,
            -> {
                pressedKeys.remove(keyCode)
                true
            }
            else -> super.onKeyUp(keyCode, event)
        }
    }

    private fun checkAndSyncCameraPermission(requestIfMissing: Boolean) {
        val granted =
            permissions.all {
                ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
            }
        if (granted) {
            viewModel.onPermissionResult(granted = true, permanentlyDenied = false)
            runCapabilityProbe()
        } else if (requestIfMissing) {
            cameraPermissionLauncher.launch(permissions)
        } else if (viewModel.uiState.value.permissionState !is PermissionState.Denied) {
            viewModel.onPermissionResult(granted = false, permanentlyDenied = false)
        }
    }

    private fun runCapabilityProbe() {
        val cameraManager = getSystemService(CameraManager::class.java) ?: return
        viewModel.probeCameraCapabilities(cameraManager)
    }

    private fun openAppSettings() {
        val intent =
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
        startActivity(intent)
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private companion object {
        const val STILL_IMAGE_CAMERA_ACTION = "android.media.action.STILL_IMAGE_CAMERA"
    }
}
