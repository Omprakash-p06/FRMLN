@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.frmln.imaging.R
import com.frmln.camera.camera.publishPhoto
import com.frmln.camera.gpu.DevelopmentOrchestrator
import com.frmln.camera.ui.theme.FrmlnColors
import com.frmln.camera.ui.theme.FrmlnTextStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal enum class FrameFinish(val label: String) {
    PAPER("WHITE FRAME"),
    BLACK("BLACK MARK"),
    WHITE("WHITE MARK"),
}

private fun frameStatus(
    failed: Boolean,
    picture: Bitmap?,
) = when {
    failed -> "Could not prepare the copy"
    picture == null -> "DEVELOPING..."
    else -> "FRMLN  //  JPEG COPY"
}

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
    var style by remember { mutableStateOf(FrameFinish.PAPER) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }

    suspend fun source(edge: Int) =
        if (raw) {
            renderer.preview(
                uri,
                edge,
            )
        } else {
            ThumbnailCache.decodeHighQuality(context, uri, edge)
        }
    val preview by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { source(960) }.getOrNull() }
        failure = value == null
    }
    Dialog(onDismissRequest = { if (!busy) close() }) {
        Column(Modifier.background(FrmlnColors.ModuleSurface).verticalScroll(rememberScrollState())) {
            val picture = preview
            if (picture != null) {
                val sample = remember(picture, style) { context.brand(picture, style) }
                Image(
                    sample.asImageBitmap(),
                    "Frame preview",
                    Modifier.fillMaxWidth().heightIn(max = 340.dp).padding(16.dp),
                )
            }
            Text(
                frameStatus(failure, picture),
                Modifier.padding(16.dp),
                color = accent,
                style = FrmlnTextStyles.MicroLabel,
            )
            FrameFinish.entries.forEach { option ->
                Choice(option.label, selected = style == option, accent = accent) { if (!busy) style = option }
            }
            Choice(if (busy) "SAVING..." else "SAVE COPY", trailing = "JPG") {
                if (!busy && picture != null) {
                    busy = true
                    scope.launch {
                        val saved =
                            withContext(Dispatchers.IO) {
                                runCatching { context.exportCopy(source(0), style) }.isSuccess
                            }
                        busy = false
                        failure = !saved
                        if (saved) {
                            Toast.makeText(context, "JPEG saved to DCIM/FRMLN", Toast.LENGTH_SHORT).show()
                            close()
                        }
                    }
                }
            }
            Choice("CANCEL") { if (!busy) close() }
        }
    }
}

private fun Context.exportCopy(
    source: Bitmap,
    style: FrameFinish,
) {
    val file = File.createTempFile("frame", ".jpg", cacheDir)
    try {
        val output = brand(source, style)
        try {
            file.outputStream().use { check(output.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
        } finally {
            output.recycle()
        }
        publishPhoto(file, "FRMLN_${System.currentTimeMillis()}_FRAME.jpg", "image/jpeg")
    } finally {
        file.delete()
    }
}

internal fun Context.brand(
    source: Bitmap,
    style: FrameFinish,
): Bitmap {
    val paper = style == FrameFinish.PAPER
    val unit = minOf(source.width, source.height) / 100f
    val border = if (paper) (unit * 4).toInt() else 0
    val footer = if (paper) (unit * 11).toInt() else 0
    val result =
        Bitmap.createBitmap(
            source.width + 2 * border,
            source.height + border + footer,
            Bitmap.Config.ARGB_8888,
        )
    val canvas = Canvas(result)
    canvas.drawColor(android.graphics.Color.WHITE)
    canvas.drawBitmap(source, border.toFloat(), border.toFloat(), null)
    val ink =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = resources.getFont(R.font.ibm_plex_mono_semibold)
            color = if (style == FrameFinish.WHITE) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            textAlign = if (paper) Paint.Align.CENTER else Paint.Align.RIGHT
            textSize = unit * if (paper) 3.6f else 2.8f
            letterSpacing = 0.18f
        }
    val x = if (paper) result.width / 2f else result.width - 3f * unit
    val y = if (paper) result.height - footer / 2f - (ink.ascent() + ink.descent()) / 2 else result.height - unit * 3f
    canvas.drawText("FRMLN", x, y, ink)
    return result
}
