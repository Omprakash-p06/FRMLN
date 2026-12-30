package com.frmln.camera.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.update.Release
import com.frmln.camera.update.UpdateClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException

internal data class UpdateState(
    val message: String = "Check for a newer version of FRMLN",
    val action: String = "CHECK FOR UPDATES",
    val release: Release? = null,
    val apk: File? = null,
)

internal class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val client = UpdateClient(application)
    val state = MutableStateFlow(UpdateState())

    fun runUpdate(io: CoroutineDispatcher = Dispatchers.IO) {
        val previous = state.value
        if (previous.action.isEmpty()) return
        val release = previous.release
        state.value = UpdateState(if (release == null) "Checking releases…" else "Downloading…", "")
        viewModelScope.launch {
            state.value =
                try {
                    if (release == null) {
                        val next = withContext(io) { client.check() }
                        if (next == null) {
                            UpdateState("You’re up to date")
                        } else {
                            val size = next.bytes / BYTES_PER_MB
                            UpdateState("v${next.version} available · $size MB", "DOWNLOAD APK", next)
                        }
                    } else {
                        val file =
                            withContext(io) {
                                client.download(release) { state.value = UpdateState("Downloading $it%", "") }
                            }
                        UpdateState("Verified v${release.version}", "INSTALL UPDATE", release, file)
                    }
                } catch (_: IOException) {
                    UpdateState("Update unavailable. Check your connection and storage.", "RETRY")
                } catch (_: JSONException) {
                    UpdateState("Release information is incomplete.", "RETRY")
                } catch (_: IllegalArgumentException) {
                    UpdateState("Couldn’t verify the update. Nothing installed.", "RETRY")
                } catch (_: SecurityException) {
                    UpdateState("Android blocked this update.", "RETRY")
                }
        }
    }

    fun reset() {
        state.value = UpdateState()
    }

    fun install(context: Context) {
        val apk = state.value.apk ?: return
        if (!apk.exists()) {
            state.value = UpdateState("Download expired. Check again.")
            return
        }
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                state.value = state.value.copy(message = "Allow installs from FRMLN, then tap Install again.")
                val uri = "package:${context.packageName}".toUri()
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri))
            } else {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
                context.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
        } catch (_: ActivityNotFoundException) {
            state.value = UpdateState("Android installer unavailable.")
        } catch (_: SecurityException) {
            state.value = UpdateState("Android blocked installation.")
        }
    }

    private companion object {
        const val BYTES_PER_MB = 1_000_000
    }
}

@Composable
internal fun UpdateRow(
    accent: Color,
    vm: UpdateViewModel = viewModel(),
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text("APP UPDATES", style = FrmlnTextStyles.MicroLabel, color = FrmlnColors.TextSecondary)
        Text(state.message, style = FrmlnTextStyles.Telemetry, color = FrmlnColors.TextPrimary)
        if (state.action.isNotEmpty()) {
            Row {
                TextButton(onClick = {
                    when {
                        state.apk != null -> vm.install(context)
                        else -> vm.runUpdate()
                    }
                }) { Text(state.action, color = accent) }
                if (state.release != null) {
                    TextButton(onClick = vm::reset) { Text("DISMISS", color = FrmlnColors.TextSecondary) }
                }
            }
        }
    }
}
