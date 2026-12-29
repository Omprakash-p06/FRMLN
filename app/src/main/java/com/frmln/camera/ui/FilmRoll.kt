@file:Suppress("MagicNumber", "LongMethod")

package com.frmln.camera.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.exifinterface.media.ExifInterface
import com.frmln.camera.audio.MechanicalCue
import com.frmln.camera.camera.PhotoCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class Frame(val stem: String, val files: List<Uri>, val format: String)

private fun Context.frames(): List<Frame> {
    val base = Media.EXTERNAL_CONTENT_URI
    val where =
        if (Build.VERSION.SDK_INT >= 29) {
            "relative_path IN ('DCIM/FRMLN/','Pictures/FRMLN/') AND is_pending=0 AND _display_name LIKE 'FRMLN%'"
        } else {
            "_display_name LIKE 'FRMLN%'"
        }
    val pairs = linkedMapOf<String, MutableMap<String, Uri>>()
    var key: Pair<Long, Long>? = null
    do {
        val last = key
        key = null
        val page = if (last == null)where else "$where AND (date_added < ? OR (date_added = ? AND _id < ?))"
        val args = last?.let { arrayOf(it.first.toString(), it.first.toString(), it.second.toString()) }
        val cols = arrayOf("_id", "_display_name", "date_added")
        contentResolver.query(base, cols, page, args, "date_added DESC, _id DESC")?.use { cursor ->
            key = readPage(cursor, pairs)
        }
    } while (key != null)
    return pairs.map { (stem, rows) -> Frame(stem, rows.values.reversed(), rows.keys.joinToString("+")) }
}

@Composable
internal fun FilmRoll(
    vm: CameraViewModel,
    count: Int,
) {
    val context = LocalContext.current
    var revision by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf("") }
    val photos by produceState(emptyList<Frame>(), revision, count) {
        value =
            runCatching { withContext(Dispatchers.IO) { context.frames() } }
                .getOrElse {
                    error = "Cannot read roll"
                    emptyList()
                }
    }
    var selected by remember { mutableStateOf<Frame?>(null) }
    val close = { if (selected != null)selected = null else vm.panel() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().background(Color(0xff0d0e11))) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("FRMLN", color = Color(0xffff5a1f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("  /  Roll   " + photos.size, Modifier.weight(1f), color = Color.White, fontSize = 19.sp)
                TextButton(
                    onClick = close,
                ) { Text(if (selected == null)"Camera" else "All photos", color = Color.White) }
            }
            if (photos.isEmpty()) {
                Text(
                    "Your captures will appear here.",
                    Modifier.padding(20.dp),
                    color = Color.LightGray,
                )
            }
            if (error.isNotBlank())Text(error, color = Color.Red)
            if (selected == null) {
                LazyVerticalGrid(columns = GridCells.Fixed(3)) {
                    items(photos, key = { it.stem }) { frame ->
                        RollTile(frame) { selected = frame }
                    }
                }
            } else if (photos.isNotEmpty()) {
                val pager = rememberPagerState(photos.indexOf(selected).coerceAtLeast(0)) { photos.size }
                val frame = photos[pager.currentPage.coerceAtMost(photos.lastIndex)]
                val scope = rememberCoroutineScope()
                Detail(frame) { target ->
                    scope.launch {
                        error =
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    check(target in context.frames())
                                    target.files.forEach { check(context.contentResolver.delete(it, null, null) == 1) }
                                }
                                vm.playCue(MechanicalCue.DISCARD)
                            }.exceptionOrNull()?.let { "Could not delete all files" }.orEmpty()
                        selected = null
                        revision++
                    }
                }
                HorizontalPager(pager, Modifier.weight(1f)) { index ->
                    Photo(photos[index].files.first(), 2048, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun Detail(
    frame: Frame,
    remove: (Frame) -> Unit,
) {
    val context = LocalContext.current
    var confirm by remember(frame) { mutableStateOf(false) }
    val info by produceState("", frame) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(frame.files.first())?.use {
                        val tags = ExifInterface(it)
                        listOf("ImageDescription", "FNumber", "ExposureTime", "PhotographicSensitivity").mapNotNull {
                                key ->
                            tags.getAttribute(key)
                        }.joinToString(" / ")
                    }
                }.getOrNull().orEmpty()
            }
    }
    val scope = rememberCoroutineScope()
    var share by remember(frame) { mutableStateOf(false) }
    var preparing by remember(frame) { mutableStateOf(false) }
    var error by remember(frame) { mutableStateOf("") }
    val status by produceState("Checking signatures", frame) {
        value =
            withContext(Dispatchers.IO) {
                frame.files.mapIndexed { i, uri ->
                    val ext = frame.format.split("+").reversed()[i]
                    val valid =
                        runCatching {
                            val file = File.createTempFile("check", "." + ext.lowercase(), context.cacheDir)
                            try {
                                checkNotNull(context.contentResolver.openInputStream(uri)).use { src ->
                                    file.outputStream().use { src.copyTo(it) }
                                }
                                PhotoCredentials.valid(file)
                            } finally {
                                file.delete()
                            }
                        }.getOrDefault(false)
                    ext + if (valid)" signed" else " unverified"
                }.joinToString("   /   ")
            }
    }
    Text(status, Modifier.padding(horizontal = 16.dp), color = Color(0xffff925d), fontSize = 13.sp)
    Text(info, Modifier.padding(horizontal = 16.dp), color = Color.LightGray, maxLines = 2, fontSize = 12.sp)
    Row {
        TextButton(onClick = {
            share = !share
            confirm = false
        }) { Text(if (share)"Close" else "Share originals", color = Color.White) }
        TextButton(onClick = {
            confirm = true
            share = false
        }) { Text("Delete", color = Color.LightGray) }
    }
    if (share) {
        fun send(uris: List<Uri>) {
            context.startActivity(Intent.createChooser(OriginalShare.intent(context, uris), "Share originals"))
        }
        frame.files.forEachIndexed { i, uri ->
            Choice(
                if (frame.format.split("+").reversed()[i] == "JPG")"Full resolution JPEG" else "Original RAW (DNG)",
            ) {
                send(listOf(uri))
            }
        }
        if (frame.files.size == 2) {
            Choice("JPEG + RAW together") { send(frame.files) }
            Choice(if (preparing)"Packing..." else "ZIP both files without compression") {
                if (!preparing) {
                    scope.launch {
                        preparing = true
                        runCatching {
                            withContext(
                                Dispatchers.IO,
                            ) { OriginalShare.archive(context, frame.files, frame.stem) }
                        }
                            .onSuccess { send(listOf(it)) }.onFailure { error = "Could not package files" }
                        preparing = false
                    }
                }
            }
        }
        Text(
            error.ifEmpty { "Apps may resize photos. Send as a file to keep signatures and quality." },
            Modifier.padding(16.dp),
            color = Color.LightGray,
            fontSize = 12.sp,
        )
    }
    if (confirm) {
        Choice("Delete " + frame.format + " permanently?") { remove(frame) }
        Choice("Cancel") { confirm = false }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Photo(
    uri: Uri,
    edge: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    ThumbnailCache.read(context, uri, edge).asImageBitmap()
                }.getOrNull()
            }
    }
    var scale by remember(uri) { mutableStateOf(1f) }
    var pan by remember(uri) { mutableStateOf(Offset.Zero) }
    val transform =
        rememberTransformableState { zoom, delta, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            pan = if (scale == 1f)Offset.Zero else pan + delta
        }
    val zoomable =
        if (edge < 500) {
            modifier
        } else {
            modifier.pointerInput(uri) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale == 1f)2f else 1f
                    pan = Offset.Zero
                })
            }.transformable(transform, canPan = { scale > 1f }).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = pan.x
                translationY = pan.y
            }
        }
    image?.let { Image(it, "Capture", zoomable, contentScale = if (edge < 500)ContentScale.Crop else ContentScale.Fit) }
        ?: Box(modifier.background(Color(0xff181a1f)))
}

private fun readPage(
    cursor: android.database.Cursor,
    pairs: MutableMap<String, MutableMap<String, Uri>>,
): Pair<Long, Long>? {
    val base = Media.EXTERNAL_CONTENT_URI
    while (cursor.moveToNext()) {
        if (cursor.position == 120) {
            cursor.moveToPrevious()
            return cursor.getLong(2) to cursor.getLong(0)
        }
        val name = cursor.getString(1).orEmpty()

        val ext = name.substringAfterLast('.').uppercase()
        if (name.startsWith("FRMLN_") && ext in listOf("JPG", "DNG")) {
            pairs.getOrPut(name.substringBeforeLast('.')) { sortedMapOf() }
                .putIfAbsent(ext, ContentUris.withAppendedId(base, cursor.getLong(0)))
        }
    }
    return null
}

@Composable
private fun RollTile(
    frame: Frame,
    open: () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(Modifier.padding(3.dp).aspectRatio(0.8f).clip(shape).clickable(onClick = open)) {
        Photo(frame.files.first(), 480, Modifier.fillMaxSize())
        val look =
            frame.stem.substringAfterLast('_').takeIf {
                it in
                    LookId.entries.map {
                            look ->
                        look.name
                    }
            }.orEmpty()
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xb30d0e11)).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(look, Modifier.weight(1f), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(if (frame.files.size == 2)"RAW+" else frame.format, color = Color(0xffff986e), fontSize = 10.sp)
        }
    }
}
