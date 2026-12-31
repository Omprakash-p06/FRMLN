@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.frmln.camera.gpu.DevelopmentOrchestrator
import com.frmln.camera.ui.theme.DeckKey
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnTextStyles
import com.frmln.camera.ui.theme.GridRow
import com.frmln.camera.ui.theme.instrumentCell
import com.frmln.imaging.BrandingConfig
import com.frmln.imaging.BrandingRenderer
import com.frmln.imaging.Caption
import com.frmln.imaging.Studio
import com.frmln.imaging.caption
import com.frmln.imaging.editable
import com.frmln.imaging.saveEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("CyclomaticComplexMethod")
@Composable
internal fun FrameStudio(
    uri: Uri,
    raw: Boolean,
    renderer: DevelopmentOrchestrator,
    accent: Color,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(BrandingConfig()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Loading preview...") }

    suspend fun source(edge: Int) =
        if (raw) {
            renderer.preview(
                uri,
                edge,
            )
        } else {
            ThumbnailCache.decodeHighQuality(context, uri, edge)
        }
    val original by produceState<Pair<Bitmap, Caption>?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { source(1080) to caption(context, uri, raw) }.getOrNull() }
        status = if (value == null)"Preview unavailable" else ""
    }
    val preview by produceState<Bitmap?>(null, original, style) {
        original?.let {
            value = withContext(Dispatchers.Default) { BrandingRenderer.render(context, it.first, style, it.second) }
        }
    }

    fun save(replace: Boolean) {
        if (busy || original == null)return
        busy = true
        val chosen = style
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val output = BrandingRenderer.render(context, source(0), chosen, checkNotNull(original).second)
                        context.saveEdit(
                            output,
                            uri,
                            replace,
                            "FRMLN " + com.frmln.camera.BuildConfig.VERSION_NAME,
                            true,
                        )
                    }.isSuccess
                }
            busy = false
            if (ok) {
                Toast.makeText(context, "JPEG saved", Toast.LENGTH_SHORT).show()
                close()
            } else {
                status = "Could not save. Try saving a copy."
            }
        }
    }
    Dialog(onDismissRequest = { if (!busy)close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = accent)) {
            Column(
                Modifier.fillMaxWidth().fillMaxHeight().background(FrmlnColors.DeepBlack)
                    .statusBarsPadding().navigationBarsPadding(),
            ) {
                val note =
                    when {
                        status.isNotBlank() -> status
                        style.showLocation && original?.second?.location.isNullOrEmpty() -> "No GPS coordinates"
                        else -> ""
                    }
                Box(Modifier.weight(1f).fillMaxWidth().instrumentCell(), contentAlignment = Alignment.Center) {
                    preview?.let { Image(it.asImageBitmap(), "Frame preview", Modifier.fillMaxSize()) }
                    Text(
                        "FRMLN // FRAME" + if (note.isEmpty()) "" else " // $note",
                        color = accent,
                        style = FrmlnTextStyles.MicroLabel,
                        modifier = Modifier.align(Alignment.TopStart).background(FrmlnColors.DeepBlack).padding(6.dp),
                    )
                }
                Studio(style) { style = it }
                GridRow {
                    DeckKey("Cancel", accent = accent) { if (!busy) close() }
                    DeckKey("JPG", enabled = false) {}
                    DeckKey("Override", enabled = !busy && context.editable(uri), accent = accent) { save(true) }
                    DeckKey(if (busy) "Saving" else "Save copy", active = true, enabled = !busy, accent = accent) {
                        save(false)
                    }
                }
            }
        }
    }
}
